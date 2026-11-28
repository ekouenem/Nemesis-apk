#!/usr/bin/env python3
"""Opt-in debug reader on host loopback, NOT a browser proxy. No request/access logs.
On the dedicated demo only: adb reverse tcp:39178 tcp:38686. No general guest egress.
"""
import collections
import json
import pathlib
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler,HTTPServer
from socketserver import ThreadingMixIn

sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[1]/'app/src/main/python'))
import web_documents as web


class Server(ThreadingMixIn,HTTPServer):
    daemon_threads=True
    slots=threading.BoundedSemaphore(4)
    def process_request(self,req,addr):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(req);return
        try:super().process_request(req,addr)
        except BaseException:self.slots.release();raise
    def process_request_thread(self,req,addr):
        try:super().process_request_thread(req,addr)
        finally:self.slots.release()
    def handle_error(self,*_): pass


class Handler(BaseHTTPRequestHandler):
    timeout=5;server_version='Reader';sys_version=''; calls=collections.deque();lock=threading.Lock()
    def log_message(self,*_):pass
    def reply(self,code,obj):
        b=json.dumps(obj,ensure_ascii=False,separators=(',',':')).encode();self.send_response(code);self.send_header('Content-Type','application/json; charset=utf-8');self.send_header('Content-Length',str(len(b)));self.send_header('Cache-Control','no-store');self.send_header('Connection','close');self.end_headers();self.wfile.write(b)
    def do_POST(self):
        try:
            if self.path not in ('/v1/search','/v1/read') or self.headers.get('Origin') is not None or self.headers.get('Transfer-Encoding') is not None or self.headers.get_content_type()!='application/json':raise ValueError('Opération non admise.')
            n=int(self.headers.get('Content-Length','0'));assertion=0<n<=16384
            if not assertion: raise ValueError('Taille de requête invalide.')
            obj=json.loads(self.rfile.read(n))
            if not isinstance(obj,dict):raise ValueError('Objet requis.')
            with self.lock:
                now=time.monotonic()
                while self.calls and self.calls[0]<now-60:self.calls.popleft()
                if len(self.calls)>=40:self.reply(429,{'success':False,'error':'Lecteur occupé, réessayez plus tard.'});return
                self.calls.append(now)
            if self.path=='/v1/search' and set(obj) in ({'query'},{'query','max_results'}):ans=web.search_pages(obj['query'],obj.get('max_results',5))
            elif self.path=='/v1/read' and set(obj)=={'url'}:ans=web.read_page(obj['url'])
            else:raise ValueError('Paramètres non admis.')
            self.reply(200,ans)
        except ValueError as exc:self.reply(400,{'success':False,'error':str(exc)[:200]})
        except (OSError,TimeoutError):self.reply(502,{'success':False,'error':'Connexion HTTPS indisponible ou délai dépassé.'})
        except Exception:self.reply(502,{'success':False,'error':'Document illisible.'})


if __name__=='__main__':
    with Server(('127.0.0.1',38686),Handler) as s:
        print('Lecteur Web de démonstration prêt sur la boucle locale.',flush=True);s.serve_forever()
