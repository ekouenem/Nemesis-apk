#!/usr/bin/python3
"""Guest-only PID 1 worker. This file and all submitted command text run INSIDE a networkless VM."""
import base64,contextlib,http.client,json,os,signal,socket,struct,subprocess as sp,sys,tempfile,time,threading
from pathlib import Path
import preview_tree as tr
ROOT=Path('/workspace');ROOT.mkdir(exist_ok=True); ENV={'HOME':'/root','PATH':'/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin','LANG':'C.UTF-8','TERM':'dumb'}
preview=None;port=None

def readn(f,n):
    buf=bytearray()
    while len(buf)<n:
        v=f.read(n-len(buf))
        if not v:raise EOFError()
        buf.extend(v)
    return buf

def stop():
    global preview,port
    if preview is not None:
        try:os.killpg(preview.pid,signal.SIGKILL)
        except ProcessLookupError:pass
        preview.wait();preview=None;port=None

def get(path,method='GET'):
    if not preview or preview.poll() is not None:raise ValueError('Aucun serveur de prévisualisation actif.')
    if not isinstance(path,str) or not path.startswith('/') or path.startswith('//') or len(path)>8192 or any(ord(c)<32 for c in path):raise ValueError('Chemin HTTP invalide.')
    c=http.client.HTTPConnection('127.0.0.1',port,timeout=5)
    try:
        c.request(method,path,headers={'Connection':'close'});r=c.getresponse();b=r.read(3*1024*1024+1)
        if len(b)>3*1024*1024:raise ValueError('Ressource d’aperçu trop volumineuse.')
        return {'success':True,'status':r.status,'mime':r.getheader('Content-Type','application/octet-stream').split(';')[0],'data':base64.b64encode(b).decode()}
    finally:c.close()

def execute(cmd,cwd,seconds):
    # Drain continuously, keeping bounded output without filling a spool or blocking the program.
    p=sp.Popen(['/bin/bash','-c',cmd],cwd=cwd,env=ENV,stdin=sp.DEVNULL,stdout=sp.PIPE,stderr=sp.STDOUT,start_new_session=True);out=bytearray();total=0
    def drain():
        nonlocal total
        try:
            while (b:=os.read(p.stdout.fileno(),65536)):
                total+=len(b);out.extend(b[:max(0,192*1024-len(out))])
        except OSError:pass
    t=threading.Thread(target=drain,daemon=True);t.start();timed=False
    try:p.wait(timeout=seconds)
    except sp.TimeoutExpired:
        timed=True
        try:os.killpg(p.pid,signal.SIGKILL)
        except ProcessLookupError:pass
        p.wait()
    t.join(.2)
    if not t.is_alive():p.stdout.close()
    return dict(success=not timed and p.returncode==0,exit_code=p.returncode,output=out.decode(errors='replace'),truncated=total>len(out),**({'error':'Délai de la commande atteint.'} if timed else {}))

def reconcile(before,after):
    # Inside the guest only. Keep the workspace root and unaffected inodes stable for live servers.
    import shutil
    changes=tr.delta(before,after)
    for k in sorted(changes,key=lambda k:-k.count('/')):
        p=ROOT/k;old=before.get(k);new=after.get(k)
        if old is None or (new and old[0]=='d' and new[0]=='d'):continue
        if old[0]=='d':p.rmdir()
        else:p.unlink()
    for k in sorted(changes,key=lambda k:k.count('/')):
        new=after.get(k);p=ROOT/k
        if new is None:continue
        if new[0]=='d':p.mkdir(exist_ok=True);p.chmod(new[1])
        elif new[0]=='f':p.write_bytes(base64.b64decode(new[2],validate=True));p.chmod(new[1])
        else:p.symlink_to(new[2])

def sig(tree):
    import hashlib
    return hashlib.sha256(json.dumps(tree,sort_keys=True,separators=(',',':')).encode()).hexdigest()

def op(q):
    global preview,port
    which=q['op']
    if which=='hello':return {'success':True,'version':2}
    if which=='stop':stop();return {'success':True,'running':False}
    if which=='status':return {'success':True,'running':bool(preview and preview.poll() is None),'port':port}
    if which=='fetch':return get(q['path'])
    if which=='direct':
        res=execute(q['command'],Path('/root'),max(1,min(600,int(q['timeout']))));os.sync();return dict(res,executor='alpine-vm',distro='alpine',workspace_sync=False,cwd='/root')
    if which not in ('run','preview','sync'):raise ValueError('Opération inconnue.')
    before=tr.checked(q['tree']);stamp=Path('/var/lib/nemesis-workspace-sync');last=stamp.read_text().strip() if stamp.is_file() else '';phone=sig(before)
    try:old=tr.scan(ROOT)
    except ValueError:
        if phone!=last:raise ValueError('Volume VM en avance et fichiers du téléphone modifiés. Utilisez sync_workspace=false pour examiner /workspace dans la VM.')
        old=None
    if old is not None and old!=before and phone!=last:
        if last and sig(old)!=last:raise ValueError('Modifications concurrentes dans la VM et sur le téléphone ; rien écrasé. Bash direct disponible avec sync_workspace=false.')
        reconcile(old,before)
    stamp.write_text(phone)
    if which=='sync':res={'success':True}
    elif which=='run':res=execute(q['command'],ROOT,max(1,min(600,int(q['timeout']))))
    else:
        stop();raw=q.get('path','.') or '.';directory=(ROOT/raw).resolve()
        if directory!=ROOT and ROOT not in directory.parents:raise ValueError('Aperçu hors workspace.')
        port=q['port'];assert type(port)==int and 1024<=port<=65535
        preview=sp.Popen(['/bin/bash','-c',q['command']],cwd=directory,env=ENV,stdin=sp.DEVNULL,stdout=sp.DEVNULL,stderr=sp.DEVNULL,start_new_session=True);deadline=time.monotonic()+14;res=None
        while time.monotonic()<deadline and preview.poll() is None:
            try:
                page=get('/')
                if 200<=page['status']<400:res={'success':True,'running':True,'port':port};break
            except (OSError,http.client.HTTPException):pass
            time.sleep(.12)
        if not res:stop();res={'success':False,'error':'Le serveur ne répond pas sur le port demandé.'}
    try:
        after=tr.scan(ROOT);patch=tr.delta(before,after);stamp.write_text(sig(after));res.update(patch=patch,workspace_sync=True)
    except (ValueError,OSError):res.update(workspace_sync=False,warning='Sorties conservées dans la VM, non exportées sur le téléphone. Utilisez bash avec sync_workspace=false pour les examiner ou les déplacer depuis /workspace.')
    os.sync();return dict(res,executor='alpine-vm',distro='alpine')

def main():
    for _ in range(100):
        paths=list(Path('/dev').glob('vport*p*'))
        if paths:break
        time.sleep(.1)
    if not paths:raise RuntimeError('Canal virtio absent')
    while True:
        try:
            with paths[0].open('r+b',buffering=0) as f:
                while True:
                    n=struct.unpack('!I',readn(f,4))[0]
                    if not 0<n<=tr.WIRE:raise ValueError('Trame invalide')
                    q=json.loads(readn(f,n));req=q.pop('id');
                    try:r=op(q)
                    except Exception as e:r={'success':False,'error':str(e)[:220],'executor':'alpine-vm'}
                    b=json.dumps({'id':req,'result':r},ensure_ascii=False,separators=(',',':')).encode();view=memoryview(struct.pack('!I',len(b))+b)
                    while view:view=view[f.write(view):]
        except (EOFError,OSError,ValueError):time.sleep(.15)
if __name__=='__main__':main()
