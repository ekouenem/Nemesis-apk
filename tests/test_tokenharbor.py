"""Regression suite: no provider account, WebView, credits or live network needed."""
import base64
import json
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import Mock,patch

import mobile_agent as db
from providers import tokenharbor as th
import tokenharbor_turn as turn

DUMMY='offline-fixture-key'
MODEL={'id':'fixture:one','context':0,'efforts':['low','high'],'can_disable':False,'modalities':['text','image','audio','document']}
OPTIONS={'model':MODEL,'context':0,'output':0,'effort':'','images':False,'media':False}

def gen(s):return {'role':'user','text':s,'attachments':[]}

class Reply:
    def __init__(self,code=200,body=b'',lines=()):self.status_code=code;self.body=body;self.lines=lines
    def __enter__(self):return self
    def __exit__(self,*a):pass
    def iter_content(self,n):yield self.body
    def iter_lines(self,**kwargs):yield from self.lines

class Transport:
    def __init__(self,r):self.r=r;self.calls=[];self.trust_env=True
    def __enter__(self):return self
    def __exit__(self,*a):pass
    def get(self,url,**kw):self.calls.append(('GET',url,kw));return self.r
    def post(self,url,**kw):self.calls.append(('POST',url,kw));return self.r

class HarborTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);db.configure(self.tmp.name);self.root=Path(self.tmp.name)/'attachments';self.root.mkdir();self.sid=json.loads(db.create_session('work'))['id']
    def send(self,text,files=None,opts=None):return json.loads(turn.send(self.sid,text,json.dumps(files or []),json.dumps(opts or OPTIONS),DUMMY))
    def records(self):
        with db._db() as con:return [tuple(r) for r in con.execute('SELECT role,text FROM messages WHERE session_id=? ORDER BY id',(self.sid,))]
    def test_catalog_uses_fixed_https_and_preserves_unknowns(self):
        body={'data':[{'id':'model-b','reasoning':{'efforts':[],'can_disable':False},'architecture':{'input_modalities':['text']},'context_length':4000},{'id':'model-a'},{'id':''}]};t=Transport(Reply(body=json.dumps(body).encode()))
        with patch.object(th.requests,'Session',return_value=t):models=th.catalog(DUMMY)
        self.assertEqual([m['id'] for m in models],['model-a','model-b']);self.assertIsNone(models[0]['efforts']);self.assertIsNone(models[0]['modalities']);self.assertEqual(models[1]['efforts'],[]);self.assertEqual(models[1]['context'],4000)
        self.assertFalse(t.trust_env);m,url,p=t.calls[0];self.assertEqual((m,url),('GET',th.BASE+'/models'));self.assertEqual(p['headers']['Authorization'],'Bearer '+DUMMY);self.assertFalse(p['allow_redirects'])
    def test_switch_from_nemapi_sends_full_session_once_and_keeps_its_state(self):
        db._message(self.sid,'user','ancienne question');db._message(self.sid,'assistant','ancienne réponse');db._message(self.sid,'tool','private technical record');db._message(self.sid,'error','diagnostic technique');other=json.loads(db.create_session('code'))['id'];db._message(other,'user','autre discussion')
        with db._db() as c:c.execute('UPDATE sessions SET uncertain=1,conversation_url=? WHERE id=?',('private-session-marker',self.sid))
        with patch.object(th,'complete',side_effect=['première réponse','seconde réponse']) as net,patch.object(db,'SessionProvider',side_effect=AssertionError('NemApi appelé')):
            self.assertTrue(self.send('premier nouveau message')['ok']);self.assertTrue(self.send('deuxième message')['ok'])
        def content(i):return [m['content'] for m in net.call_args_list[i].args[1]['messages'][1:]]
        self.assertEqual(content(0),['ancienne question','ancienne réponse','premier nouveau message']);self.assertEqual(content(1),content(0)+['première réponse','deuxième message']);self.assertEqual(net.call_count,2)
        with db._db() as c:self.assertEqual(tuple(c.execute('SELECT uncertain,conversation_url FROM sessions WHERE id=?',(self.sid,)).fetchone()),(1,'private-session-marker'))
        self.assertFalse(json.loads(db.send(self.sid,'reprise NemApi'))['ok']);self.assertNotIn('private-session-marker',json.dumps(net.call_args.args[1]));self.assertNotIn(DUMMY,json.dumps(net.call_args.args[1]))
    def test_no_pseudo_tool_execution_or_session_metadata(self):
        answer='Exemple de carte : {"type":"todo","content":{"action":"list"}}'
        with patch.object(th,'complete',return_value=answer) as net,patch.object(db,'_tool',side_effect=AssertionError()):self.assertTrue(self.send('explique')['ok'])
        self.assertNotIn('nemesis_session',net.call_args.args[1]);self.assertEqual(self.records()[-1],('assistant',answer))
    def test_context_overflow_is_explicit_before_submission(self):
        db._message(self.sid,'user','ancien '+('x'*400));before=self.records()
        with patch.object(th,'complete') as net:r=self.send('suite',opts={**OPTIONS,'context':30,'output':8})
        self.assertFalse(r['ok']);self.assertTrue(r['not_submitted']);net.assert_not_called();self.assertEqual(self.records(),before)
    def test_effort_and_output_are_not_context_length(self):
        p=th.make_payload([],gen('salut'),{**OPTIONS,'context':4096,'output':123,'effort':'high'},self.root);self.assertEqual(p['max_tokens'],123);self.assertNotIn('context_window',p);self.assertEqual(p['reasoning_effort'],'high');p=th.make_payload([],gen('salut'),OPTIONS,self.root);self.assertNotIn('reasoning_effort',p);self.assertNotIn('max_tokens',p)
        with self.assertRaises(th.HarborError):th.make_payload([],gen('a'),{**OPTIONS,'effort':'none'},self.root)
        p=th.make_payload([],gen('a'),{**OPTIONS,'model':{**MODEL,'can_disable':True},'effort':'none'},self.root);self.assertEqual(p['reasoning_effort'],'none')
    def test_supported_images_documents_and_audio_in_history(self):
        files=[]
        for name,mime,data in [('p.png','image/png',b'\x89PNG'),('a.wav','audio/wav',b'RIFF'),('f.pdf','application/pdf',b'%PDF-'),('t.txt','text/plain','français'.encode())]:
            p=self.root/name;p.write_bytes(data);files.append({'name':name,'mime':mime,'path':str(p)})
        with patch.object(th,'complete',return_value='ok') as net:
            self.assertTrue(self.send('analyse',files,{**OPTIONS,'images':True,'media':True})['ok']);p=net.call_args.args[1];parts=p['messages'][-1]['content'];self.assertEqual([x['type'] for x in parts],['text','image_url','input_audio','file','text']);self.assertEqual(parts[1]['image_url']['url'],'data:image/png;base64,'+base64.b64encode(b'\x89PNG').decode());self.assertNotIn(str(self.root),json.dumps(p));self.assertTrue(self.send('encore',opts={**OPTIONS,'images':True,'media':True})['ok']);self.assertEqual(net.call_args.args[1]['messages'][1]['content'],parts)
    def test_explicitly_unsupported_or_disabled_media_not_sent(self):
        p=self.root/'a.png';p.write_bytes(b'image');f={'name':'a.png','mime':'image/png','path':str(p)}
        with patch.object(th,'complete') as net:
            for cfg in (OPTIONS,{**OPTIONS,'model':{**MODEL,'modalities':['text']},'images':True}):self.assertTrue(self.send('a',[f],cfg)['not_submitted'])
            net.assert_not_called()
        db._message(self.sid,'user','avec image',attachments=[f]);p.unlink()
        with patch.object(th,'complete',return_value='ok') as net:self.assertTrue(self.send('suite',opts={**OPTIONS,'images':True})['ok']);self.assertIn('indisponible',net.call_args.args[1]['messages'][1]['content'])
    def test_outside_private_attachment_dir_refused(self):
        outside=Path(self.tmp.name)/'other.txt';outside.write_text('private');p=self.root/'x.txt';p.symlink_to(outside)
        with patch.object(th,'complete') as net:self.assertTrue(self.send('non',[{'name':'x.txt','mime':'text/plain','path':str(p)}],{**OPTIONS,'media':True})['not_submitted']);net.assert_not_called()
    def test_stream_one_post_reasoning_not_in_transcript(self):
        def event(d,finish=None):return 'data: '+json.dumps({'choices':[{'delta':d,'finish_reason':finish}]})
        t=Transport(Reply(lines=[': heartbeat',event({'reasoning_content':'interne'}),event({'content':'Bon'}),event({'content':'jour'},'stop'),'data: [DONE]']))
        with patch.object(th.requests,'Session',return_value=t):r=self.send('salut')
        self.assertEqual(r['text'],'Bonjour');self.assertEqual(len(t.calls),1);kind,url,k=t.calls[0];self.assertEqual((kind,url),('POST',th.BASE+'/chat/completions'));self.assertFalse(k['allow_redirects']);self.assertTrue(k['json']['stream']);self.assertNotIn('interne',str(self.records()))
    def test_credit_auth_rate_limit_and_redirect_never_retry_or_leak(self):
        for code in [301,400,401,402,403,429,503]:
            with self.subTest(code=code):
                t=Transport(Reply(code,('sensitive: '+DUMMY).encode()));
                with patch.object(th.requests,'Session',return_value=t),patch.object(db,'SessionProvider',side_effect=AssertionError()):r=self.send('suite')
                self.assertFalse(r['ok']);self.assertNotIn(DUMMY,str(r));self.assertEqual(len(t.calls),1);self.assertNotIn(DUMMY,str(self.records()))
    def test_interrupted_stream_is_not_a_complete_answer(self):
        t=Transport(Reply(lines=['data: {"choices":[{"delta":{"content":"début"}}]}']))
        with patch.object(th.requests,'Session',return_value=t):r=self.send('suite')
        self.assertFalse(r['ok']);self.assertIn('partiel',str(self.records()));self.assertEqual(json.loads(db.live_progress(self.sid))['text'],'');self.assertEqual(len(t.calls),1)
    def test_invalid_keys_and_cancel_dont_start_network(self):
        for k in ['', 'broken\nheader']:
            with self.assertRaises(th.HarborError):th.key_header(k)
        stop=threading.Event();stop.set()
        with patch.object(th.requests,'Session') as http:
            with self.assertRaises(th.HarborError):th.complete(DUMMY,{},lambda s:None,stop)
            http.assert_not_called()
