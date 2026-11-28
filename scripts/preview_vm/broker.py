#!/usr/bin/env python3
"""Debug Codespace only. Authenticated loopback RPC to an isolated KVM guest, never a host shell.
No client-controlled executable, QEMU flag, host path, port-forward, mount or network target.
One guest in RAM, one writable virtual disk per opaque thread/project scope.
"""
from concurrent.futures import ThreadPoolExecutor
import contextlib,hmac,json,os,re,secrets,shutil,signal,socket,struct,subprocess as sp,sys,threading,time
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
CAP=31*1024*1024

def readn(s,n):
    data=bytearray()
    while len(data)<n:
        v=s.recv(min(65536,n-len(data)))
        if not v:raise OSError('Canal VM fermé.')
        data.extend(v)
    return data

class Guest:
    def __init__(self,base,state,scope,log=False,egress=None):
        assert re.fullmatch('[a-f0-9]{64}',scope);self.scope=scope;home=state/scope;home.mkdir(mode=0o700,exist_ok=True);disk=home/'disk.qcow2';self.sock=None;self.proc=None
        if not disk.exists():
            image='system-v2.raw' if (base/'system-v2.raw').is_file() else 'system.raw'
            if len(list(state.glob('*/disk.qcow2')))>=128 or shutil.disk_usage(state).free<3*1024**3:raise ValueError('Stockage de démonstration insuffisant ; volumes existants conservés.')
            sp.run(['/usr/bin/qemu-img','create','-q','-f','qcow2','-u','-F','raw','-b','/base/'+image,str(disk),str((base/image).stat().st_size)],check=True,stdin=sp.DEVNULL)
        else:
            if shutil.disk_usage(state).free<1024**3:raise ValueError('Réserve disque de la démo atteinte.')
        path=home/'rpc';path.unlink(missing_ok=True)
        outer=['/usr/bin/bwrap','--unshare-all','--unshare-user','--disable-userns','--uid','0','--gid','0','--cap-drop','ALL','--new-session','--die-with-parent','--clearenv','--ro-bind','/usr','/usr','--symlink','usr/lib','/lib','--symlink','usr/lib64','/lib64','--symlink','usr/bin','/bin','--proc','/proc','--dev','/dev','--dev-bind','/dev/kvm','/dev/kvm','--size','33554432','--tmpfs','/tmp','--ro-bind',str(base),'/base','--bind',str(home),'/vm','--chdir','/vm','--setenv','PATH','/usr/bin:/bin','--setenv','HOME','/tmp']
        args=['/usr/bin/qemu-system-x86_64','-no-user-config','-nodefaults','-display','none','-monitor','none','-no-reboot','-machine','pc,accel=kvm','-cpu','host','-smp','1','-m','256M','-nic','none','-serial',('file:/vm/boot.log' if log else 'none'),'-kernel','/base/kernel','-initrd','/base/initrd','-append','root=/dev/vda rw rootfstype=ext4 modules=virtio_pci,virtio_blk,ext4 console=ttyS0 quiet init=/sbin/nemesis-init','-drive','if=virtio,file=/vm/disk.qcow2,format=qcow2,cache=writeback','-device','virtio-serial-pci','-chardev','socket,id=rpc,path=/vm/rpc,server=on,wait=off','-device','virtserialport,chardev=rpc,name=nemesis.rpc','-sandbox','on,obsolete=deny,elevateprivileges=deny,spawn=deny,resourcecontrol=deny']
        if egress is not None:
            # The namespace is still unshared: QEMU has no routable host interface. Its only peer is a
            # fixed development proxy on isolated lo, bridged to the dedicated UNIX socket.
            outer += ['--ro-bind',str(egress),'/netgate','--ro-bind',str(Path(__file__).with_name('net_wrapper.py').resolve()),'/bridge.py']
            j=args.index('-nic');args[j+1]='user,model=virtio-net-pci,ipv6=off';args=['/usr/bin/python3','-IB','/bridge.py']+args
        self.proc=sp.Popen(outer+args,stdin=sp.DEVNULL,stdout=sp.DEVNULL,stderr=None if log else sp.DEVNULL,close_fds=True,start_new_session=True)
        try:
            end=time.monotonic()+20
            while not path.is_socket():
                if self.proc.poll() is not None or time.monotonic()>end:raise OSError('VM de démonstration indisponible.')
                time.sleep(.07)
            self.sock=socket.socket(socket.AF_UNIX);self.sock.settimeout(20);fd=os.open(home,os.O_DIRECTORY|os.O_RDONLY|os.O_NOFOLLOW)
            try:self.sock.connect('/proc/self/fd/%d/rpc'%fd)
            finally:os.close(fd)
            resp=self.call({'op':'hello'},38)
            self.version=resp.get('version');
            if self.version not in (1,2):raise OSError('Protocole VM incompatible.')
            if egress is not None:
                # Works on existing disks: no overlay/backing-image replacement or user file edits.
                cmd='set -e; /sbin/modprobe virtio_net; for n in $(seq 1 50); do [ -e /sys/class/net/eth0 ] && break; sleep .1; done; ip link set eth0 up; ip addr show dev eth0 | grep -q "inet 10.0.2.15/" || ip addr add 10.0.2.15/24 dev eth0; ip -4 addr show dev eth0 | grep -q "inet 10.0.2.15/"'
                reply=self.call({'op':'direct','command':cmd,'timeout':14},22)
                if not reply.get('success'):raise OSError('Interface de développement du guest indisponible.')
        except BaseException:self.close();raise
    def call(self,q,timeout):
        nonce=secrets.token_hex(12);b=json.dumps(dict(q,id=nonce),separators=(',',':'),ensure_ascii=False).encode()
        if len(b)>CAP:raise ValueError('Transfert supérieur au budget mobile.')
        self.sock.settimeout(timeout);self.sock.sendall(struct.pack('!I',len(b))+b);n=struct.unpack('!I',readn(self.sock,4))[0]
        if not 0<n<=CAP:raise OSError('Réponse VM invalide.')
        v=json.loads(readn(self.sock,n));r=v['result']
        if v['id']!=nonce or not isinstance(r,dict) or type(r.get('success'))!=bool:raise OSError('Réponse VM invalide.')
        return r
    def close(self):
        if self.sock:self.sock.close()
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:self.proc.wait(timeout=4)
            except sp.TimeoutExpired:self.proc.kill();self.proc.wait()

