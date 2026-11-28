#!/usr/bin/env python3
"""Isolated pure-Python test vectors for the opt-in public emulator (not a remote shell).
Only trusted CPython WASM is compiled. The test file is DATA passed to that guest, never host Python.
"""
import collections
import json
import pathlib
import re
import sys
import threading
import time
from http.server import HTTPServer,BaseHTTPRequestHandler

import wasmtime as wasm

HARNESS='''import sys,json
source,func,inputs=json.loads(sys.argv[1]); scope={"__name__":"test_subject"}
try:
 exec(compile(source,"subject.py","exec"),scope)
 f=scope[func]; observed=[f(*args) for args in inputs]
 print("NEMESIS_OBSERVED="+json.dumps(observed,allow_nan=False,separators=(",",":")))
except BaseException as exc:
 print("NEMESIS_FAILURE="+type(exc).__name__)
'''


def build(runtime):
    cfg=wasm.Config();cfg.consume_fuel=True;cfg.epoch_interruption=True;cfg.parallel_compilation=False;cfg.cranelift_opt_level='speed_and_size'
    engine=wasm.Engine(cfg);module=wasm.Module.from_file(engine,str(runtime/'python.wasm'))
    if any(i.module!='wasi_snapshot_preview1' for i in module.imports):raise RuntimeError('Unexpected WASM host interface')
    def ticks():
        while True:time.sleep(.25);engine.increment_epoch()
    threading.Thread(target=ticks,daemon=True).start();return engine,module


def run(engine,module,runtime,req):
    if not isinstance(req,dict) or set(req)!={'source','function','cases'}:raise ValueError('Paramètres de test invalides.')
    source,func,cases=req['source'],req['function'],req['cases']
    if not isinstance(source,str) or len(source.encode())>65536 or not isinstance(func,str) or not re.fullmatch('[A-Za-z][A-Za-z0-9_]{0,70}',func):raise ValueError('Fichier source ou nom de fonction invalide.')
    if not isinstance(cases,list) or not 1<=len(cases)<=25 or not all(isinstance(c,dict) and set(c)=={'args','expected'} and isinstance(c['args'],list) and len(c['args'])<=32 for c in cases):raise ValueError('Chaque cas doit fournir args (liste) et expected (valeur JSON).')
    # No WASI sockets, inherited stdio, host environment, working directory or user files.
    out=bytearray();overflow=False
    def capture(b):
        nonlocal overflow
        if len(out)+len(b)>32768:overflow=True
        if not overflow:out.extend(b)
        return len(b)
    runner='CPython 3.14.7 · WASI hors réseau'
    try:
        with wasm.Store(engine) as store,wasm.Linker(engine) as linker:
            store.set_limits(memory_size=96*1024*1024,instances=2,tables=2,memories=1,table_elements=65536);store.set_fuel(5_000_000_000);store.set_epoch_deadline(20)
            wasi=wasm.WasiConfig();wasi.preopen_dir(str(runtime/'lib'),'/lib',wasm.DirPerms.READ_ONLY,wasm.FilePerms.READ_ONLY)
            wasi.argv=['/python.wasm','-B','-P','-S','-c',HARNESS,json.dumps([source,func,[c['args'] for c in cases]],separators=(',',':'),allow_nan=False)]
            wasi.env=[('PYTHONHOME','/'),('PYTHONUTF8','1')];wasi.stdout_custom=capture;wasi.stderr_custom=lambda b:len(b);store.set_wasi(wasi);linker.define_wasi()
            inst=linker.instantiate(store,module)
            try:inst.exports(store)['_start'](store)
            except wasm.ExitTrap as e:
                if e.code!=0:return {'success':False,'runner':runner,'error':'Arrêt du programme de test.'}
    except (wasm.Trap,wasm.WasmtimeError):return {'success':False,'runner':runner,'error':'Exécution interrompue (budget CPU/mémoire ou erreur du programme).'}
    if overflow:raise ValueError('Sortie du programme trop volumineuse.')
    result=out.decode('utf-8','replace').splitlines();found=[r[17:] for r in result if r.startswith('NEMESIS_OBSERVED=')]
    if len(found)!=1:
        error=next((r.split('=',1)[1] for r in reversed(result) if r.startswith('NEMESIS_FAILURE=') and re.fullmatch('[A-Za-z0-9_]{1,64}',r.split('=',1)[1])),None)
        return {'success':False,'runner':runner,'error':'Aucun résultat vérifiable'+(' : '+error if error else '')+'.'}
    actual=json.loads(found[0]);
    if not isinstance(actual,list) or len(actual)!=len(cases):raise ValueError('Nombre de résultats inattendu.')
    def canon(v):return json.dumps(v,sort_keys=True,allow_nan=False,separators=(',',':'))
    rows=[]
    for i,(a,c) in enumerate(zip(actual,cases),1):
        ok=canon(a)==canon(c['expected']);row={'case':i,'passed':ok}
        if not ok:row['observed']=canon(a)[:450]
        rows.append(row)
    n=sum(x['passed'] for x in rows);return {'success':n==len(rows),'passed':n,'total':len(rows),'cases':rows,'runner':runner}


class Handler(BaseHTTPRequestHandler):
    timeout=5;calls=collections.deque()
    def log_message(self,*_):pass
    def do_POST(self):
        code=200
        try:
            if self.path!='/v1/python-tests' or self.headers.get('Origin') is not None or self.headers.get('Transfer-Encoding') is not None or self.headers.get_content_type()!='application/json':raise ValueError('Requête non admise.')
            size=int(self.headers.get('Content-Length','0'))
            if not 0<size<=128000:raise ValueError('Requête trop volumineuse.')
            now=time.monotonic()
            while self.calls and self.calls[0]<now-60:self.calls.popleft()
            if len(self.calls)>=20:code=429;raise ValueError('Exécuteur de tests occupé.')
            self.calls.append(now);obj=json.loads(self.rfile.read(size));ans=run(self.server.engine,self.server.module,self.server.runtime,obj)
        except (ValueError,RecursionError) as e:ans={'success':False,'error':str(e)[:140]};code=400 if code==200 else code
        except Exception:ans={'success':False,'error':'Exécuteur indisponible.'};code=503
        data=json.dumps(ans,ensure_ascii=False).encode();self.send_response(code);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(data)));self.send_header('Cache-Control','no-store');self.end_headers();self.wfile.write(data)


if __name__=='__main__':
    runtime=pathlib.Path(sys.argv[1]).resolve(strict=True);engine,module=build(runtime)
    with HTTPServer(('127.0.0.1',38687),Handler) as server:
        server.runtime=runtime;server.engine=engine;server.module=module;print('Exécuteur de tests WASI autonome prêt.',flush=True);server.serve_forever()
