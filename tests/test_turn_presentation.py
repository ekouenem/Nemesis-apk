"""No network or credential. Real DB plus synthetic provider replies at the HTTP boundary."""
import json
import tempfile
import unittest
from unittest.mock import Mock,patch
import mobile_agent as m
from turn_outcome import Outcome
import tokenharbor_turn as turn
from providers import tokenharbor as th
from test_agent_tools import batch,chunk,final,evt
from test_tokenharbor import Reply,Transport,OPTIONS,DUMMY

class TurnContract(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup);m.configure(tmp.name);self.sid=json.loads(m.create_session('work'))['id']
        for obj,attr in [(m.proot_runtime,'installed'),(m,'_public_demo')]:p=patch.object(obj,attr,return_value=True);p.start();self.addCleanup(p.stop)
    def send(self,prompt,*replies):
        tr=[Transport(r) for r in replies]
        with patch.object(th,'_http_session',side_effect=tr):res=json.loads(turn.send(self.sid,prompt,'[]',json.dumps(OPTIONS),DUMMY))
        return res,[t.calls[0][2]['json'] for t in tr if t.calls]
    def rows(self):return json.loads(m.get_session(self.sid))['messages']
    def test_confirmation_after_a_clean_ack_in_one_native_turn(self):
        prompt='Crer moi un pdf pour la réunion.';ack='Je vais créer le document de synthèse.'
        # The renderer itself is exercised on Android. This fixture represents its confirmed return.
        obs={'success':True,'verified':True,'path':'note.pdf','bytes':2100,'pages':1}
        with patch.object(m,'_dispatch_agent_tool',return_value=obs) as action:
            res,wire=self.send(prompt,final(ack),batch(chunk(name='create_pdf',args=json.dumps({'filename':'note.pdf','title':'Note','paragraphs':['Texte']}))),final('Voici note.pdf.'))
        self.assertTrue(res['ok'],res);self.assertEqual(action.call_count,1);self.assertEqual(len(wire),3);self.assertEqual([r['role'] for r in self.rows()],['user','assistant','tool','assistant']);self.assertEqual([r['phase'] for r in self.rows() if r['role']=='assistant'],['progress','final']);self.assertEqual(wire[1]['messages'][-2]['content'],ack);self.assertIn('create_pdf',wire[1]['messages'][-1]['content']);self.assertEqual(sum(r['content']==prompt for r in wire[1]['messages']),1)
    def test_two_acknowledgements_not_a_success_and_no_third_post(self):
        res,wire=self.send('Fais un PDF sur la pluie.',final('Je vais générer le document.'),final('Bien sûr.'));self.assertFalse(res['ok']);self.assertEqual(len(wire),2);self.assertEqual(self.rows()[-1]['role'],'error');self.assertNotIn('final',[r['phase'] for r in self.rows()]);self.assertEqual(sum(r['role']=='user' for r in self.rows()),1)
    def test_uncertain_and_truncated_responses_are_never_continued(self):
        for finish,done in ((None,True),('length',True),('stop',False)):
            with self.subTest(finish=finish,done=done):
                self.sid=json.loads(m.create_session('work'))['id'];r=Reply(lines=[evt({'content':'Je vais créer le PDF.'},finish)]+(['data: [DONE]'] if done else []));res,wire=self.send('Crée un PDF nommé a.pdf.',r);self.assertFalse(res['ok']);self.assertEqual(len(wire),1);self.assertFalse(any(i['role']=='tool' for i in self.rows()))
    def test_clarification_and_legitimate_no_tool_response(self):
        for prompt,ans in [('Crée un PDF pour mon client.','Quel contenu dois-je inclure ?'),('Crée un PDF.','Je ne peux pas accéder au document source.'),('Comment créer un PDF ?','Voici les étapes.'),('Présente-toi.','Je suis NEMESIS Agent.')]:
            self.sid=json.loads(m.create_session('work'))['id'];res,wire=self.send(prompt,final(ans));self.assertTrue(res['ok']);self.assertEqual(len(wire),1);self.assertEqual(self.rows()[-1]['text'],ans)
    def test_only_output_format_not_input_or_tutorial(self):
        offered={'create_pdf','create_document','create_spreadsheet'}
        for inp,goal in [('Crée un PDF expliquant comment classer mes notes.','create_pdf'),('Convertis ce PDF en document Word.','create_document'),('Lis mon PDF et fais un résumé.',None),('Ne crée pas de PDF.',None),('How to create a PDF?',None),('Peux-tu créer un petit PDF ?', 'create_pdf')]:self.assertEqual(Outcome('work',inp,offered).goal,goal,inp)
        g=Outcome('code','Vérifie le projet.',offered);self.assertEqual(g.decide('Je vais inspecter le projet.')[0],'continue');self.assertEqual(g.decide('Je vais inspecter le projet.')[0],'blocked')
        g=Outcome('work','Crée un PDF.',offered);self.assertEqual(g.decide('Voici votre fichier test.pdf. Autre chose ?')[0],'continue')
    def test_resumed_textual_turn_corrects_promise_without_resubmitting_history(self):
        provider=Mock();provider.url='fixture://existing';provider.send_message.side_effect=[{'success':True,'response':'Je vais créer le document.'},{'success':True,'response':'```json\n{"tool":"create_document","parameters":{"filename":"a.docx","title":"A","paragraphs":["B"]}}\n```'},{'success':True,'response':'Le fichier a.docx est prêt.'}]
        with m._db() as db:db.execute('UPDATE sessions SET conversation_url=? WHERE id=?',('https://chat.deepseek.com/a/chat/s/synthetic',self.sid))
        with patch.object(m,'SessionProvider',return_value=provider):r=json.loads(m.send(self.sid,'Crée un document Word court.'))
        self.assertTrue(r['ok'],r);calls=provider.send_message.call_args_list;self.assertEqual(len(calls),3);self.assertTrue(all(not c.kwargs['system_prefix'] for c in calls));self.assertTrue(calls[1].args[0].startswith('FEEDBACK:'));self.assertNotIn('Crée un document Word court.',calls[1].args[0]);self.assertEqual(sum(row['role']=='user' for row in self.rows()),1);self.assertEqual(self.rows()[-1]['phase'],'final')
    def test_history_is_one_group_per_user_turn_not_per_page_or_tool_batch(self):
        s=self.sid;m._message(s,'user','Question 1');m._message(s,'assistant','Plan',phase='progress');first=m._tool_start(s,'bash',{'command':'pwd'});m._tool_finish(first,'bash',{'command':'pwd'},{'success':True,'output':'/workspace','reasoning_content':'INTERNAL_TEST'});m._message(s,'assistant','Note visible',phase='progress')
        for i in range(27):m._tool_finish(m._tool_start(s,'bash',{'command':str(i)}),'bash',{'command':str(i)},{'success':i!=11,'output':'OK'})
        m._message(s,'assistant','Résultat',phase='final');window=json.loads(m.get_session(s,6,True));items=window['messages'];self.assertEqual(items[0]['role'],'user');self.assertEqual(items[1]['display'],'intro');self.assertFalse(window['has_older']);self.assertTrue(all(not r['text'] for r in items if r['role']=='tool'));turn_id=items[0]['id'];g=window['groups'][str(turn_id)];self.assertEqual((g['count'],g['failed'],g['items']),(28,1,29))
        a=json.loads(m.activity_page(s,turn_id,0));self.assertEqual(a['events'][0]['target'],'pwd');self.assertEqual(a['events'][1]['note'],'Note visible');self.assertEqual(a['events'][0]['preview'],'/workspace');self.assertEqual(json.loads(m.activity_page(s,turn_id,2))['events'][-1]['target'],'26');self.assertNotIn('INTERNAL_TEST',m.activity_detail(s,turn_id,first))
        other=json.loads(m.create_session('code'))['id'];m._message(other,'user','Autre fil');
        with self.assertRaises(ValueError):m.activity_detail(other,turn_id,first)
        m._message(s,'user','Tour 2');second=m._tool_start(s,'bash',{'command':'pwd'});delta=json.loads(m.timeline_delta(s,items[-1]['id']));self.assertEqual(len(delta['groups']),1);self.assertNotIn(str(turn_id),delta['groups']);
        with self.assertRaises(ValueError):m.activity_detail(s,turn_id,second)
    def test_old_rows_derive_intro_and_notes_without_rewriting_them(self):
        s=self.sid;m._message(s,'user','Bonjour');m._message(s,'assistant','Introduction');t=json.dumps({'name':'bash','parameters':{'command':'pwd'},'result':{'success':True,'output':'/workspace'}})
        m._message(s,'tool',t);m._message(s,'assistant','Étape intermédiaire');m._message(s,'tool',t);m._message(s,'assistant','Réponse finale',2450);raw=self.rows();v=json.loads(m.get_session(s,20,True));self.assertEqual([r['display'] for r in v['messages']],['user','intro','tool','note','tool','answer']);self.assertEqual(raw,self.rows())
    def test_unfulfilled_legacy_promise_is_not_displayed_as_a_final_but_no_row_changes(self):
        m._message(self.sid,'user','Crer moi un pdf pour le club');m._message(self.sid,'assistant','Je vais créer le document de synthèse.')
        before=self.rows();ui=json.loads(m.get_session(self.sid,20,True));self.assertEqual(ui['messages'][-1]['display'],'unconfirmed');self.assertEqual(before,self.rows());g=next(iter(ui['groups'].values()));self.assertEqual((g['last_answer'],g['count'],g['lead_tool']),(0,0,''))
    def test_cue_depends_on_actual_first_action_not_on_invented_model_text(self):
        s=self.sid;m._message(s,'user','La date ?');m._tool_finish(m._tool_start(s,'automation_now',{}),'automation_now',{},dict(success=True,local_time='2026-11-28'));note='Observation. '*300;m._message(s,'assistant',note,phase='progress');m._message(s,'assistant','Réponse.',phase='final');w=json.loads(m.get_session(s,20,True));t=w['messages'][0]['id'];self.assertEqual(w['groups'][str(t)]['lead_tool'],'automation_now');steps=json.loads(m.activity_page(s,t))['events'];self.assertEqual(steps[0]['preview'],'2026-11-28');self.assertTrue(steps[1]['has_more']);self.assertLess(len(steps[1]['note']),len(note));self.assertEqual(json.loads(m.activity_detail(s,t,steps[1]['id']))['note'],note);self.assertIn('date',json.loads(m.activity_detail(s,t,steps[0]['id']))['description']);self.assertEqual(len(self.rows()),4)
        with self.assertRaises(ValueError):m.activity_detail(s,t,t)
        proof=Outcome('work','Lis mon PDF et fais un résumé.',{'create_pdf'});status,text=proof.decide('Je vais créer une synthèse.');self.assertIsNone(proof.goal);self.assertNotIn('create_pdf',text)
    def test_private_alternate_writer_can_deliver_without_duplicate_creation(self):
        m._public_demo.return_value=False;path=m._ensure_workspace(self.sid)/'fiche.docx';goal=Outcome('work','Crée un document Word.',{'create_document'})
        data=m.work.office_bytes('create_document',{'title':'A','paragraphs':['Vérifié']});path.write_bytes(data)
        m._before_alternate_writer(goal,self.sid,'bash',{'command':'générateur du projet'});goal.observe('bash',{'success':True});m._verify_alternate_output(goal,self.sid,'Voici fiche.docx.');self.assertNotIn('create_document',goal.proven);self.assertEqual(goal.decide('Voici fiche.docx.')[0],'blocked')
        path.write_bytes(m.work.office_bytes('create_document',{'title':'Nouvelle version','paragraphs':['Contenu réellement modifié.']}));m._verify_alternate_output(goal,self.sid,'Voici fiche.docx.');self.assertEqual(goal.decide('Voici fiche.docx.')[0],'final');self.assertIn('create_document',goal.proven)

    def test_pdf_guard_refuses_invalid_text_write_and_unscoped_names(self):
        spec=m._agent_inventory('work',self.sid);self.assertIn('create_pdf',spec)
        for name,args in [('write_file',{'path':'a.pdf','content':'texte'}),('create_pdf',{'filename':'../a.pdf','title':'x','paragraphs':['texte']}),('create_pdf',{'filename':'f.pdf','title':'x','paragraphs':['']})]:self.assertFalse(m._dispatch_agent_tool('work',self.sid,name,args,spec)['success'])
