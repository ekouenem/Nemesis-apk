"""Actual workspace actions; fake network only at the adapter boundary. No account or model."""
import json
import sys
import tempfile
import types
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock,patch
from xml.etree import ElementTree as ET
import mobile_agent as m
import agent_capabilities as caps


class Workbench(unittest.TestCase):
    def setUp(self):
        t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup);m.configure(str(Path(t.name)/'files'))
        for obj,name,val in [(m,'_public_demo',True),(m,'_demo_shell_ready',True),(m.proot_runtime,'installed',True)]:
            ctx=patch.object(obj,name,return_value=val);ctx.start();self.addCleanup(ctx.stop)
        self.sids={mode:json.loads(m.create_session(mode))['id'] for mode in ('work','code')}
        for mode,sid in self.sids.items():m.rename_session(sid,'Essai '+mode)
    def act(self,mode,name,**args):
        sid=self.sids[mode];return m._dispatch_agent_tool(mode,sid,name,args,m._agent_inventory(mode,sid))
    def put(self,mode,path,content):self.assertTrue(self.act(mode,'write_file',path=path,content=content)['success'])
    def test_screen_and_native_registry_same_context_without_creating_sessions(self):
        before=json.loads(m.list_sessions());debug=types.SimpleNamespace(python_vectors_ready=lambda:True)
        with patch.dict(sys.modules,harbor_demo_transport=debug):
            for mode in self.sids:
                sid=self.sids[mode];offered=m._agent_inventory(mode,sid)
                # An incorrect UI mode argument must not change the mode of an existing conversation.
                screen=json.loads(m.capability_list('code' if mode=='work' else 'work',sid));self.assertEqual({i['name'] for i in screen},set(offered));self.assertEqual(len(screen),20 if mode=='work' else 30)
                self.assertEqual({x['name'] for x in json.loads(m.capability_list(mode))},set(offered));self.assertTrue(all(i['group'] and i['description'] for i in screen))
            self.assertEqual(before,json.loads(m.list_sessions()))
        with patch.dict(sys.modules,harbor_demo_transport=types.SimpleNamespace(python_vectors_ready=lambda:False)):
            self.assertNotIn('run_python_tests',m._agent_inventory('code',self.sids['code']))
    def test_office_round_trip_collision_and_paths(self):
        args={'filename':'Note.docx','title':'Résultats & sources','paragraphs':['A < B','État\nTerminé.']};r=self.act('work','create_document',**args);self.assertTrue(r['success'],r)
        root=Path(m.workspace_root(self.sids['work']));doc=root/r['path'];first=doc.read_bytes()
        with zipfile.ZipFile(doc) as z:
            self.assertIsNone(z.testzip());x=ET.fromstring(z.read('word/document.xml'));self.assertIn('Résultats & sources',' '.join(x.itertext()));self.assertIn('A < B',list(x.itertext()))
        second=self.act('work','create_document',**args);self.assertNotEqual(r['path'],second['path']);self.assertEqual(first,doc.read_bytes());self.assertTrue((root/second['path']).is_file())
        for filename in ['../extérieur.docx','note.txt','/workspace/invalide.docx']:
            self.assertFalse(self.act('work','create_document',**dict(args,filename=filename))['success'])
        self.assertFalse(self.act('work','create_document',**dict(args,paragraphs=['contrôle\x01']))['success'])
    def test_spreadsheet_numeric_boolean_and_formula_text_remains_text(self):
        r=self.act('work','create_spreadsheet',filename='suivi.xlsx',rows=[['Total','Source'],[12.5,'=1+1'],[True,None]]);self.assertTrue(r['success'],r);root=Path(m.workspace_root(self.sids['work']))
        with zipfile.ZipFile(root/r['path']) as z:
            xml=ET.fromstring(z.read('xl/worksheets/sheet1.xml'));ns={'s':'http://schemas.openxmlformats.org/spreadsheetml/2006/main'}
            cells={c.get('r'):c for c in xml.findall('.//s:c',ns)};self.assertEqual(cells['A2'].find('s:v',ns).text,'12.5');self.assertEqual(cells['B2'].get('t'),'inlineStr');self.assertEqual(list(cells['B2'].itertext()),['=1+1']);self.assertFalse(xml.findall('.//s:f',ns));self.assertEqual(cells['A3'].get('t'),'b');self.assertNotIn('B3',cells)
    def test_csv_exact_decimal_and_numbered_excerpt_and_invalid_input(self):
        self.put('work','data.csv','nom;prix\n"x;y";0.1\ny;0.2\nz;\n');r=self.act('work','analyze_csv',path='data.csv',delimiter=';');self.assertEqual(r['data_rows'],3);col=r['columns'][1];self.assertEqual((col['sum'],col['empty'],col['numeric']),('0.3',1,2))
        lines=self.act('work','read_lines',path='data.csv',start=2,count=2);self.assertEqual(lines['lines'],['"x;y";0.1','y;0.2']);self.assertEqual(lines['start'],2);self.assertEqual(lines['total_lines'],4)
        self.put('work','bad.csv','a,b\nx\n');self.assertFalse(self.act('work','analyze_csv',path='bad.csv')['success']);self.assertFalse(self.act('work','read_lines',path='data.csv',start=0)['success'])
    def test_source_outline_and_diff_do_not_execute_code(self):
        self.put('code','a.py','class A:\n    def f(self):\n        return 1\nraise RuntimeError()\n');self.put('code','b.py','class A:\n    def f(self):\n        return 2\nraise RuntimeError()\n')
        self.assertEqual([(x['name'],x['line']) for x in self.act('code','code_outline',path='a.py')['symbols']],[('A',1),('A.f',2)]);r=self.act('code','diff_files',before='a.py',after='b.py');self.assertIn('--- a.py',r['diff']);self.assertIn('+        return 2',r['diff']);self.assertFalse(r['equal']);self.assertTrue(self.act('code','diff_files',before='a.py',after='a.py')['equal']);self.assertFalse(self.act('work','code_outline',path='a.py')['success'])
    def test_sql_executes_and_compares_in_isolation(self):
        self.put('code','math.sql','SELECT ? * 3, upper(?)');r=self.act('code','run_sql_tests',path='math.sql',cases=[dict(params=[4,'oui'],expected=[[12,'OUI']]),dict(params=[-2,'a'],expected=[[-5,'A']])]);self.assertFalse(r['success']);self.assertEqual(r['passed'],1);self.assertEqual(r['total'],2);self.assertIn('-6',r['cases'][1]['observed']);self.put('code','write.sql','CREATE TABLE x(y)');self.assertFalse(self.act('code','run_sql_tests',path='write.sql',cases=[dict(params=[],expected=[])])['success'])
    def test_wasi_dispatch_reads_only_selected_file_not_app_python(self):
        self.put('code','a.py','def twice(x):return x*2');cases=[{'args':[4],'expected':8}];debug=types.SimpleNamespace(python_vectors_ready=lambda:True,python_vectors=Mock(return_value={'success':True,'passed':1}))
        with patch.dict(sys.modules,harbor_demo_transport=debug):
            r=self.act('code','run_python_tests',path='a.py',function='twice',cases=cases);self.assertEqual(r['passed'],1);debug.python_vectors.assert_called_once_with('def twice(x):return x*2','twice',cases)
            self.assertFalse(self.act('work','run_python_tests',path='a.py',function='twice',cases=cases)['success']);self.assertFalse(self.act('code','run_python_tests',path='../a.py',function='twice',cases=cases)['success']);self.assertEqual(debug.python_vectors.call_count,1)
    def test_work_and_code_select_public_reader_not_provider_proxy(self):
        ans={'success':True,'url':'https://example.org/','content':'document'};debug=types.SimpleNamespace(python_vectors_ready=lambda:False,read_web=Mock(return_value=ans))
        with patch.dict(sys.modules,harbor_demo_transport=debug),patch.object(m.web_documents,'read_page',side_effect=AssertionError('unexpected direct request')):
            for mode in self.sids:
                for name,args in [('web_fetch',{'url':'https://example.org/'}),('web_search',{'query':'document'})]:self.assertEqual(self.act(mode,name,**args),ans);debug.read_web.assert_called_with(name,args)
    def test_private_project_runner_uses_selected_linux_and_propagates_real_failure(self):
        m._public_demo.return_value=False
        with patch.object(m,'_execute_bash',return_value={'success':False,'exit_code':127,'error':'python3 introuvable'}) as run:
            result=self.act('code','test_project',runner='unittest',path='sous projet');self.assertFalse(result['success']);self.assertEqual(run.call_args.args,("cd './sous projet' && python3 -m unittest discover",120,self.sids['code']));self.assertFalse(self.act('work','test_project',runner='unittest')['success']);self.assertEqual(run.call_count,1)
    def test_native_prompt_short_and_resumed_textual_delta_no_system_or_history(self):
        sid=self.sids['work'];native=m._system_prompt('work',sid,native=True);self.assertLess(len(native),1500);self.assertIn('NEMESIS Agent.',native);self.assertNotIn('```',native);self.assertNotIn('FEEDBACK',native)
        with m._db() as db:db.execute('UPDATE sessions SET conversation_url=? WHERE id=?',('https://chat.deepseek.com/a/chat/s/synthetic',sid))
        m._message(sid,'assistant','HISTORIQUE_A_NE_PAS_REJOUER');provider=Mock();provider.url='synthetic';provider.send_message.return_value={'success':True,'response':'OK'}
        with patch.object(m,'SessionProvider',return_value=provider):
            self.assertTrue(json.loads(m.send(sid,'Demande un.'))['ok']);c=provider.send_message.call_args;self.assertEqual(c.kwargs['system_prefix'],'');self.assertIn('create_document(',c.args[0]);self.assertIn('read_lines(',c.args[0]);self.assertIn('web_fetch(',c.args[0]);self.assertNotIn('run_sql_tests(',c.args[0]);self.assertNotIn('HISTORIQUE_A_NE_PAS_REJOUER',c.args[0]);self.assertTrue(json.loads(m.send(sid,'Demande deux.'))['ok']);self.assertEqual(provider.send_message.call_args.args[0],'Demande deux.');self.assertEqual(provider.send_message.call_args.kwargs['system_prefix'],'')
    def test_timeline_delta_and_history_use_row_ids_and_do_not_mix_threads(self):
        a,b=self.sids.values();m._message(b,'assistant','étranger');mid=m._tool_start(a,'test',{});m._message(a,'user','texte');bookmark=json.loads(m.get_session(a,1))['messages'][0]['id'];m._tool_finish(mid,'test',{},dict(success=True))
        for i in range(45):m._message(a,'assistant','étape '+str(i))
        d=json.loads(m.timeline_delta(a,bookmark,json.dumps([mid])));self.assertTrue(d['more']);self.assertEqual(len(d['messages']),41);self.assertNotIn('étranger',str(d));self.assertTrue(json.loads(d['messages'][0]['text'])['result']['success']);tail=d['messages'][-1]['id'];end=json.loads(m.timeline_delta(a,tail));self.assertFalse(end['more']);self.assertEqual(len(end['messages']),5)
        early=json.loads(m.earlier_messages(a,bookmark));self.assertFalse(early['more']);self.assertEqual([i['id'] for i in early['messages']],[mid])
