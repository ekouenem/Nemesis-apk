"""Opt-in public emulator only. Shell text is guest data. Never run it in Android or on the host."""
import contextlib,hashlib,hmac,http.client,json,re,threading
from pathlib import Path
import preview_tree as tree
LOCK=threading.Lock()

def configured(store):return store._ROOT is not None and (store._ROOT/'.shell-vm-private').is_file()

def call(store,sid,op,*,manual=False,**args):
    # Scope and credentials are computed by the app, never accepted from model arguments.
    if not store._public_demo() or not configured(store) or store._active_environment()!='alpine' or (not sid and not manual):raise ValueError('VM Alpine de démonstration non configurée pour ce fil.')
    token=(store._ROOT/'.shell-vm-private').read_text().strip()
    if not re.fullmatch('[0-9a-f]{64}',token):raise ValueError('Canal de la VM non configuré.')
    slot=store._remote_slot('session',sid) if sid else 'Terminal';scope=hmac.new(bytes.fromhex(token),slot.encode(),hashlib.sha256).hexdigest();writable=op in ('run','preview','sync')
    lock=LOCK if writable else contextlib.nullcontext()
    with lock:
        before=None;root=None;identity=store.volume_identity()
        def workspace():return store._ensure_workspace(sid) if sid else store.linux_volume.bucket(store._ROOT,'Terminal')
        if writable:
            root=workspace();root.mkdir(parents=True,exist_ok=True)
            with store._WORKSPACE_LOCK:before=tree.scan(root)
            args['tree']=before
        data=json.dumps(dict(args,op=op,scope=scope),separators=(',',':'),ensure_ascii=False).encode()
        if len(data)>tree.WIRE:raise ValueError('Transfert trop volumineux pour la démo mobile.')
        c=http.client.HTTPConnection('127.0.0.1',39180,timeout=max(60,int(args.get('timeout',30))+75));submitted=False
        try:
            c.connect();submitted=True;c.request('POST','/v1/guest',data,headers={'Authorization':'Bearer '+token,'Content-Type':'application/json','Connection':'close'});r=c.getresponse()
            if r.status!=200:raise OSError('Canal privé indisponible.')
            b=r.read(tree.WIRE+1)
            if len(b)>tree.WIRE:raise ValueError('Réponse trop volumineuse.')
            reply=json.loads(b);patch=reply.pop('patch',{})
            if not isinstance(reply,dict) or type(reply.get('success'))!=bool:raise ValueError('Réponse invalide.')
            if writable and patch:
                with store._WORKSPACE_LOCK:
                    if store.volume_identity()!=identity or workspace()!=root:raise ValueError('Le volume a changé.')
                    tree.apply(root,before,patch)
                reply['changed_count']=len(patch);reply['workspace_changes']=list(sorted(patch))[:70]
            return reply
        except Exception:  # after submission ANY failure (including link-resolution loops) is not a safe retry
            return {'success':False,'uncertain':bool(submitted and (writable or op=='direct')),'executor':'alpine-vm','error':'Résultat ou synchronisation non confirmé. Aucun appel rejoué.' if submitted and (writable or op=='direct') else 'Canal de la VM hors ligne. Aucun repli sur Android.'}
        finally:c.close()
