"""Temporary loopback package mirror for ARM32 PRoot installation. Only signed Alpine v3.22 files;
Android's Python verifies HTTPS to the official repository. No upstream HTTP, redirects or guest headers.
"""
import contextlib,http.server,os,re,secrets,socketserver,ssl,tempfile,threading,urllib.error,urllib.request
from pathlib import Path
import certifi

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args):return None

@contextlib.contextmanager
def repositories(root,arch):
    if arch not in ('armhf','armv7'):raise ValueError('Architecture du relais non prise en charge')
    stem='/'+secrets.token_hex(16)+'/';rule=re.compile(r'(main|community)/'+re.escape(arch)+r'/(?:APKINDEX\.tar\.gz|[A-Za-z0-9][A-Za-z0-9._+~-]{0,220}\.apk)\Z',re.ASCII)
    url='https://dl-cdn.alpinelinux.org/alpine/v3.22/';tls=ssl.create_default_context(cafile=certifi.where());slots=threading.BoundedSemaphore(5)
    class Server(socketserver.ThreadingMixIn,http.server.HTTPServer):
        daemon_threads=True
        def process_request(self,request,address):
            if not slots.acquire(False):self.shutdown_request(request);return
            try:super().process_request(request,address)
            except BaseException:slots.release();raise
        def process_request_thread(self,*args):
            try:super().process_request_thread(*args)
            finally:slots.release()
        def handle_error(self,*args):pass
    class Handler(http.server.BaseHTTPRequestHandler):
        timeout=8
        def log_message(self,*args):pass
        def do_HEAD(self):self.download(False)
        def do_GET(self):self.download(True)
        def download(self,body):
            path=self.path[len(stem):];begun=False
            if not self.path.startswith(stem) or not rule.fullmatch(path):self.send_error(404);return
            try:
                op=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect(),urllib.request.HTTPSHandler(context=tls));q=urllib.request.Request(url+path,method='GET' if body else 'HEAD',headers={'Accept-Encoding':'identity','User-Agent':'NEMESIS-Android/Alpine-install'})
                with op.open(q,timeout=30) as r:
                    n=int(r.headers.get('Content-Length','-1'))
                    if r.status!=200 or not 0<n<=128*1024**2:raise ValueError('Réponse du miroir invalide')
                    self.send_response(200);self.send_header('Content-Length',str(n));self.send_header('Connection','close');self.end_headers();begun=True
                    if body:
                        left=n
                        while left:
                            b=r.read(min(65536,left))
                            if not b:raise EOFError()
                            self.wfile.write(b);left-=len(b)
            except (OSError,EOFError,ValueError,urllib.error.URLError):
                if not begun:self.send_error(502,'Official HTTPS mirror unavailable')
    folder=Path(root)/'etc/apk'
    if folder.is_symlink() or folder.resolve().parent.parent!=Path(root).resolve():raise ValueError('Dossier apk invalide')
    with Server(('127.0.0.1',0),Handler) as server:
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start();file=None
        try:
            with tempfile.NamedTemporaryFile(mode='w',encoding='ascii',dir=folder,prefix='nemesis-install-',delete=False) as f:
                file=Path(f.name);f.writelines('http://127.0.0.1:%d%s%s\n'%(server.server_port,stem,repo) for repo in ('main','community'))
            yield '/etc/apk/'+file.name
        finally:
            server.shutdown();thread.join(3)
            if file is not None:file.unlink(missing_ok=True)
