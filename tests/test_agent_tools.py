"""Android agent contract: native wire protocol → scoped action → real feedback → final answer."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import agent_capabilities as caps
import mobile_agent as m
import tokenharbor_turn as turn
from providers import tokenharbor as h
from test_tokenharbor import DUMMY,OPTIONS,Reply,Transport


def evt(delta, finish=None):
    return 'data: '+json.dumps({'choices':[{'index':0,'finish_reason':finish,'delta':delta}]})

def chunk(i=0, id='call_one', name='runtime_info', args='{}'):
    return {'index':i,'id':id,'type':'function','function':{'name':name,'arguments':args}}

def batch(*calls,done=True,reason='tool_calls'):
    return Reply(lines=[evt({'tool_calls':list(calls)}),evt({},reason)]+(['data: [DONE]'] if done else []))

def final(text='terminé'):
    return Reply(lines=[evt({'content':text},'stop'),'data: [DONE]'])


class AgentContract(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup);m.configure(tmp.name)
        linux=patch.object(m.proot_runtime,'installed',side_effect=lambda env:env=='alpine');linux.start();self.addCleanup(linux.stop)
        pub=patch.object(m,'_public_demo',return_value=True);pub.start();self.addCleanup(pub.stop)
        self.sid=self.new('work')
    def new(self,mode):return json.loads(m.create_session(mode))['id']
    def send(self,text='vérifie',opts=None):return json.loads(turn.send(self.sid,text,'[]',json.dumps(opts or OPTIONS),DUMMY))
    def rows(self):return json.loads(m.get_session(self.sid))['messages']
    def cards(self):return [json.loads(i['text']) for i in self.rows() if i['role']=='tool']
    def transport(self,*responses):
        transports=[Transport(r) for r in responses];ctx=patch.object(h,'_http_session',side_effect=transports);mock=ctx.start();self.addCleanup(ctx.stop);return mock,transports
    def test_real_dispatch_and_correlated_observations_in_both_modes(self):
        for mode in ('work','code'):
            with self.subTest(mode=mode):
                self.sid=self.new(mode)
                parts=[evt({'tool_calls':[chunk(name='write_',args='{"path":"a.txt",')]}),evt({'tool_calls':[{'index':0,'function':{'name':'file','arguments':'"content":"témoin"}'}}]},'tool_calls'),'data: [DONE]']
                mock,tt=self.transport(Reply(lines=parts),batch(chunk(id='call_read',name='read_file',args='{"path":"a.txt"}')),final())
                self.assertTrue(self.send()['ok']);self.assertEqual(mock.call_count,3)
                payloads=[t.calls[0][2]['json'] for t in tt];a,b,c=payloads
                self.assertIn('NEMESIS '+('Agent' if mode=='work' else 'Code'),a['messages'][0]['content']);self.assertNotIn('assistant personnel',str(a));self.assertNotIn('nemesis123',str(a))
                names={t['function']['name'] for t in a['tools']};self.assertIn('runtime_info',names);self.assertEqual('check_syntax' in names,mode=='code');self.assertFalse({'android_device','delete_file','automation_schedule','mcp_call','memory_get','git'}&names)
                self.assertEqual([t['role'] for t in c['messages']],['system','user','assistant','tool','assistant','tool']);self.assertEqual(b['messages'][-1]['tool_call_id'],'call_one');self.assertEqual(c['messages'][-1]['tool_call_id'],'call_read');self.assertEqual(json.loads(c['messages'][-1]['content'])['content'],'témoin');self.assertEqual(Path(m.workspace_root(self.sid),'a.txt').read_text(),'témoin')
                self.assertTrue(all(card['result']['success'] for card in self.cards()));self.assertEqual([x['role'] for x in self.rows()],['user','tool','tool','assistant']);self.assertNotIn(DUMMY,str(payloads))
    def test_no_environment_still_has_an_honest_diagnostic(self):
        with m._db() as con: con.execute("INSERT OR REPLACE INTO preferences VALUES('execution_environment','none')")
        _,tt=self.transport(batch(chunk()),final('Aucun Linux sélectionné.'))
        with patch.object(m.proot_runtime,'execute',side_effect=AssertionError('host fallback')):self.assertTrue(self.send()['ok'])
        names={t['function']['name'] for t in tt[0].calls[0][2]['json']['tools']};self.assertIn('runtime_info',names);self.assertFalse({'bash','read_file','write_file'}&names);r=self.cards()[0]['result'];self.assertIsNone(r['selected']);self.assertFalse(r['probe_ran']);self.assertIn('alpine',r['installed_local'])
    def test_real_probe_return_not_synthesized_from_settings(self):
        data='kernel_name=Linux\nkernel_release=test42\narchitecture=i686\nworkspace=/workspace\nID=alpine\nVERSION_ID=3.22.8\nfound=sh\nmissing=node\nignored=NEVER\n'
        _,tt=self.transport(batch(chunk()),final());fn=m.proot_runtime
        with patch.object(m,'_public_demo',return_value=False),patch.object(fn,'execute',return_value=json.dumps({'success':True,'output':data})) as exec_:
            self.assertTrue(self.send()['ok']);self.assertEqual(exec_.call_args.args[0],m._RUNTIME_PROBE);self.assertEqual(exec_.call_args.args[-1],'alpine')
        obs=self.cards()[0]['result'];self.assertTrue(obs['probe_ran']);self.assertEqual(obs['facts']['kernel_release'],'test42');self.assertNotIn('NEVER',str(tt[1].calls));self.assertEqual(obs['commands_not_found'],['node'])
    def test_code_syntax_checker_never_executes_source(self):
        self.sid=self.new('code');root=m._ensure_workspace(self.sid);(root/'a.py').write_text('raise RuntimeError("ne pas exécuter")');(root/'a.json').write_text('{]');offered=m._agent_inventory('code',self.sid)
        for path,ok in [('a.py',True),('a.json',False),('../elsewhere.py',False)]:
            r=m._dispatch_agent_tool('code',self.sid,'check_syntax',{'path':path},offered);self.assertEqual(r['success'],ok);self.assertFalse(r.get('executed',False))
    def test_unauthorized_tools_rejected_but_shell_accepts_programs_and_scripts_in_guest(self):
        spec=m._agent_inventory('work',self.sid)
        for n,a in [('check_syntax',{'path':'a.py'}),('mcp_call',{}),('android_device',{'action':'list_apps'}),('runtime_info',{'sid':'other'}),('bash',{'command':'pwd','timeout':True}),('status',{})]:
            with self.subTest(n=n,a=a),patch.object(m,'_tool',side_effect=AssertionError('dispatched')):
                self.assertFalse(m._dispatch_agent_tool('work',self.sid,n,a,spec)['success'])
        self.assertNotIn('bash',spec)  # no public fallback to the PRoot app UID before VM provisioning
        with patch.object(m,'_demo_shell_ready',return_value=True),patch.object(m,'_guest_call',return_value={'success':True,'output':'/bin/sed'}) as guest:
            spec=m._agent_inventory('work',self.sid);self.assertNotIn('enum',spec['bash']['function']['parameters']['properties']['command']);cmd='p=sed; command -v "$p" | head -1';self.assertTrue(m._dispatch_agent_tool('work',self.sid,'bash',{'command':cmd},spec)['success']);guest.assert_called_once_with(self.sid,'run',command=cmd,timeout=120)
    def test_connectors_and_project_scope_are_not_shared_by_sessions(self):
        a=caps.inventory('work',local=True,ssh=False,public=False,memory=True,project=False,google=True,mcp=True)
        c=caps.inventory('code',local=True,ssh=False,public=False,memory=False,project=True,google=True,mcp=False)
        self.assertLessEqual(caps.GOOGLE,a.keys());self.assertFalse(caps.GOOGLE & c.keys());self.assertNotIn('project_memory_add',a);self.assertIn('project_memory_add',c);self.assertNotIn('memory_get',c);self.assertNotIn('mcp_call',c);self.assertIn('mcp_call',a);self.assertIn('git',c);self.assertNotIn('git',a)
    def test_bad_batch_never_runs_a_prefix(self):
        responses=[batch(chunk(),done=False),batch(chunk(),reason='length'),batch(chunk(args='{')),batch(chunk(args='{"x":1,"x":2}')),batch(chunk(),chunk(i=1)),batch(chunk(),chunk(i=1,id='call_two',args='[1]'))]
        for response in responses:
            self.sid=self.new('work');http,_=self.transport(response)
            with patch.object(m,'_tool',side_effect=AssertionError()):self.assertFalse(self.send()['ok'])
            self.assertEqual(http.call_count,1);self.assertEqual(self.cards(),[])
    def test_reused_call_id_does_not_repeat_write(self):
        self.transport(batch(chunk(name='write_file',args='{"path":"a.txt","content":"1"}')),batch(chunk(name='write_file',args='{"path":"a.txt","content":"2"}')))
        r=self.send();self.assertFalse(r['ok']);self.assertEqual(Path(m.workspace_root(self.sid),'a.txt').read_text(),'1');self.assertEqual(len(self.cards()),1)
    def test_ambiguous_second_request_does_not_redo_action_or_switch_engine(self):
        t,_=self.transport(batch(chunk(name='write_file',args='{"path":"a.txt","content":"1"}')),Reply(lines=[]))
        with patch.object(m,'SessionProvider',side_effect=AssertionError()):r=self.send()
        self.assertFalse(r['ok']);self.assertFalse(r['not_submitted']);self.assertEqual(t.call_count,2);self.assertEqual(len(self.cards()),1);self.assertEqual(self.rows()[-1]['role'],'error')
    def test_cancellation_between_actions_does_not_dispatch_the_rest(self):
        t,_=self.transport(batch(chunk(),chunk(i=1,id='two',name='automation_now')))
        def stop(*args):m.cancel();return {'success':True}
        with patch.object(m,'_tool',side_effect=stop) as called:r=self.send()
        self.assertFalse(r['ok']);self.assertEqual(t.call_count,1);self.assertEqual(called.call_count,1);self.assertEqual(len(self.cards()),1)
    def test_followup_budget_includes_tools_and_new_tool_result(self):
        t,_=self.transport(batch(chunk()));
        with patch.object(m,'_tool',return_value={'success':True,'output':'A'*20000}):r=self.send(opts={**OPTIONS,'context':4900})
        self.assertFalse(r['ok']);self.assertFalse(r['not_submitted']);self.assertIn('trop long',r['error']);self.assertEqual(t.call_count,1);self.assertEqual(len(self.cards()),1)
    def test_feedback_excludes_key_and_old_tool_records(self):
        m._message(self.sid,'tool','private-old-log');m._message(self.new('code'),'user','private-other-thread');_,tt=self.transport(batch(chunk()),final())
        with patch.object(m,'_tool',return_value={'success':True,'note':'Bearer '+DUMMY}):self.assertTrue(self.send()['ok'])
        body=str(tt[1].calls[0][2]['json']);self.assertNotIn(DUMMY,body);self.assertNotIn('private-old-log',body);self.assertNotIn('private-other-thread',body);self.assertNotIn(DUMMY,self.rows()[-2]['text'])
    def test_interleaved_native_calls_keep_original_order_and_ids(self):
        r=Reply(lines=[evt({'tool_calls':[chunk(i=1,id='two',name='automation_now',args='{'),chunk(i=0,id='one',name='runtime_info',args='{')]}),evt({'tool_calls':[{'index':0,'function':{'arguments':'}'}},{'index':1,'function':{'arguments':'}'}}]},'tool_calls'),'data: [DONE]'])
        _,tt=self.transport(r,final());
        with patch.object(m,'_tool',side_effect=lambda name,*_:{'success':True,'observed':name}):self.assertTrue(self.send()['ok'])
        msgs=tt[1].calls[0][2]['json']['messages'][-2:];self.assertEqual([(v['tool_call_id'],json.loads(v['content'])['observed']) for v in msgs],[('one','runtime_info'),('two','automation_now')])

if __name__=='__main__':unittest.main()
