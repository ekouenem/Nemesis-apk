"""Only file data crosses the public VM boundary. No host-side archive extraction or shell.
Read via directory FDs, never follow links. Apply a prevalidated delta to just the scoped tree.
"""
import base64,contextlib,hashlib,os,posixpath,stat,tempfile
from pathlib import Path
LIMIT=20*1024*1024; NODES=4500; WIRE=31*1024*1024

def name(k):
    if not isinstance(k,str) or len(k)>1024 or any(ord(c)<32 for c in k) or any(x in ('','.','..') for x in k.split('/')) or len(k.split('/'))>70:raise ValueError('Chemin de transfert invalide.')
    return k

def link(k,v):
    if not isinstance(v,str) or not v or len(v)>1024 or v.startswith('/') or any(ord(c)<32 for c in v) or posixpath.normpath(posixpath.join(posixpath.dirname(k),v)).split('/')[0]=='..':raise ValueError('Lien non transférable hors du workspace : '+k[:100])
    return v

def scan(root):
    data={};used=0
    def walk(fd,prefix):
        nonlocal used
        for nm in sorted(os.listdir(fd)):
            k=name(prefix+nm);s=os.stat(nm,dir_fd=fd,follow_symlinks=False);mode=s.st_mode & 0o777
            if len(data)>=NODES:raise ValueError('Trop d’entrées pour le transfert mobile de cette démo.')
            if stat.S_ISDIR(s.st_mode):
                data[k]=['d',mode];sub=os.open(nm,os.O_RDONLY|os.O_NOFOLLOW|os.O_DIRECTORY,dir_fd=fd)
                try:walk(sub,k+'/')
                finally:os.close(sub)
            elif stat.S_ISREG(s.st_mode):
                if s.st_size+used>LIMIT:raise ValueError('Workspace trop volumineux pour le transfert mobile de cette démo (20 Mio).')
                with os.fdopen(os.open(nm,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK,dir_fd=fd),'rb') as f:
                    st=os.fstat(f.fileno());
                    if not stat.S_ISREG(st.st_mode) or st.st_ino!=s.st_ino or st.st_dev!=s.st_dev:raise ValueError('Fichier modifié pendant la lecture.')
                    b=f.read(LIMIT-used+1)
                    if len(b)!=s.st_size or fstat_changed(st,os.fstat(f.fileno())):raise ValueError('Fichier modifié pendant la lecture.')
                data[k]=['f',mode,base64.b64encode(b).decode('ascii')];used+=len(b)
            elif stat.S_ISLNK(s.st_mode):data[k]=['l',0,link(k,os.readlink(nm,dir_fd=fd))]
            else:raise ValueError('Entrée spéciale non transférée : '+k[:100])
    fd=os.open(root,os.O_DIRECTORY|os.O_NOFOLLOW|os.O_RDONLY)
    try:walk(fd,'')
    finally:os.close(fd)
    return confined_links(data)

def fstat_changed(a,b):return (a.st_size,a.st_mtime_ns)!=(b.st_size,b.st_mtime_ns)

def confined_links(tree):
    # Resolve relative components against the complete manifest. Path.resolve(strict=False) on some
    # Python versions returns a looping link unchanged, so filesystem resolution alone is insufficient.
    from collections import deque
    budget=1000000
    for k,v in tree.items():
        if v[0]!='l':continue
        at=k.split('/')[:-1];pending=deque(v[2].split('/'));hops=0
        while pending:
            budget-=1
            if budget<0:raise ValueError('Trop de composants dans les liens du volume.')
            part=pending.popleft()
            if part in ('.',''):continue
            if part=='..':
                if not at:raise ValueError('Chaîne de liens hors du workspace.')
                at.pop();continue
            at.append(part);target=tree.get('/'.join(at))
            if target and target[0]=='l':
                hops+=1
                if hops>40:raise ValueError('Boucle ou chaîne de liens non transférable.')
                at.pop();pending.extendleft(reversed(target[2].split('/')))
    return tree

