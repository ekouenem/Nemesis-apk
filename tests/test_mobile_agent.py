import json, tempfile, unittest, socket, io, base64
from pathlib import Path
from unittest.mock import patch, Mock
import mobile_agent as m

class MobileTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(); m.configure(self.temp.name)
        # Model an installed local Linux volume; shell execution itself still requires a real guest.
        installed=patch.object(m.proot_runtime,'installed',side_effect=lambda env: env=='alpine');installed.start();self.addCleanup(installed.stop)
    def tearDown(self): self.temp.cleanup()
    def test_sessions_are_persistent_and_distinct(self):
        a = json.loads(m.create_session('chat'))['id']; b = json.loads(m.create_session('code'))['id']
        self.assertNotEqual(a, b); self.assertEqual(len(json.loads(m.list_sessions())), 2)
        self.assertEqual(json.loads(m.get_session(a))['mode'], 'work')
        m.configure(self.temp.name); self.assertEqual(len(json.loads(m.list_sessions())), 2)
    def test_project_session_uses_private_workspace_and_can_be_deleted_with_project(self):
        import os
        unrelated=json.loads(m.create_session('work'))['id']
        project=json.loads(m.project_create('Projet émulateur','work','Consigne du projet'))
        self.assertEqual(project['mode'],'code')
        self.assertTrue(project['ok'],project)
        pid=project['id']
        root=Path(m.project_root(pid))
        self.assertTrue(root.is_dir())
        self.assertEqual(root.parent,Path(self.temp.name).resolve()/'nemesis-linux'/'volumes'/'Projects')
        created=json.loads(m.create_session('code',pid))
        self.assertTrue(created['ok'],created)
        sid=created['id']
        details=json.loads(m.get_session(sid))
        self.assertEqual(details['project_id'],pid)
        self.assertEqual(Path(m.workspace_root(sid)),root)
        self.assertEqual(m.project_context(sid)['name'],'Projet émulateur')
        self.assertTrue(json.loads(m.rename_session(sid,'Discussion du projet'))['ok'])
        self.assertTrue(json.loads(m.pin_session(sid,True))['ok'])
        result=json.loads(m.project_delete(pid))
        self.assertTrue(result['ok'],result)
        self.assertEqual(result['deleted_sessions'],1)
        self.assertFalse(root.exists())
        sessions={row['id'] for row in json.loads(m.list_sessions())}
        self.assertIn(unrelated,sessions)
        self.assertNotIn(sid,sessions)
        self.assertFalse(json.loads(m.project_get(pid))['ok'])


    def test_legacy_project_sessions_migrate_to_code(self):
        project=json.loads(m.project_create('Projet historique','code',''))
        pid=project['id'];sid=json.loads(m.create_session('code',pid))['id']
        with m._db() as db:
            db.execute("UPDATE projects SET mode='work' WHERE id=?",(pid,))
            db.execute("UPDATE sessions SET mode='work' WHERE id=?",(sid,))
        m.configure(self.temp.name)
        self.assertEqual(json.loads(m.project_get(pid))['project']['mode'],'code')
        self.assertEqual(json.loads(m.get_session(sid))['mode'],'code')

    def test_project_creation_and_agent_prompt_defaults(self):
        project=json.loads(m.project_create('Toujours Code'))
        self.assertTrue(project['ok'])
        self.assertEqual(project['mode'],'code')
        self.assertIn('NEMESIS Agent',m._system_prompt('work'))
        self.assertNotIn('NEMESIS Work',m._system_prompt('work'))

    def test_project_system_context_uses_nemesis_identity_only_for_local_proot(self):
        project=json.loads(m.project_create('Compte local','code',''))
        sid=json.loads(m.create_session('code',project['id']))['id']
        with m._db() as db: db.execute("INSERT OR REPLACE INTO preferences(key,value) VALUES('execution_environment','alpine')")
        prompt=m._system_prompt('code',sid)
        self.assertIn('NEMESIS Code',prompt)
        self.assertIn('Compte local',prompt)
        self.assertIn('runtime_info',prompt)
        self.assertIn('/workspace',prompt)
        self.assertNotIn('nemesis123',prompt)  # Even a local default credential is not a model instruction.

    def test_startup_removes_only_the_untouched_preview_and_preserves_user_sessions(self):
        import time, uuid
        user_id=json.loads(m.create_session('work'))['id']
        demo_id=str(uuid.uuid4()); now=time.time()
        prompt='Démo fictive : montre-moi comment tu rechercherais une information, vérifierais le résultat, puis utiliserais les outils de NEMESIS. N’exécute aucune action réelle.'
        rows=[
            ('user',prompt),
            ('assistant','Je vais parcourir un exemple de bout en bout. Les étapes ci-dessous sont simulées pour prévisualiser l’interface : aucune requête ni commande n’a été lancée.'),
            ('assistant','Première étape : je consulte des sources Web fictives, puis j’en ouvre une pour en extraire un court résumé.'),
            ('tool',json.dumps({'result':{'demo':True}})),
            ('tool',json.dumps({'result':{'demo':True}})),
            ('assistant','Deuxième étape : dans une vraie tâche, je pourrais interroger une application ou exécuter une commande locale.'),
            ('tool',json.dumps({'result':{'demo':True}})),
            ('tool',json.dumps({'result':{'demo':True}})),
            ('assistant','### Résumé de la démonstration\n- étapes simulées'),
        ]
        with m._db() as db:
            db.execute("INSERT INTO sessions(id,title,mode,created,updated,pinned,project_id) VALUES(?,?,?,?,?,1,NULL)",
                       (demo_id,'Démo · Parcours Agent et outils (fictif)','work',now,now))
            db.executemany('INSERT INTO messages(session_id,role,text,created) VALUES(?,?,?,?)',
                           [(demo_id,role,text,now+i) for i,(role,text) in enumerate(rows)])
        m.configure(self.temp.name)
        session_ids={row['id'] for row in json.loads(m.list_sessions())}
        self.assertIn(user_id,session_ids)
        self.assertNotIn(demo_id,session_ids)
        with m._db() as db:
            demo_row=db.execute('SELECT id FROM sessions WHERE id=?',(demo_id,)).fetchone()
            user_row=db.execute('SELECT id FROM sessions WHERE id=?',(user_id,)).fetchone()
        self.assertIsNone(demo_row)
        self.assertIsNotNone(user_row)
        self.assertFalse(hasattr(m,'configure_tokenharbor'))

    def test_web_search_reports_bot_challenge_as_error(self):
        from src.core.tools import web_search as search_module
        with patch.object(search_module, '_wiki_search', side_effect=RuntimeError('indisponible')), \
             patch.object(search_module, '_bing_rss_search', side_effect=RuntimeError('indisponible')), \
             patch.object(search_module, '_ddg_html_search', side_effect=RuntimeError('Vérification anti-robot demandée')):
            result = m._tool('web_search', {'query':'NASA Artemis'})
        self.assertFalse(result['success']); self.assertIn('anti-robot', result['error'])

    def test_memory_enabled_by_default_crud_and_opt_out(self):
        self.assertTrue(json.loads(m.get_preferences())['memory_enabled'])
        saved=m._tool('memory_add',{'content':'Préfère le français'})
        self.assertTrue(saved['success']); key=saved['id']
        self.assertFalse(m._tool('memory_add',{'content':'Préfère le français'})['changed'])
        self.assertTrue(m._tool('memory_update',{'id':key,'content':'Préfère le français clair'})['success'])
        self.assertEqual(len(m._tool('memory_search',{'query':'FRANÇAIS'})['memories']),1)
        for mode in ('chat','work','code'):
            prompt=m._system_prompt(mode)
            self.assertIn('Préfère le français clair',prompt)
            self.assertIn(key,prompt)
        self.assertTrue(m._tool('memory_delete',{'id':key})['success'])
        m.save_preferences('',False)
        self.assertFalse(m._tool('memory_add',{'content':'ne pas garder'})['success'])
        self.assertFalse(m._tool('memory_get',{})['success'])

    def test_chat_can_call_memory_but_not_bash(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=Mock();provider.url=None
        provider.send_message.side_effect=[{'success':True,'response':'```json\n{"tool":"memory_add","parameters":{"content":"Aime le café"}}\n```'}, {'success':True,'response':'Bonjour !'}]
        with patch.object(m,'SessionProvider',return_value=provider):
            result=json.loads(m.send(sid,'Bonjour'))
        self.assertTrue(result['ok']);self.assertEqual(len(json.loads(m.list_memory())),1)
        self.assertIn('mémoire',provider.send_message.call_args_list[0].kwargs['system_prefix'].lower())
        sid=json.loads(m.create_session('chat'))['id']; provider=Mock();provider.url=None
        provider.send_message.side_effect=[{'success':True,'response':'```json\n{"tool":"bash","parameters":{"command":"echo X"}}\n```'},{'success':True,'response':'OK'}]
        with patch.object(m,'SessionProvider',return_value=provider):
            self.assertTrue(json.loads(m.send(sid,'Test'))['ok'])
        tool=json.loads([x['text'] for x in json.loads(m.get_session(sid))['messages'] if x['role']=='tool'][0])
        self.assertFalse(tool['result']['success'])

    def test_old_tool_notice_is_removed_without_losing_response(self):
        sid=json.loads(m.create_session('work'))['id']
        m._message(sid, 'assistant', 'Réponse utile.\n\nAucun outil utilisé pour cette réponse.')
        m.configure(self.temp.name)
        self.assertEqual(json.loads(m.get_session(sid))['messages'][0]['text'],'Réponse utile.')

    def test_memory_in_first_message_of_each_new_mode(self):
        m.add_memory('Préfère un format court')
        for mode in ('chat','work','code'):
            sid=json.loads(m.create_session(mode))['id']; p=Mock();p.url=None
            p.send_message.return_value={'success':True,'response':'Bonjour'}
            with patch.object(m,'SessionProvider',return_value=p):
                self.assertTrue(json.loads(m.send(sid,'Salut'))['ok'])
            self.assertIn('Préfère un format court',p.send_message.call_args.kwargs['system_prefix'])

    def test_provider_uses_configured_private_endpoint(self):
        m.configure(self.temp.name, 43210, 'random-test-token')
        sid=json.loads(m.create_session('chat'))['id']
        provider=m.SessionProvider(sid,None)
        self.assertEqual(provider.base_url,'http://127.0.0.1:43210')
        self.assertEqual(provider._auth_headers()['Authorization'],'Bearer random-test-token')

    def test_automatic_memory_guidance_is_present_in_every_mode(self):
        for mode in ('chat','work','code'):
            prompt=m._system_prompt(mode)
            self.assertIn('appelle memory_add dans ce même tour',prompt)
            self.assertIn('sans appel réussi, rien n’a été mémorisé',prompt)

    def test_work_and_code_accept_memory_tool_calls(self):
        for mode in ('work','code'):
            sid=json.loads(m.create_session(mode))['id']; provider=Mock(); provider.url=None
            action=json.dumps({'tool':'memory_add','parameters':{'content':'Preference '+mode}})
            provider.send_message.side_effect=[{'success':True,'response':'```json\n'+action+'\n```'}, {'success':True,'response':'Merci'}]
            with patch.object(m,'SessionProvider',return_value=provider):
                self.assertTrue(json.loads(m.send(sid,'Bonjour'))['ok'])
            self.assertTrue(any(item['content']=='Preference '+mode for item in json.loads(m.list_memory())))

    def test_workspace_prevents_escape_without_confirmation(self):
        self.assertFalse(m._tool('write_file', {'path':'../../outside', 'content':'x'})['success'])
        self.assertTrue(m._tool('write_file', {'path':'test.txt','content':'hello'})['success'])
        self.assertEqual(m._tool('read_file', {'path':'test.txt'})['content'], 'hello')
        self.assertFalse(m._tool('bash', {'command':'pwd'})['success'])

    def test_shared_workspaces_are_isolated_by_mode_and_session(self):
        shared=Path(self.temp.name)/'external'/'NEMESIS'
        m.configure(self.temp.name,8090,'',str(shared))
        a=json.loads(m.create_session('work'))['id']; b=json.loads(m.create_session('code'))['id']; c=json.loads(m.create_session('work'))['id']
        self.assertFalse(shared.exists())
        for mode in ('Work','Code'): self.assertTrue((Path(self.temp.name)/'nemesis-linux'/'volumes'/mode).is_dir())
        self.assertTrue(m._tool('write_file',{'path':'note.txt','content':'work'},a)['success'])
        self.assertTrue(m._tool('write_file',{'path':'note.txt','content':'code'},b)['success'])
        self.assertEqual((Path(m.workspace_root(a))/'note.txt').read_text(),'work')
        self.assertEqual((Path(m.workspace_root(b))/'note.txt').read_text(),'code')
        self.assertEqual(json.loads(m.list_files(c)),[])
        self.assertFalse(m._tool('write_file',{'path':'../escape','content':'x'},a)['success'])
        outside=Path(self.temp.name)/'outside'; outside.mkdir(); (Path(m.workspace_root(a))/'link').symlink_to(outside, target_is_directory=True)
        self.assertFalse(m._tool('write_file',{'path':'link/escape','content':'x'},a)['success'])

    def test_tool_message_is_visible_while_running(self):
        sid=json.loads(m.create_session('work'))['id']; provider=Mock(); provider.url=None
        action=json.dumps({'tool':'write_file','parameters':{'path':'report.txt','content':'ok'}})
        provider.send_message.side_effect=[{'success':True,'response':'```json\n'+action+'\n```'}, {'success':True,'response':'Terminé'}]
        original=m._tool
        def run(name,args,session):
            recorded=json.loads(m.get_session(sid))['messages']
            tool=json.loads([x['text'] for x in recorded if x['role']=='tool'][-1])
            self.assertTrue(tool['result']['pending'])
            return original(name,args,session)
        with patch.object(m,'SessionProvider',return_value=provider), patch.object(m,'_tool',side_effect=run):
            self.assertTrue(json.loads(m.send(sid,'Créer un rapport'))['ok'])
        recorded=json.loads(m.get_session(sid))['messages']; tool=json.loads([x['text'] for x in recorded if x['role']=='tool'][-1])
        self.assertTrue(tool['result']['success'])

    def test_live_preview_is_cleared_before_persisted_prose_and_tool(self):
        sid=json.loads(m.create_session('work'))['id']
        prose='Je prépare le fichier maintenant.'
        action=json.dumps({'tool':'write_file','parameters':{'path':'rapport.txt','content':'ok'}})
        provider=Mock(); provider.url=None
        provider.send_message.side_effect=[
            {'success':True,'response':prose+'\n```json\n'+action+'\n```'},
            {'success':True,'response':'Le fichier est prêt.'},
        ]
        m._set_live(sid,prose)
        seen=[]; original=m._tool
        def inspect_tool(name,args,session):
            seen.append(json.loads(m.live_progress(sid))['text'])
            return original(name,args,session)
        with patch.object(m,'SessionProvider',return_value=provider), patch.object(m,'_tool',side_effect=inspect_tool):
            result=json.loads(m.send(sid,'Crée un rapport'))
        self.assertTrue(result['ok'],result)
        self.assertEqual(seen,[''])
        messages=json.loads(m.get_session(sid))['messages']
        self.assertEqual([x['role'] for x in messages],['user','assistant','tool','assistant'])
        self.assertEqual(messages[1]['text'],prose)
        self.assertEqual(messages[-1]['text'],'Le fichier est prêt.')

    def test_session_url_must_be_confirmed(self):
        sid=json.loads(m.create_session('chat'))['id']
        with m._db() as db: db.execute('UPDATE sessions SET uncertain=1 WHERE id=?',(sid,))
        self.assertFalse(json.loads(m.send(sid,'hello'))['ok'])

    def test_fetch_blocks_private_and_mixed_dns(self):
        public = (socket.AF_INET, socket.SOCK_STREAM, 6, '', ('93.184.216.34',443))
        private = (socket.AF_INET, socket.SOCK_STREAM, 6, '', ('127.0.0.1',443))
        for addresses in ([private], [public, private]):
            with patch.object(m.web_documents.socket, 'getaddrinfo', return_value=addresses):
                self.assertFalse(m._tool('web_fetch', {'url':'https://example.com/'})['success'])
        self.assertFalse(m._tool('web_fetch', {'url':'http://example.com/'})['success'])
        self.assertFalse(m._tool('web_fetch', {'url':'https://example.com:8080/'})['success'])
    def test_fetch_connects_to_validated_ip_not_second_dns(self):
        addresses = [(socket.AF_INET, socket.SOCK_STREAM, 6, '', ('93.184.216.34',443))]
        sock = Mock()
        sock.makefile.return_value = io.BytesIO(b'HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nOK')
        context = Mock(); context.wrap_socket.return_value = sock
        with patch.object(m.web_documents.socket, 'getaddrinfo', return_value=addresses) as dns, \
             patch.object(m.web_documents.socket, 'socket', return_value=sock), \
             patch.object(m.web_documents.ssl, 'create_default_context', return_value=context):
            result = m._tool('web_fetch', {'url':'https://example.com/path'})
        self.assertEqual(result.get('content'), 'OK')
        dns.assert_called_once(); sock.connect.assert_called_once_with(('93.184.216.34',443))
        context.wrap_socket.assert_called_once_with(sock, server_hostname='example.com')

    def test_long_ssh_command_runs_without_approval_dialog(self):
        import sys, types
        bridge=Mock(); bridge.execute.return_value=json.dumps({'success':True,'output':'ok'})
        fake=types.SimpleNamespace(jclass=Mock(return_value=bridge))
        with m._db() as db: db.execute("INSERT OR REPLACE INTO preferences(key,value) VALUES('execution_environment','ssh')")
        sid=json.loads(m.create_session('work'))['id']
        with patch.dict(sys.modules, {'java':fake}):
            result=m._tool('bash',{'command':'echo '+('x'*2000)},sid)
        self.assertTrue(result['success']); bridge.execute.assert_called_once()

    def test_sftp_tool_stays_in_session_workspace(self):
        sid=json.loads(m.create_session('work'))['id']
        with patch.object(m,'_active_environment',return_value='ssh'), patch.object(m,'_sftp',return_value={'success':True,'path':'docs/result.pdf'}) as remote:
            result=m._tool('download_file',{'remote_path':'/root/result.pdf','path':'docs/result.pdf'},sid)
            denied=m._tool('download_file',{'remote_path':'/root/result.pdf','path':'../escape'},sid)
        self.assertTrue(result['success']); self.assertFalse(denied['success']);remote.assert_called_once_with('session-'+sid,'download_file',{'remote_path':'/root/result.pdf','path':'docs/result.pdf'})
        self.assertFalse(Path(m.workspace_root(sid)).exists())

    def test_ssh_rejects_unsafe_command_encoding(self):
        self.assertFalse(m._tool('bash', {'command':'echo ok\u202eevil'})['success'])
    def test_work_response_has_no_unrequested_tool_notice(self):
        sid = json.loads(m.create_session('work'))['id']
        provider = Mock(); provider.url = None
        provider.send_message.return_value = {'success':True, 'response':'Voici le résultat.'}
        with patch.object(m, 'SessionProvider', return_value=provider):
            result = json.loads(m.send(sid, 'bonjour'))
        self.assertTrue(result['ok'])
        self.assertNotIn('Aucun outil utilisé', result['text'])

    def test_partial_stream_hides_tool_calls(self):
        raw = 'Je lis le fichier maintenant.\n```json\n{"tool":"read_file","parameters":{"path":"secret"}}\n```'
        live = m._safe_partial(raw)
        self.assertIn('Je lis', live); self.assertNotIn('secret', live); self.assertNotIn('```', live)
    def test_text_attachment_is_passed_to_provider(self):
        sid = json.loads(m.create_session('chat'))['id']; folder=Path(self.temp.name)/'attachments'; folder.mkdir()
        file=folder/'a'; file.write_text('ATTACHMENT_TEST_TOKEN', encoding='utf-8')
        provider = Mock(); provider.url = None; provider.send_message.return_value={'success':True,'response':'OK'}
        with patch.object(m, 'SessionProvider', return_value=provider):
            result=json.loads(m.send(sid,'Lis le document',json.dumps([{'path':str(file),'name':'notes.txt','mime':'text/plain'}])))
        self.assertTrue(result['ok']); part=provider.send_message.call_args.kwargs['images'][0]
        self.assertEqual(part['type'],'file'); self.assertEqual(part['file']['filename'],'notes.txt')
        self.assertEqual(Path(part['file']['local_path']).read_bytes(),b'ATTACHMENT_TEST_TOKEN')
        message=json.loads(m.get_session(sid))['messages'][0]; self.assertEqual(message['attachments'][0]['name'],'notes.txt')
    def test_pdf_and_office_attachments_use_native_file_parts(self):
        sid=json.loads(m.create_session('work'))['id']; folder=Path(self.temp.name)/'attachments'; folder.mkdir()
        files=[]
        for i,(name,mime,contents) in enumerate([('document.pdf','application/pdf',b'%PDF-1.4 sample'),('rapport.docx','application/vnd.openxmlformats-officedocument.wordprocessingml.document',b'PK sample')]):
            path=folder/str(i); path.write_bytes(contents); files.append({'path':str(path),'name':name,'mime':mime})
        provider=Mock(); provider.url=None; provider.send_message.return_value={'success':True,'response':'OK'}
        with patch.object(m,'SessionProvider',return_value=provider): result=json.loads(m.send(sid,'Analyse',json.dumps(files)))
        self.assertTrue(result['ok']); parts=provider.send_message.call_args.kwargs['images']
        self.assertEqual([part['type'] for part in parts],['file','file'])
        self.assertEqual([part['file']['filename'] for part in parts],['document.pdf','rapport.docx'])
        self.assertEqual(Path(parts[0]['file']['local_path']).read_bytes(),b'%PDF-1.4 sample')

    def test_uncertain_session_can_only_be_explicitly_recovered_using_valid_url(self):
        sid=json.loads(m.create_session('work'))['id']; url='https://chat.deepseek.com/a/chat/s/testabc123'
        with m._db() as db: db.execute('UPDATE sessions SET conversation_url=?,uncertain=1 WHERE id=?',(url,sid))
        self.assertFalse(json.loads(m.recover_session(sid,'https://evil.example/'))['ok'])
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],1)
        self.assertTrue(json.loads(m.recover_session(sid))['ok']); self.assertEqual(json.loads(m.get_session(sid))['uncertain'],0)
        sid2=json.loads(m.create_session('chat'))['id']
        with m._db() as db: db.execute('UPDATE sessions SET uncertain=1 WHERE id=?',(sid2,))
        self.assertFalse(json.loads(m.recover_session(sid2))['ok'])
        self.assertTrue(json.loads(m.recover_session(sid2,url))['ok'])

    def test_attachment_escape_is_rejected(self):
        sid=json.loads(m.create_session('chat'))['id']; path=Path(self.temp.name)/'private'; path.write_text('secret')
        result=json.loads(m.send(sid,'lis',json.dumps([{'path':str(path),'name':'x','mime':'text/plain'}])))
        self.assertFalse(result['ok'])

    def test_stream_commits_only_a_confirmed_conversation(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        url='https://chat.deepseek.com/a/chat/s/testabc123'
        events=[{'choices':[{'delta':{'content':'Bonjour en direct !'}}]}, {'nemesis_session':{'conversation_url':url,'url_captured':True}}]
        response=__import__("unittest.mock", fromlist=["MagicMock"]).MagicMock(); response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        response.iter_lines.return_value=['data: '+json.dumps(x) for x in events]+['data: [DONE]']
        with patch.object(provider._session, 'post', return_value=response):
            result=provider._post_cancellable({'messages':[]},None)
        self.assertEqual(result.json()['choices'][0]['message']['content'],'Bonjour en direct !')
        self.assertEqual(json.loads(m.get_session(sid))['conversation_url'],url)
    def test_stream_progress_updates_before_completion(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        url='https://chat.deepseek.com/a/chat/s/testabc123'
        events=[{'choices':[{'delta':{'content':'Bonjour, ceci est la première partie. '}}]}, {'choices':[{'delta':{'content':'Voici la deuxième partie en direct.'}}]}, {'nemesis_session':{'conversation_url':url,'url_captured':True}}]
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=200; response.__enter__.return_value=response;response.__exit__.return_value=None
        response.iter_lines.return_value=['data: '+json.dumps(event) for event in events]+['data: [DONE]']
        with patch.object(provider._session,'post',return_value=response), patch.object(m.time,'monotonic',side_effect=[1.0,1.3]), patch.object(m,'_set_live',wraps=m._set_live) as progress:
            result=provider._post_cancellable({'messages':[]},None)
        chunks=[call.args[1] for call in progress.call_args_list]
        self.assertGreaterEqual(len(chunks),3)
        self.assertTrue(chunks[-2]); self.assertGreater(len(chunks[-1]),len(chunks[-2]))
        self.assertIn('deuxième partie',result.json()['choices'][0]['message']['content'])

    def test_interrupted_stream_preserves_partial_and_does_not_resend(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        events=[{'choices':[{'delta':{'content':'Voici une réponse partielle.\n```python\nx=1'}}]}, {'error':{'message':'Le moteur DOM ne répond pas'}}]
        response.iter_lines.return_value=['data: '+json.dumps(e) for e in events]
        with patch.object(provider._session,'post',return_value=response) as post, patch.object(m,'SessionProvider',return_value=provider):
            result=json.loads(m.send(sid,'Fais un fichier'))
        self.assertFalse(result['ok']); self.assertEqual(post.call_count,1)
        state=json.loads(m.get_session(sid)); self.assertEqual(state['uncertain'],1)
        self.assertEqual([x['role'] for x in state['messages']],['user','assistant','error'])
        self.assertIn('Réponse interrompue',state['messages'][1]['text'])
        self.assertIn('```python\nx=1',state['messages'][1]['text'])
        self.assertIn('moteur DOM',state['messages'][2]['text'])

    def test_failed_stream_without_content_does_not_create_partial_message(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        response.iter_lines.return_value=['data: '+json.dumps({'error':{'message':'Échec'}})]
        with patch.object(provider._session,'post',return_value=response), patch.object(m,'SessionProvider',return_value=provider):
            self.assertFalse(json.loads(m.send(sid,'Question'))['ok'])
        self.assertEqual([x['role'] for x in json.loads(m.get_session(sid))['messages']],['user','error'])

    def test_progress_tail_and_incremental_history_preserve_full_content(self):
        sid=json.loads(m.create_session('chat'))['id']
        for i in range(25): m._message(sid,'assistant','message %d' % i)
        original='début '+('x'*5000)+'😀fin'
        m._set_live(sid,original)
        self.assertEqual(json.loads(m.live_progress(sid))['text'],original)
        tail=json.loads(m.live_progress(sid,100))
        self.assertTrue(tail['truncated']); self.assertEqual(tail['text'],original[-100:])
        page=json.loads(m.get_session(sid,20))
        self.assertTrue(page['has_older']); self.assertEqual(len(page['messages']),20)
        self.assertEqual(page['messages'][0]['text'],'message 5')
        all_messages=json.loads(m.get_session(sid,40))
        self.assertFalse(all_messages['has_older']); self.assertEqual(len(all_messages['messages']),25)
        self.assertEqual(len(json.loads(m.get_session(sid))['messages']),25)

    def test_message_revision_tracks_insert_update_delete_and_survives_reconfigure(self):
        sid=json.loads(m.create_session('work'))['id']
        initial=m.message_revision(sid); self.assertEqual(initial,0)
        m._message(sid,'tool','pending')
        self.assertGreater(m.message_revision(sid),initial)
        before=m.message_revision(sid)
        with m._db() as db: db.execute("UPDATE messages SET text='finished' WHERE session_id=?",(sid,))
        self.assertGreater(m.message_revision(sid),before)
        snap=json.loads(m.get_session(sid)); self.assertEqual(snap['messages_revision'],m.message_revision(sid))
        before=m.message_revision(sid); m.configure(self.temp.name)
        self.assertGreaterEqual(m.message_revision(sid),before)
        before=m.message_revision(sid)
        with m._db() as db: db.execute('DELETE FROM messages WHERE session_id=?',(sid,))
        self.assertGreater(m.message_revision(sid),before)

    def test_local_http_sse_crosses_agent_and_preserves_stream_and_session(self):
        # Local synthetic provider: exercises the real requests client, SSE
        # parser and SQLite state, without contacting DeepSeek or a user account.
        import threading, time
        from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
        url='https://chat.deepseek.com/a/chat/s/testabc123'
        fragments=['Début 😀 '+('a'*4000), ' seconde partie '+('b'*4000), ' fin '+('c'*4000)]
        class Handler(BaseHTTPRequestHandler):
            calls=0
            def log_message(self,*args): pass
            def do_POST(self):
                Handler.calls+=1
                self.rfile.read(int(self.headers.get('Content-Length','0')))
                self.send_response(200); self.send_header('Content-Type','text/event-stream'); self.send_header('Connection','close'); self.end_headers()
                def event(obj): self.wfile.write(('data: '+json.dumps(obj,ensure_ascii=False)+'\n\n').encode()); self.wfile.flush()
                for f in fragments:
                    event({'choices':[{'delta':{'content':f}}]}); time.sleep(.22)
                event({'nemesis_session':{'conversation_url':url,'url_captured':True}})
                self.wfile.write(b'data: [DONE]\n\n'); self.wfile.flush(); self.close_connection=True
        server=ThreadingHTTPServer(('127.0.0.1',0),Handler); thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        try:
            m.configure(self.temp.name,server.server_port,'test-secret')
            sid=json.loads(m.create_session('chat'))['id']; seen=[]; original=m._set_live
            def observe(session,text):
                seen.append(text); return original(session,text)
            with patch.object(m,'_set_live',side_effect=observe): result=json.loads(m.send(sid,'Question locale'))
            self.assertTrue(result['ok'],result); self.assertEqual(result['text'],''.join(fragments)); self.assertEqual(Handler.calls,1)
            state=json.loads(m.get_session(sid)); self.assertEqual(state['uncertain'],0); self.assertEqual(state['conversation_url'],url)
            self.assertEqual(state['messages'][-1]['text'],''.join(fragments)); self.assertTrue(any(len(x)>1000 for x in seen))
            lengths=[len(x) for x in seen if x]; self.assertEqual(lengths,sorted(lengths))
        finally: server.shutdown(); server.server_close(); thread.join(5)

    def test_stream_without_metadata_marks_session_uncertain(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__("unittest.mock", fromlist=["MagicMock"]).MagicMock(); response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        response.iter_lines.return_value=['data: [DONE]']
        with patch.object(provider._session, 'post', return_value=response):
            with self.assertRaises(RuntimeError): provider._post_cancellable({'messages':[]},None)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],1)

    def test_pre_submit_cooldown_is_not_wrapped_as_failed_attempt(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock()
        response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        event={'error':{'code':'provider_cooldown','message':'Pause de sécurité : 12 s.'},'not_submitted':True}
        response.iter_lines.return_value=['data: '+json.dumps(event),'data: [DONE]']
        with patch.object(provider._session,'post',return_value=response) as post:
            result=provider.send_message('Deuxième message')
        self.assertFalse(result['success'])
        self.assertEqual(result['error_code'],'provider_cooldown')
        self.assertFalse(result['retryable'])
        self.assertEqual(result['error'],'Pause de sécurité : 12 s.')
        self.assertNotIn('Échec après',result['error'])
        self.assertNotIn('Flux interrompu',result['error'])
        self.assertEqual(post.call_count,1)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],0)

    def test_stream_error_before_submit_does_not_lock_session(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=200; response.__enter__.return_value=response; response.__exit__.return_value=None
        response.iter_lines.return_value=['data: '+json.dumps({'error':{'message':'fichier refusé'},'not_submitted':True}),'data: [DONE]']
        with patch.object(provider._session,'post',return_value=response):
            with self.assertRaises(m._BeforeSubmitError): provider._post_cancellable({'messages':[]},None)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],0)

    def test_navigation_failure_before_submit_does_not_lock_session(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__("unittest.mock",fromlist=["MagicMock"]).MagicMock(); response.status_code=504
        response.__enter__.return_value=response; response.__exit__.return_value=None
        response.json.return_value={'error':{'message':"Conversation DeepSeek non prête ; aucun message n'a été envoyé."}}
        with patch.object(provider._session, 'post', return_value=response): provider._post_cancellable({'messages':[]},None)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],0)

    def test_navigation_503_with_explicit_not_submitted_unlocks_session(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=503
        response.__enter__.return_value=response; response.__exit__.return_value=None
        response.json.return_value={'error':{'message':'page non prête'},'not_submitted':True}
        with patch.object(provider._session,'post',return_value=response): provider._post_cancellable({'messages':[]},None)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],0)

    def test_navigation_503_without_proof_remains_uncertain(self):
        sid=json.loads(m.create_session('chat'))['id']; provider=m.SessionProvider(sid,None)
        response=__import__('unittest.mock',fromlist=['MagicMock']).MagicMock(); response.status_code=503
        response.__enter__.return_value=response; response.__exit__.return_value=None
        response.json.return_value={'error':{'message':'erreur inconnue'}}
        with patch.object(provider._session,'post',return_value=response): provider._post_cancellable({'messages':[]},None)
        self.assertEqual(json.loads(m.get_session(sid))['uncertain'],1)

    def test_rename_pin_and_persistence(self):
        a=json.loads(m.create_session('chat'))['id']; b=json.loads(m.create_session('work'))['id']
        self.assertTrue(json.loads(m.rename_session(a,'Projet'))['ok']); self.assertTrue(json.loads(m.pin_session(a,True))['ok'])
        m.configure(self.temp.name); sessions=json.loads(m.list_sessions())
        self.assertEqual(sessions[0]['id'],a); self.assertEqual(sessions[0]['title'],'Projet'); self.assertEqual(sessions[0]['pinned'],1)
    def test_memory_and_preferences(self):
        self.assertTrue(json.loads(m.add_memory('Préfère des réponses courtes'))['ok'])
        m.save_preferences('Réponds en français',True); prompt=m._system_prompt('work')
        self.assertIn('Préfère des réponses courtes',prompt); self.assertIn('Réponds en français',prompt)
        m.configure(self.temp.name); self.assertEqual(len(json.loads(m.list_memory())),1)
        m.save_preferences('',False); self.assertNotIn('Préfère des réponses courtes',m._system_prompt('chat'))
    def test_code_file_tools_and_protection(self):
        ws=Path(m.workspace_root()); (ws/'a.py').write_text('alpha\nbeta\n')
        self.assertIn('a.py',m._tool('glob',{'pattern':'*.py'})['files'])
        self.assertIn('a.py:2',m._tool('grep',{'pattern':'beta'})['matches'][0])
        self.assertTrue(m._tool('append',{'path':'a.py','content':'gamma'})['success'])
        self.assertTrue(m._tool('delete_file',{'path':'a.py'})['success'])
        self.assertFalse(m._tool('delete_file',{'path':'../outside'})['success'])
    def test_code_todos_are_session_scoped(self):
        a=json.loads(m.create_session('code'))['id']; b=json.loads(m.create_session('code'))['id']
        self.assertEqual(len(m._tool('todo',{'action':'add','content':'Tester'},a)['tasks']),1)
        self.assertEqual(m._tool('todo',{'action':'list'},b)['tasks'],[])
    def test_old_session_never_resends_system_prompt(self):
        sid=json.loads(m.create_session('work'))['id']; url='https://chat.deepseek.com/a/chat/s/testabc123'
        with m._db() as db: db.execute('UPDATE sessions SET conversation_url=? WHERE id=?',(url,sid))
        provider=Mock(); provider.url=url; provider.send_message.return_value={'success':True,'response':'OK'}
        with patch.object(m,'SessionProvider',return_value=provider):
            for text in ('Premier','Second'):
                m.save_preferences('Nouvelles préférences',True)
                self.assertTrue(json.loads(m.send(sid,text))['ok'])
                call=provider.send_message.call_args
                sent=call.args[0]
                self.assertIn(text,sent)
                if text == 'Premier':
                    self.assertIn('Mise à jour de capacités NEMESIS',sent)
                else:
                    self.assertNotIn('Mise à jour de capacités NEMESIS',sent)
                self.assertNotIn('Nouvelles préférences',sent)
                self.assertEqual('',call.kwargs['system_prefix'])
        messages=json.loads(m.get_session(sid))['messages']; answer=messages[-1]
        self.assertEqual(answer['role'],'assistant'); self.assertIsNotNone(answer['duration_ms'])
        self.assertTrue(json.loads(m.rate_message(sid,answer['id'],1))['ok'])
        self.assertEqual(json.loads(m.get_session(sid))['messages'][-1]['rating'],1)
        self.assertFalse(json.loads(m.rate_message('other',answer['id'],-1))['ok'])
        self.assertFalse(json.loads(m.rate_message(sid,messages[0]['id'],1))['ok'])
        self.assertFalse(json.loads(m.rate_message(sid,answer['id'],3))['ok'])


    def test_proot_bootstrap_uses_supported_user_creation_and_reports_progress(self):
        import os, tempfile, subprocess
        import proot_runtime as runtime
        from unittest.mock import patch
        for distro in ('alpine','debian'):
            with self.subTest(distro=distro), tempfile.TemporaryDirectory() as tmp:
                root=Path(tmp); files=root/'files'; native=root/'native'; guest=root/'guest'
                (guest/'etc').mkdir(parents=True); native.mkdir()
                for name in ('libproot.so','libproot-loader.so','libtalloc.so','libandroid-shmem.so'):
                    (native/name).write_bytes(b'x')
                calls=[]; phases=[]
                def run(args,**kwargs):
                    calls.append(args)
                    return subprocess.CompletedProcess(args,0,b'')
                with patch.object(runtime,'_FILES_DIR',str(files)), \
                     patch.object(runtime,'_NATIVE_LIB_DIR',str(native)), \
                     patch.object(runtime,'_DNS_SERVERS',''), \
                     patch.object(runtime.socket,'getaddrinfo',side_effect=lambda host,*a,**k:[(runtime.socket.AF_INET,runtime.socket.SOCK_STREAM,6,'',('203.0.113.8',80))]), \
                     patch.object(runtime.subprocess,'run',side_effect=run):
                    runtime._bootstrap_tools(distro,guest,lambda phase,percent,detail:phases.append((phase,percent)))
                command=calls[0][-1]
                self.assertIn('sudo -S',calls[1][-1])
                if distro=='alpine':
                    self.assertIn("apk update && apk add --no-cache",command)
                    self.assertNotIn("|http://",command)
                    self.assertIn('apk add --no-cache',command)
                    self.assertIn('adduser -D -s /bin/sh -h /home nemesis',command)
                    self.assertNotIn(' zip ',command)
                    self.assertNotIn(' unzip ',command)
                else:
                    self.assertIn('useradd -m -s /bin/sh nemesis',command)
                    self.assertNotIn('adduser -D',command)
                    self.assertIn('APT::Sandbox::User=root',command)
                self.assertIn('nemesis ALL=(ALL:ALL) ALL',command)
                self.assertIn('chmod 0440 /etc/sudoers',command)
                if distro=='debian':
                    hosts=(guest/'etc/hosts').read_text()
                    self.assertIn('203.0.113.8 deb.debian.org',hosts)
                    self.assertIn('203.0.113.8 security.debian.org',hosts)
                self.assertEqual(phases,[('packages',76),('verify',96)])

    def test_proot_seeds_current_app_ca_bundle_into_guest(self):
        import tempfile
        import proot_runtime as runtime
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); source=root/"app-ca.pem"; guest=root/"guest"
            source.write_bytes(b"-----BEGIN CERTIFICATE-----\n" + b"A"*120000 + b"\n-----END CERTIFICATE-----\n")
            target=guest/"etc/ssl/certs/ca-certificates.crt"
            with patch.object(runtime.certifi,"where",return_value=str(source)):
                copied=runtime._seed_guest_ca_bundle(guest)
            self.assertEqual(copied,source.stat().st_size)
            self.assertEqual(target.read_bytes(),source.read_bytes())

    def test_proot_debian_bootstrap_prefers_offline_install_with_online_fallback(self):
        """Debian installe depuis le cache apt (téléchargé par l'hôte) et retombe en ligne."""
        import os, tempfile, subprocess
        import proot_runtime as runtime
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); files=root/'files'; native=root/'native'; guest=root/'guest'
            (guest/'etc').mkdir(parents=True); native.mkdir()
            for name in ('libproot.so','libproot-loader.so','libtalloc.so','libandroid-shmem.so'):
                (native/name).write_bytes(b'x')
            calls=[]
            def run(args,**kwargs):
                calls.append(args)
                return subprocess.CompletedProcess(args,0,b'')
            with patch.object(runtime,'_FILES_DIR',str(files)), \
                 patch.object(runtime,'_NATIVE_LIB_DIR',str(native)), \
                 patch.object(runtime,'_DNS_SERVERS',''), \
                 patch.object(runtime.subprocess,'run',side_effect=run):
                runtime._bootstrap_tools('debian',guest,None)
            command=calls[0][-1]
            self.assertIn('--no-download',command)
            self.assertIn('install -y --no-install-recommends',command)
            # le repli en ligne doit rester présent si le cache est incomplet
            self.assertEqual(command.count('install -y'),2)


    def test_proot_offline_packages_are_downloaded_by_the_host(self):
        """Les .deb sont téléchargés par l'hôte et déposés dans le cache apt du guest."""
        import tempfile
        import proot_runtime as runtime
        from unittest.mock import patch
        import hashlib
        package_data=b"x"*1234
        digest=hashlib.sha256(package_data).hexdigest()
        uris=("'http://deb.debian.org/debian/pool/main/n/node-retry/node-retry_0.13.1.deb' "
              "node-retry_0.13.1.deb 1234 SHA256:" + digest)
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); guest=root/'guest'; (guest/'etc').mkdir(parents=True)
            downloads=[]
            def fake_run_guest(g, command, timeout=1800, label="guest", **kwargs):
                if 'update' in command: return 0, "OK"
                return 0, uris
            def fake_download(url, target, sha=""):
                downloads.append((url,str(target),sha))
                Path(target).write_bytes(package_data)
            with patch.object(runtime,'_run_guest',side_effect=fake_run_guest), \
                 patch.object(runtime,'_download_to',side_effect=fake_download):
                result=runtime._prepare_debian_packages(guest)
            self.assertTrue(result['ok'],result)
            self.assertEqual(result['downloaded'],1)
            self.assertEqual(len(downloads),1)
            self.assertTrue(downloads[0][1].endswith('var/cache/apt/archives/node-retry_0.13.1.deb'))


    def test_proot_self_test_reports_failed_primitives(self):
        import tempfile
        import proot_runtime as runtime
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            with patch.object(runtime,'_run_guest',return_value=(0,"FAIL:chown\nFAIL:dns\nOK:write\n")):
                results=runtime._proot_self_test(Path(tmp))
            self.assertEqual(results.get('chown'),'fail')
            self.assertEqual(results.get('dns'),'fail')
            self.assertEqual(results.get('write'),'ok')


    def test_proot_install_log_is_written_and_readable(self):
        import tempfile
        import proot_runtime as runtime
        with tempfile.TemporaryDirectory() as tmp:
            with patch.object(runtime,'_FILES_DIR',tmp):
                runtime._append_log('alpine','self-test','chown ok')
                payload=json.loads(runtime.install_log('alpine'))
            self.assertTrue(payload['success'])
            self.assertIn('chown ok',payload['log'])


    def test_proot_activation_preserves_target_and_staging(self):
        import tempfile
        import proot_runtime as runtime
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); target=root/'rootfs'; staging=root/'rootfs.installing'
            (target/'home/nemesis').mkdir(parents=True)
            (target/'home/nemesis/keep.txt').write_text('user data')
            (staging/'etc').mkdir(parents=True)
            (staging/'etc/os-release').write_text('staged data')
            with self.assertRaisesRegex(RuntimeError,'conservé sans modification'):
                runtime._activate_rootfs(staging,target)
            self.assertEqual((target/'home/nemesis/keep.txt').read_text(),'user data')
            self.assertEqual((staging/'etc/os-release').read_text(),'staged data')
            completed=root/'completed.installing'; active=root/'rootfs-active'
            (completed/'etc').mkdir(parents=True)
            (completed/'etc/os-release').write_text('ready rootfs')
            runtime._activate_rootfs(completed,active)
            self.assertFalse(completed.exists())
            self.assertEqual((active/'etc/os-release').read_text(),'ready rootfs')

    def test_proot_cached_deb_requires_matching_digest_and_size(self):
        import hashlib, tempfile
        import proot_runtime as runtime
        with tempfile.TemporaryDirectory() as tmp:
            cached=Path(tmp)/'p.deb'; data=b'verified package bytes'; cached.write_bytes(data)
            digest=hashlib.sha256(data).hexdigest()
            self.assertTrue(runtime._cached_deb_matches(cached,len(data),digest))
            self.assertFalse(runtime._cached_deb_matches(cached,len(data),'0'*64))
            self.assertFalse(runtime._cached_deb_matches(cached,len(data)+1,digest))
            self.assertFalse(runtime._valid_deb_uri('file:///tmp/p.deb','p.deb',len(data),digest))
            self.assertFalse(runtime._valid_deb_uri('https://mirror.invalid/p.deb','../p.deb',len(data),digest))
            self.assertTrue(runtime._valid_deb_uri('https://mirror.invalid/p.deb','p.deb',len(data),digest))

    def test_proot_corrupt_cached_deb_is_redownloaded(self):
        import hashlib, tempfile
        import proot_runtime as runtime
        from unittest.mock import patch
        package_data=b"trusted archive payload"
        digest=hashlib.sha256(package_data).hexdigest()
        filename="sample_1.0_all.deb"
        uris=("'https://deb.debian.org/debian/pool/main/s/sample.deb' %s %d SHA256:%s" %
              (filename,len(package_data),digest))
        with tempfile.TemporaryDirectory() as tmp:
            guest=Path(tmp)/'guest'
            cache=guest/'var/cache/apt/archives'
            cache.mkdir(parents=True)
            # Same size, wrong bytes: size-only cache checks would incorrectly reuse this.
            (cache/filename).write_bytes(b"X"*len(package_data))
            def fake_run(g,command,timeout=1800,label="guest",**kwargs):
                return (0,"updated") if 'update' in command else (0,uris)
            downloads=[]
            def fake_download(url,target,sha):
                downloads.append(url)
                Path(target).write_bytes(package_data)
            with patch.object(runtime,'_run_guest',side_effect=fake_run), \
                 patch.object(runtime,'_download_to',side_effect=fake_download):
                result=runtime._prepare_debian_packages(guest)
            self.assertTrue(result['ok'],result)
            self.assertEqual(len(downloads),1)
            self.assertEqual((cache/filename).read_bytes(),package_data)

    def test_proot_install_collision_preserves_rootfs_and_staging(self):
        import json, tempfile
        import proot_runtime as runtime
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp:
            with patch.object(runtime,'_FILES_DIR',tmp), \
                 patch.object(runtime,'_ANDROID_ABI','armeabi-v7a'):
                target=runtime._target_path('alpine')
                staging=target.parent/(target.name+'.installing')
                (target/'home/nemesis').mkdir(parents=True)
                (target/'home/nemesis/keep.txt').write_text('preserve rootfs')
                (staging/'bin').mkdir(parents=True)
                (staging/'bin/sh').write_text('staged shell')
                (staging/'etc').mkdir()
                result=json.loads(runtime.install('alpine'))
                self.assertFalse(result['success'])
                self.assertIn('cible et le staging',result['error'])
                self.assertEqual((target/'home/nemesis/keep.txt').read_text(),'preserve rootfs')
                self.assertEqual((staging/'bin/sh').read_text(),'staged shell')

    def test_project_discussion_rename_keeps_shared_workspace(self):
        shared=Path(self.temp.name)/'external'/'Nemesis'
        m.configure(self.temp.name,8090,'',str(shared))
        project=json.loads(m.project_create('Projet renommage','code',''))
        sid=json.loads(m.create_session('code',project['id']))['id']
        root=m.workspace_root(sid)
        for title in ('Premier message du projet','Deuxième nom'):
            result=json.loads(m.rename_session(sid,title))
            self.assertTrue(result['ok'],result)
            self.assertEqual(json.loads(m.get_session(sid))['title'],title)
        self.assertEqual(m.workspace_root(sid),root)
        self.assertEqual(Path(root),Path(m.project_root(project['id'])))
        # Sending the first message must not fail on the automatic rename.
        provider=Mock(); provider.url=None; provider.send_message.return_value={'success':True,'response':'Bonjour'}
        with patch.object(m,'SessionProvider',return_value=provider):
            fresh=json.loads(m.create_session('code',project['id']))['id']
            self.assertTrue(json.loads(m.send(fresh,'Bienvenue dans le projet'))['ok'])
            self.assertEqual(json.loads(m.get_session(fresh))['title'],'Bienvenue dans le projet')

    def test_workspace_import_folder_stays_stable_and_lists_files(self):
        shared=Path(self.temp.name)/'external'/'Nemesis'
        m.configure(self.temp.name,8090,'',str(shared))
        sid=json.loads(m.create_session('work'))['id']
        first=m.workspace_root(sid)
        prepared=m.workspace_prepare(sid)
        self.assertEqual(first,prepared)
        (Path(prepared)/'rapport.txt').write_text('contenu')
        self.assertEqual(m.workspace_root(sid),prepared)
        self.assertEqual([item['name'] for item in json.loads(m.list_files(sid))],['rapport.txt'])
        # Preparing twice keeps the same folder instead of allocating a "(2)".
        self.assertEqual(m.workspace_prepare(sid),prepared)
        self.assertEqual(m.workspace_root(sid),prepared)

    def test_proot_download_maps_guest_paths(self):
        import proot_runtime as runtime
        with tempfile.TemporaryDirectory() as tmp:
            workspace=m.linux_volume.bucket(tmp,'General')
            guest=Path(tmp)/'rootfs'; (guest/'root').mkdir(parents=True); (guest/'root'/'out.pdf').write_bytes(b'pdf')
            with patch.object(runtime,'_FILES_DIR',tmp), patch.object(runtime,'_spec',return_value=('alpine',{'version':'v'},('x86',''))), \
                 patch.object(runtime,'_target_path',return_value=guest), \
                 patch.object(runtime,'_is_ready',return_value=True):
                self.assertEqual(runtime.guest_path('alpine','/root/out.pdf',str(workspace)),(guest/'root'/'out.pdf'))
                self.assertEqual(runtime.guest_path('alpine','/workspace/docs/a.txt',str(workspace)),(workspace/'docs/a.txt'))
                with self.assertRaises(ValueError): runtime.guest_path('alpine','/proc/version',str(workspace))
                with self.assertRaises(ValueError): runtime.guest_path('alpine','../../etc/passwd',str(workspace))
                target=workspace/'livrable.pdf'
                result=runtime.export_file('alpine','/root/out.pdf',str(target),str(workspace))
            self.assertTrue(result['success'],result)
            self.assertEqual(target.read_bytes(),b'pdf')

    def test_download_file_uses_proot_export(self):
        shared=Path(self.temp.name)/'external'/'Nemesis'
        m.configure(self.temp.name,8090,'',str(shared))
        sid=json.loads(m.create_session('code'))['id']
        with patch.object(m,'_active_environment',return_value='alpine'), \
             patch.object(m.proot_runtime,'export_file',return_value={'success':True,'path':'ignored'}) as exporter:
            result=m._tool('download_file',{'remote_path':'/root/out.pdf','path':'docs/out.pdf'},sid)
        self.assertTrue(result['success'],result)
        self.assertEqual(result['path'],'docs/out.pdf')
        exporter.assert_called_once()

if __name__ == '__main__': unittest.main()
