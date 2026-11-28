"""Included only in debug. No keys, hostname overrides, alternate CA, or arbitrary proxy URLs."""
import sys


def active():
    store=sys.modules.get('mobile_agent');root=getattr(store,'_ROOT',None)
    return root is not None and (root/'.harbor-public-preview').is_file()


def configure(session):
    if active():
        # Local adb reverse -> a blind CONNECT gateway accepting only tokenharbor.ai:443.
        # The client still negotiates and verifies TLS with the official provider itself.
        session.proxies={'https':'http://127.0.0.1:39177'}


def read_web(name,args):
    """A separate RPC reader returns text, not a socket. Never pass auth headers or proxy config."""
    import http.client,json
    if not active() or name not in ('web_search','web_fetch'):raise ValueError('Lecteur de démonstration inactif.')
    endpoint='/v1/search' if name=='web_search' else '/v1/read'
    conn=http.client.HTTPConnection('127.0.0.1',39178,timeout=52)
    try:
        conn.request('POST',endpoint,json.dumps(args,ensure_ascii=False).encode(),{'Content-Type':'application/json','Connection':'close'})
        r=conn.getresponse();b=r.read(128001)
        if len(b)>128000:raise ValueError('Réponse Web trop volumineuse.')
        v=json.loads(b)
        if not isinstance(v,dict) or type(v.get('success')) is not bool:raise ValueError('Réponse Web invalide.')
        return v
    except (OSError,http.client.HTTPException):return {'success':False,'error':'Lecteur Web temporairement indisponible dans cette démo.'}
    finally:conn.close()


def python_vectors_ready():
    store=sys.modules.get('mobile_agent');root=getattr(store,'_ROOT',None)
    return active() and (root/'.wasi-python-preview-v1').is_file()


def python_vectors(source,function,cases):
    import http.client,json,re
    if not python_vectors_ready():raise ValueError('Exécuteur Python isolé non configuré.')
    data=json.dumps({'source':source,'function':function,'cases':cases},ensure_ascii=False,allow_nan=False)
    if len(data.encode())>128000 or re.search(r'(?:thk_live_|github_pat_|ghp_)[A-Za-z0-9_-]{8,}',data):raise ValueError('Source trop volumineuse ou contenant un jeton.')
    conn=http.client.HTTPConnection('127.0.0.1',39179,timeout=12)
    try:
        conn.request('POST','/v1/python-tests',data.encode(),{'Content-Type':'application/json','Connection':'close'});r=conn.getresponse();b=r.read(20001)
        if len(b)>20000:raise ValueError('Résultat trop volumineux.')
        obj=json.loads(b)
        if not isinstance(obj,dict) or type(obj.get('success')) is not bool:raise ValueError('Résultat de test invalide.')
        return obj
    except (OSError,http.client.HTTPException):return {'success':False,'error':'Exécuteur Python de démonstration indisponible ; aucun repli sur le téléphone.'}
    finally:conn.close()