def checked(tree):
    if not isinstance(tree,dict) or len(tree)>NODES:raise ValueError('Inventaire de fichiers invalide.')
    total=0
    for k,v in tree.items():
        name(k);parent=posixpath.dirname(k)
        if parent and (not isinstance(tree.get(parent),list) or tree[parent][:1]!=['d']):raise ValueError('Parent de fichier invalide.')
        if not isinstance(v,list) or len(v) not in (2,3) or type(v[1])!=int or v[1] not in range(512):raise ValueError('Entrée de volume invalide.')
        if v[0]=='d' and len(v)==2:continue
        if len(v)!=3 or not isinstance(v[2],str):raise ValueError('Contenu de volume invalide.')
        if v[0]=='l':link(k,v[2]);continue
        if v[0]!='f' or len(v[2])>(LIMIT+2)*4//3+4:raise ValueError('Contenu de fichier invalide.')
        total+=len(base64.b64decode(v[2],validate=True))
        if total>LIMIT:raise ValueError('Transfert mobile supérieur à 20 Mio.')
    return confined_links(tree)

def delta(a,b):return {k:b.get(k) for k in a.keys()|b.keys() if a.get(k)!=b.get(k)}

def merged(a,patch):
    if not isinstance(patch,dict) or len(patch)>2*NODES:raise ValueError('Modification de volume invalide.')
    out=dict(a)
    for k,v in patch.items():
        name(k)
        if v is None:out.pop(k,None)
        else:out[k]=v
    return checked(out)

def materialize(root,tree):
    # A new, private directory. All parents are validated directories; links are created last.
    checked(tree);root=Path(root)
    for k,v in sorted(tree.items(),key=lambda kv:kv[0].count('/')):
        if v[0]=='d':(root/k).mkdir(mode=0o700)
        elif v[0]=='f':
            with (root/k).open('xb') as f:f.write(base64.b64decode(v[2],validate=True));os.fchmod(f.fileno(),v[1])
    for k,v in tree.items():
        if v[0]=='l':os.symlink(v[2],root/k)
    for k,v in tree.items():
        if v[0]=='l':
            try:target=(root/k).resolve()
            except (RuntimeError,OSError):raise ValueError('Boucle de liens non transférable.') from None
            if not target.is_relative_to(root.resolve()):raise ValueError('Chaîne de liens hors du workspace.')
    for k,v in sorted(tree.items(),key=lambda kv:-kv[0].count('/')):
        if v[0]=='d':(root/k).chmod(v[1])

def apply(root,before,patch):
    if not patch:return
    import ctypes,platform,shutil
    tree=merged(before,patch);root=Path(root);stage=Path(tempfile.mkdtemp(prefix='.nemesis-sync-',dir=root.parent));published=False
    try:
        materialize(stage,tree)
        if scan(root)!=before:raise ValueError('Le workspace a été modifié pendant la commande. Aucun fichier du téléphone écrasé.')
        # RENAME_EXCHANGE: there is never an instant when the user's workspace is missing,
        # even on process death. Bionic on older Android may only expose the syscall.
        libc=ctypes.CDLL(None,use_errno=True);args=(-100,os.fsencode(stage),-100,os.fsencode(root),2)
        if hasattr(libc,'renameat2'):rc=libc.renameat2(*args)
        else:
            arch=platform.machine().lower();nr=276 if arch in ('aarch64','arm64') else 382 if arch.startswith('arm') else 316 if arch in ('x86_64','amd64') else 353 if arch in ('x86','i386','i486','i586','i686') else None
            if nr is None:raise ValueError('Publication atomique indisponible sur cette architecture.')
            rc=libc.syscall(nr,*args)
        if rc:raise OSError(ctypes.get_errno(),'Échange atomique impossible ; fichiers précédents conservés.')
        published=True
    finally:
        if stage.exists():shutil.rmtree(stage,ignore_errors=published)
