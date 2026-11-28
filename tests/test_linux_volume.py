"""Contract: one Linux workspace, no public bootstrap and no silent fallback."""
import json, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import mobile_agent as m
import linux_volume as volume

class LinuxVolumeTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.files=Path(self.tmp.name)/'app'/'files';self.old=Path(self.tmp.name)/'sdcard'/'Nemesis'
        m.configure(self.files,8090,'',self.old);self.sid=json.loads(m.create_session('code'))['id']
    def test_configure_never_creates_or_migrates_public_files(self):
        self.assertFalse(self.old.exists());self.old.mkdir(parents=True);keep=self.old/'legacy';keep.write_text('conserver')
        m.configure(self.files,8090,'',self.old);self.assertEqual([keep],list(self.old.iterdir()));self.assertEqual(keep.read_text(),'conserver')
        self.assertNotIn(self.old,Path(m.workspace_prepare(self.sid)).parents);self.assertTrue(Path(m.skills_root()).is_relative_to(volume.root(self.files)))
    def test_none_disables_only_file_tools_not_android_bridge(self):
        import types,sys
        class Bridge:
            @staticmethod
            def execute(action,args):return json.dumps({'success':True,'action':action})
        with patch.object(m,'_active_environment',return_value=''),patch.dict(sys.modules,{'java':types.SimpleNamespace(jclass=lambda n:Bridge)}):
            for name in ('write_file','read_file','glob','download_file','bash'):
                self.assertFalse(m._tool(name,{'command':'pwd','path':'x','content':'x'},self.sid)['success'],name)
            self.assertTrue(m._tool('android_device',{'action':'list_apps'},self.sid)['success']);self.assertFalse(Path(m.workspace_root(self.sid)).exists())
    def test_mount_is_scoped_and_import_export_round_trip(self):
        with patch.object(m,'_active_environment',return_value='alpine'),patch.object(m.proot_runtime,'installed',return_value=True):
            inp=m._buffer_dir()/'ui-import-test.tmp';inp.write_bytes(b'1');key=self.sid;fn=m.library_import('session',key,'rapport.txt',inp,'alpine');self.assertEqual(fn,'rapport.txt');self.assertEqual(m.library_import('session',key,fn,inp,'alpine'),'rapport (2).txt')
            self.assertTrue(m._tool('append',{'path':'/workspace/rapport.txt','content':'2'},key)['success']);mount=volume.mount(self.files,m.workspace_root(key));self.assertEqual((mount/fn).read_text(),'12')
            self.assertEqual(m._tool('read_file',{'path':fn},key)['content'],'12');self.assertEqual(json.loads(m.library_index())[0]['count'],2)
            dest=m._buffer_dir()/'ui-view-test.txt';dest.touch();m.library_snapshot('session',key,fn,dest,'alpine');self.assertEqual(dest.read_bytes(),b'12')
            for outside in (self.files,self.old,volume.root(self.files),volume.bucket(self.files,'Skills')):
                with self.assertRaises(ValueError):volume.mount(self.files,outside)
            with self.assertRaises(ValueError):m.library_snapshot('session',key,fn,dest,'debian')
            for bad in ('/sdcard/x','../private','/workspace/../escape'):
                self.assertFalse(m._tool('write_file',{'path':bad,'content':'x'},key)['success'])
    def test_private_legacy_recovery_is_lossless_and_not_repeated(self):
        d=self.files/'workspace';d.mkdir();(d/'original').write_text('ok');m.configure(self.files)
        p=volume.bucket(self.files,'Recovered')/'workspace'/'original';self.assertEqual(p.read_text(),'ok');m.configure(self.files);self.assertEqual(list(p.parent.iterdir()),[p]);self.assertFalse(self.old.exists())
    def test_ssh_never_uses_local_files_on_error_project_and_terminal_agree(self):
        pid=json.loads(m.project_create('Test SSH'))['id'];sid=json.loads(m.create_session('code',pid))['id'];self.assertEqual(m._remote_slot('session',sid),m._remote_slot('project',pid))
        with patch.object(m,'_active_environment',return_value='ssh'),patch.object(m,'_sftp',side_effect=OSError('hors ligne')) as sftp:
            result=m._tool('write_file',{'path':'/workspace/x','content':'no'},sid);self.assertFalse(result['success']);sftp.assert_called_once_with('project-'+pid,'write_file',{'path':'x','content':'no'});self.assertFalse((Path(m.project_root(pid))/'x').exists());self.assertIn('project-'+pid,m._shell_prefix(m._remote_slot('session',sid)))
    def test_project_is_indexed_once_and_terminal_files_visible(self):
        with patch.object(m,'_active_environment',return_value='alpine'),patch.object(m.proot_runtime,'installed',return_value=True):
            pid=json.loads(m.project_create('Un projet'))['id'];a=json.loads(m.create_session('code',pid))['id'];b=json.loads(m.create_session('code',pid))['id'];self.assertTrue(m._tool('write_file',{'path':'a.txt','content':'ok'},a)['success']);self.assertEqual(m._tool('read_file',{'path':'a.txt'},b)['content'],'ok')
            (volume.bucket(self.files,'Terminal')/'terminal.txt').write_text('shell');self.assertEqual({g['kind'] for g in json.loads(m.library_index())},{'project','Terminal'})
            with patch.object(m.proot_runtime,'terminal_start',return_value='{}') as terminal:m.environment_terminal_start('alpine',80,24,b);self.assertEqual(terminal.call_args.args[1],m.project_root(pid))
