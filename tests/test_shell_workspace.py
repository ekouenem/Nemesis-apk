"""No network. Boundary/volume, multimodal wire and drawer tests. Real Linux/Android covered separately."""
import base64,importlib.util,json,os,sys,tempfile,unittest,zlib,struct
from pathlib import Path
from unittest.mock import patch
import mobile_agent as m
import tokenharbor_turn as turn
from providers import tokenharbor as th
from test_agent_tools import batch,chunk,final
from test_tokenharbor import DUMMY,OPTIONS,Transport
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('test_volume_transfer',ROOT/'app/src/debug/python/preview_tree.py');tree=importlib.util.module_from_spec(spec);spec.loader.exec_module(tree)

def png():
 def part(t,b):return struct.pack('!I',len(b))+t+b+struct.pack('!I',zlib.crc32(t+b))
 return b'\x89PNG\r\n\x1a\n'+part(b'IHDR',struct.pack('!2I5B',1,1,8,2,0,0,0))+part(b'IDAT',zlib.compress(b'\x00\x11\x8c\x77'))+part(b'IEND',b'')

class WorkspaceContract(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup);m.configure(tmp.name);p=patch.object(m.proot_runtime,'installed',return_value=True);p.start();self.addCleanup(p.stop);self.sid=self.new('work')
    def new(self,mode,proj=None):return json.loads(m.create_session(mode,proj))['id']
    def test_wire_image_contains_the_actual_pixels_but_no_binary_in_saved_journal(self):
        p=m._ensure_workspace(self.sid)/'témoin.png';p.write_bytes(png());responses=[Transport(batch(chunk(name='read_file',args=json.dumps({'path':p.name})))),Transport(final('Analyse du témoin.'))]
        with patch.object(th,'_http_session',side_effect=responses):r=json.loads(turn.send(self.sid,'Lis l’image témoin.','[]',json.dumps(dict(OPTIONS,images=True)),DUMMY))
        self.assertTrue(r['ok'],r);msg=responses[1].calls[0][2]['json']['messages'];self.assertEqual(msg[-2]['role'],'tool');self.assertEqual(msg[-2]['tool_call_id'],'call_one');part=msg[-1]['content'][1];self.assertEqual(base64.b64decode(part['image_url']['url'].split(',')[1]),png());rows=json.loads(m.get_session(self.sid))['messages'];self.assertEqual([v['role'] for v in rows],['user','tool','assistant']);self.assertTrue(json.loads(rows[1]['text'])['result']['media_prepared']);self.assertNotIn('base64',str(rows));self.assertEqual(turn._media_used({'messages':msg}),len(png()))
    def test_unsupported_media_is_not_sent_or_called_read_and_budget_is_enforced(self):
        p=m._ensure_workspace(self.sid)/'color.png';p.write_bytes(png());raw=m._tool('read_file',{'path':p.name},self.sid);self.assertTrue(raw['attachment_required']);
        for opts,limit in [(OPTIONS,4096),(dict(OPTIONS,images=True,model={'modalities':['text']}),4096),(dict(OPTIONS,images=True),3)]:
            with self.assertRaises(ValueError):turn._visual(self.sid,{'path':p.name},raw,opts,limit)
        with self.assertRaises(ValueError):turn._visual(self.sid,{'path':'../color.png'},raw,dict(OPTIONS,images=True),4096)
    def test_pdf_text_does_not_require_a_vision_model_and_visual_file_is_the_original(self):
        wheel=next((ROOT/'third_party/python').glob('pypdf-*.whl'));sys.path.insert(0,str(wheel));self.addCleanup(sys.path.remove,str(wheel))
        from pypdf import PdfWriter
        from pypdf.generic import DecodedStreamObject,NameObject,DictionaryObject
        writer=PdfWriter();page=writer.add_blank_page(width=252,height=182);font=DictionaryObject({NameObject('/Type'):NameObject('/Font'),NameObject('/Subtype'):NameObject('/Type1'),NameObject('/BaseFont'):NameObject('/Helvetica')});page[NameObject('/Resources')]=DictionaryObject({NameObject('/Font'):DictionaryObject({NameObject('/F1'):writer._add_object(font)})});stream=DecodedStreamObject();stream.set_data(b'BT /F1 12 Tf 20 75 Td (Atelier 674) Tj ET');page[NameObject('/Contents')]=writer._add_object(stream);writer.add_blank_page(width=100,height=100);p=m._ensure_workspace(self.sid)/'fiche.pdf';writer.write(p);r=m._tool('read_file',{'path':p.name,'count':1},self.sid);self.assertTrue(r['success'],r);self.assertEqual(r['pages'],2);self.assertIn('Atelier 674',r['content']);self.assertTrue(r['more']);self.assertNotIn('attachment_required',r);r=m._tool('read_file',{'path':p.name,'visual':True},self.sid);meta,part,n=turn._visual(self.sid,{'path':p.name,'visual':True},r,dict(OPTIONS,media=True),30000);self.assertEqual(base64.b64decode(part['file']['file_data'].split(',')[1]),p.read_bytes());self.assertEqual(meta['bytes'],n)
    def test_sections_work_code_legacy_and_pinned_project_order(self):
        code=self.new('code');chat=self.new('work');second=self.new('work');a=json.loads(m.project_create('Alpha'))['id'];b=json.loads(m.project_create('Beta'))['id'];p2=self.new('code',b);p1=self.new('code',a)
        with m._db() as db:db.execute("UPDATE sessions SET mode='chat' WHERE id=?",(chat,));db.execute('UPDATE sessions SET pinned=1 WHERE id=?',(self.sid,))
        def ids(*args):return [i['id'] for i in json.loads(m.sidebar_sessions(*args))]
        self.assertEqual(set(ids('agent')),{chat,second,self.sid});self.assertEqual(ids('agent')[0],self.sid);self.assertEqual(ids('code'),[code]);self.assertEqual(ids('projects'),[p1,p2]);self.assertEqual(ids('projects',b),[p2]);self.assertEqual(json.loads(m.sidebar_sessions('projects',a))[0]['project_name'],'Alpha')
    def test_volume_preserves_binary_and_executable_and_refuses_concurrent_edit(self):
        p=m._ensure_workspace(self.sid);(p/'a').write_bytes(b'initial');before=tree.scan(p);patch={'bin':['d',448],'bin/main':['f',493,base64.b64encode(b'\x7fELF\0data').decode()],'choice':['l',0,'bin/main']};tree.apply(p,before,patch);self.assertTrue(os.access(p/'bin/main',os.X_OK));self.assertEqual((p/'choice').read_bytes(),b'\x7fELF\0data');old=tree.scan(p);(p/'a').write_text('sauver');
        with self.assertRaises(ValueError):tree.apply(p,old,{'a':None})
        self.assertEqual((p/'a').read_text(),'sauver')
    def test_no_host_paths_links_or_special_file_are_imported(self):
        p=m._ensure_workspace(self.sid);(p/'known').write_bytes(b'intact');old=tree.scan(p)
        for patch in ({'../outside':['f',420,'']},{'escape':['l',0,'../../x']},{'cycle':['l',0,'cycle']},{'goto':['l',0,'.'],'goto/c':['f',420,'']},{'d':['l',0,'.'],'esc':['l',0,'d/../outside']},{'/bad':['d',511]},{'bad':['f',493,'%%%']}):
            with self.assertRaises((ValueError,OSError)):tree.apply(p,old,patch)
            self.assertEqual(tree.scan(p),old)
    def test_no_public_host_or_proot_fallback_and_no_parameter_injection(self):
        with patch.object(m,'_public_demo',return_value=True),patch.object(m,'_demo_shell_ready',return_value=False),patch.object(m.proot_runtime,'execute',side_effect=AssertionError()):self.assertFalse(m._execute_bash('command -v sed',10,self.sid)['success']);self.assertNotIn('bash',m._agent_inventory('work',self.sid));self.assertFalse(m._runtime_info(self.sid)['probe_ran']);self.assertFalse(json.loads(m.environment_execute('alpine','pwd'))['success']);self.assertFalse(json.loads(m.environment_terminal_start('alpine'))['success'])
        with patch.object(m,'_public_demo',return_value=True),patch.object(m,'_demo_shell_ready',return_value=True),patch.object(m,'_guest_call',return_value={'success':True,'executor':'alpine-vm'}) as g:
            spec=m._agent_inventory('work',self.sid);self.assertTrue(m._dispatch_agent_tool('work',self.sid,'bash',{'command':'type -P sed','sync_workspace':False},spec)['success']);g.assert_called_once_with(self.sid,'direct',command='type -P sed',timeout=120);self.assertFalse(m._dispatch_agent_tool('work',self.sid,'bash',{'command':'pwd','scope':'autre'},spec)['success']);self.assertNotIn('enum',spec['bash']['function']['parameters']['properties']['command'])

    def test_private_preview_returns_the_real_launcher_result(self):
        sid=self.new('code')
        with patch.object(m,'_public_demo',return_value=False),patch.object(m.proot_runtime,'preview_start',return_value=json.dumps({'success':True,'port':8126,'url':'http://127.0.0.1:8126'})) as start:
            result=m._dispatch_agent_tool('code',sid,'web_preview_start',{'path':'.','command':'busybox httpd -f -p 8126','port':8126},m._agent_inventory('code',sid));self.assertTrue(result['success'],result);self.assertEqual(result['port'],8126);self.assertEqual(start.call_count,1)

    def test_stale_shell_refusal_not_accepted_as_a_measurement(self):
        from turn_outcome import Outcome
        reply='Mon shell est limité à des commandes prédéfinies.'
        for mode in ('work','code'):
            probe=Outcome(mode,'Est-ce que un_programme_234 est installé ?',{'bash'});self.assertEqual(probe.decide(reply)[0],'continue');self.assertEqual(probe.decide(reply)[0],'blocked');probe.observe('bash',{'success':False,'exit_code':1});self.assertEqual(probe.decide('Aucun chemin trouvé.')[0],'final')
        for text,tools in [('Comment savoir si foo est installé ?',{'bash'}),('Foo est installé ?',{})]:self.assertEqual(Outcome('work',text,tools).decide(reply)[0],'final')

    def test_public_writer_uses_the_same_lock_as_phone_volume_publication(self):
        import threading
        started=threading.Event();finished=threading.Event();results=[]
        def writer():
            started.set();results.append(m._tool('write_file',{'path':'lien.txt','content':'gardé'},self.sid));finished.set()
        with patch.object(m,'_public_demo',return_value=True):
            with m._WORKSPACE_LOCK:
                t=threading.Thread(target=writer);t.start();self.assertTrue(started.wait(2));self.assertFalse(finished.wait(.1))
            self.assertTrue(finished.wait(5));t.join();self.assertTrue(results[0]['success']);self.assertEqual((m._ensure_workspace(self.sid)/'lien.txt').read_text(),'gardé')