class Pool:
    def __init__(self,root,egress=None):self.root=root;self.egress=egress;self.state=root/'scopes';self.state.mkdir(exist_ok=True,mode=0o700);self.lock=threading.Lock();self.vm=None;self.last=time.monotonic()
    def handle(self,scope,q):
        if not isinstance(scope,str) or not re.fullmatch('[0-9a-f]{64}',scope):raise ValueError('Scope invalide.')
        op=q.get('op');sec=q.get('timeout',30)
        if op not in ('run','direct','sync','preview','status','stop','fetch') or type(sec)!=int or not 1<=sec<=600:raise ValueError('Requête invalide.')
        if op in ('run','direct','preview') and (not isinstance(q.get('command'),str) or not q['command'].strip() or len(q['command'].encode())>131072):raise ValueError('Commande invalide.')
        if op in ('run','sync','preview') and not isinstance(q.get('tree'),dict):raise ValueError('Workspace invalide.')
        with self.lock:
            self.last=time.monotonic()
            if self.vm and self.vm.proc.poll() is not None:self.vm.close();self.vm=None
            if not self.vm or self.vm.scope!=scope:
                if op in ('status','stop','fetch'):return {'success':op!='fetch','running':False}
                if self.vm:self.vm.close();self.vm=None
                self.vm=Guest(self.root/'base',self.state,scope,egress=self.egress)
            if self.egress is not None and op in ('run','direct','preview'):
                q=dict(q,command="export https_proxy=http://10.0.2.2:3128 http_proxy=http://10.0.2.2:3128 HTTPS_PROXY=http://10.0.2.2:3128 HTTP_PROXY=http://10.0.2.2:3128 no_proxy=localhost,127.0.0.1,::1 NO_PROXY=localhost,127.0.0.1,::1; " + q['command'])
            try:
                reply=self.vm.call(q,sec+24);reply['network_policy']='development_https' if self.egress is not None else 'offline';return reply
            except Exception:
                self.vm.close();self.vm=None
                return {'success':False,'uncertain':True,'error':'Réponse de la VM non confirmée ; aucune commande rejouée.'}
            finally:self.last=time.monotonic()
    def idle(self):
        while True:
            time.sleep(60)
            with self.lock:
                if self.vm and time.monotonic()-self.last>900:self.vm.close();self.vm=None

def serve(root,egress=None):
    token=(root/'broker.key').read_text().strip();assert re.fullmatch('[0-9a-f]{64}',token);pool=Pool(root,egress);limit=threading.BoundedSemaphore(4);owner=ThreadPoolExecutor(1,thread_name_prefix='vm-owner')
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):pass
        def do_POST(self):
            self.connection.settimeout(25)
            if self.path!='/v1/guest' or not hmac.compare_digest(self.headers.get('Authorization',''),'Bearer '+token):self.send_error(403);return
            if not limit.acquire(blocking=False):self.send_error(429);return
            try:
                n=int(self.headers.get('Content-Length',0))
                if not 1<=n<=CAP:self.send_error(413);return
                q=json.loads(self.rfile.read(n));scope=q.pop('scope');r=owner.submit(pool.handle,scope,q).result();b=json.dumps(r,ensure_ascii=False,separators=(',',':')).encode()
                if len(b)>CAP:raise ValueError('Réponse de transfert excessive.')
                self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(b)));self.end_headers();self.wfile.write(b)
            except (BrokenPipeError,ConnectionResetError):pass
            except Exception:self.send_error(503,'VM request not confirmed')
            finally:limit.release()
    threading.Thread(target=pool.idle,daemon=True).start();print('Atelier Linux : canal privé prêt.',flush=True);ThreadingHTTPServer(('127.0.0.1',38688),Handler).serve_forever()
if __name__=='__main__':
    import argparse
    a=argparse.ArgumentParser();a.add_argument('root',type=Path);a.add_argument('--dev-network',type=Path);args=a.parse_args();gate=args.dev_network
    if gate is not None:
        gate=gate.resolve(strict=True);s=gate/'downloads.sock'
        if gate.stat().st_uid!=os.getuid() or gate.stat().st_mode&0o077 or not s.is_socket() or s.stat().st_uid!=os.getuid():raise SystemExit('Canal privé de développement requis')
    serve(args.root.resolve(),gate)
