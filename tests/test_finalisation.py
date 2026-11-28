"""Routing, automation state transitions and ARM installation contracts. No inference or user data."""
import concurrent.futures,datetime,importlib.util,json,os,ssl,sys,tempfile,threading,time,types,unittest,urllib.request
from pathlib import Path
from unittest.mock import patch
import mobile_agent as m,agent_capabilities as ac,proot_runtime as rt,alpine_install_transport as arm
ROOT=Path(__file__).resolve().parents[1];spec=importlib.util.spec_from_file_location('development_proxy',ROOT/'scripts/preview_vm/dev_network.py');net=importlib.util.module_from_spec(spec);spec.loader.exec_module(net)
class Scheduler:
    def __init__(self):self.alarms={};self.allow=True
    def schedule(self,i,at,repeat):
        if self.allow:self.alarms[i]=(at,repeat)
        return self.allow
    def cancel(self,i):self.alarms.pop(i,None);return True
    def nextOccurrenceMillis(self,at,rep):return int((time.time()+86400)*1000)
class AlarmPolicy(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);m.configure(self.tmp.name);self.sch=Scheduler();self.enter=lambda cm:(self.addCleanup(cm.stop),cm.start())[1];self.enter(patch.dict(sys.modules,java=types.SimpleNamespace(jclass=lambda name:self.sch)));self.enter(patch.object(m,'_public_demo',return_value=True));self.flag=Path(self.tmp.name)/'.automations-preview-v1';self.sid=self.create('work');self.other=self.create('code');self.clock=(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(hours=1)).isoformat();self.args={'title':'Rappel local','prompt':'Préparer une liste','run_at':self.clock,'repeat':'daily'}
    def create(self,mode):return json.loads(m.create_session(mode))['id']
    def tool(self,mode,sid,key,args):return m._dispatch_agent_tool(mode,sid,key,args,m._agent_inventory(mode,sid))
    def new(self,mode='work',sid=None):return self.tool(mode,sid or self.sid,'automation_schedule',self.args)
    def due(self,i):
        with m._db() as db:db.execute('UPDATE automations SET run_at=? WHERE id=?',(time.time()-2,i))
        return json.loads(m.automation_due(i))
    def test_opt_in_and_scope(self):
        self.assertFalse(self.new()['success']);self.flag.touch();
        for mode,sid in [('work',self.sid),('code',self.other)]:
            self.assertTrue(ac.AUTO<=m._agent_inventory(mode,sid).keys());o=self.new(mode,sid);self.assertEqual(o['max_runs'],3);i=o['id'];self.assertIn(i,self.sch.alarms);other=self.other if sid==self.sid else self.sid;self.assertFalse(self.tool('code',other,'automation_cancel',{'id':i})['success']);self.assertTrue(self.tool(mode,sid,'automation_cancel',{'id':i})['success']);self.assertNotIn(i,self.sch.alarms)
    def test_reservations_are_bounded_even_when_paused(self):
        self.flag.touch();a=[self.new() for _ in range(3)];self.assertFalse(self.new()['success']);self.assertTrue(json.loads(m.automation_pause(self.sid,a[0]['id']))['success']);self.assertFalse(self.new()['success']);
        for _ in range(3):self.assertTrue(self.new('code',self.other)['success']);
        s3=self.create('code');self.assertTrue(self.new('code',s3)['success']);self.assertTrue(self.new('code',s3)['success']);self.assertFalse(self.new('code',s3)['success']);self.assertFalse(self.new('work',self.sid)['success'])
    def test_duplicate_delivery_and_no_recursive_schedule(self):
        self.flag.touch();i=self.new()['id'];
        with m._db() as db:db.execute('UPDATE automations SET run_at=0 WHERE id=?',(i,))
        with concurrent.futures.ThreadPoolExecutor(3) as ex:ls=list(ex.map(lambda _:json.loads(m.automation_due(i))['due'],range(3)))
        self.assertEqual(ls.count(True),1);specs=m._agent_inventory('work',self.sid);self.assertNotIn('automation_schedule',specs);self.assertNotIn('bash',specs);self.assertFalse(json.loads(m.automation_schedule(self.sid,'x','x',self.clock))['success']);self.assertEqual(json.loads(m.automation_complete(i,True))['status'],'scheduled');self.assertIn('automation_schedule',m._agent_inventory('work',self.sid))
    def test_public_recurrence_ends_at_three_private_keeps_it(self):
        self.flag.touch();i=self.new()['id'];
        for n in range(3):self.assertTrue(self.due(i)['due']);d=json.loads(m.automation_complete(i,True));self.assertEqual(d['status'],'scheduled' if n<2 else 'completed')
        with patch.object(m,'_public_demo',return_value=False):
            j=self.new()['id'];
            for _ in range(4):self.assertTrue(self.due(j)['due']);self.assertEqual(json.loads(m.automation_complete(j,True))['status'],'scheduled')
    def test_refused_wakeup_is_not_reported_scheduled(self):
        self.flag.touch();i=self.new()['id'];self.assertTrue(self.due(i)['due']);self.sch.allow=False;self.assertFalse(json.loads(m.automation_complete(i,True))['success']);self.assertEqual(json.loads(m.automation_list(self.sid))['automations'][0]['status'],'paused')
    def test_early_delivery_does_not_hide_a_failed_rearm(self):
        self.flag.touch();i=self.new()['id'];self.sch.allow=False;d=json.loads(m.automation_due(i));self.assertFalse(d['success']);self.assertFalse(d['due']);self.assertEqual(json.loads(m.automation_list(self.sid))['automations'][0]['status'],'paused')
    def test_removing_opt_in_pauses_instead_of_sending(self):
        self.flag.touch();i=self.new()['id'];self.flag.unlink();self.assertFalse(self.due(i)['due']);self.assertEqual(json.loads(m.automation_list(self.sid))['automations'][0]['status'],'paused')
class EgressAndInstall(unittest.TestCase):
    def test_exact_https_destination(self):
        self.assertEqual(net.destination('docs.python.org:443'),'docs.python.org')
        for x in ('docs.python.org:80','127.0.0.1:443','metadata.invalid:443','sub.pypi.org:443','docs.python.org.extra:443'):
            with self.assertRaises(ValueError):net.destination(x)
    def test_real_clienthello_checks_name(self):
        for name in ['docs.python.org','not-authorized.invalid']:
            out=ssl.MemoryBIO();tls=ssl.create_default_context().wrap_bio(ssl.MemoryBIO(),out,server_side=False,server_hostname=name)
            with self.assertRaises(ssl.SSLWantReadError):tls.do_handshake()
            b=out.read();n=int.from_bytes(b[6:9],'big');
            if name in net.SITES:self.assertEqual(net.server_name(b[9:9+n]),name)
            else:
                with self.assertRaises(ValueError):net.server_name(b[9:9+n])
    def test_process_abi_not_hardware_list(self):
        with tempfile.TemporaryDirectory() as td:
            f=Path(td)/'libproot.so';h=bytearray(20);h[:6]=b'\x7fELF\x01\x01';h[18]=40;f.write_bytes(h);self.assertEqual(rt._native_abi(f,'arm64-v8a'),'armeabi-v7a');h[4]=2;h[18]=183;f.write_bytes(h);self.assertEqual(rt._native_abi(f,'armeabi-v7a'),'arm64-v8a')
    def test_resume_uses_guest_not_android_links(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td);(p/'etc').mkdir();(p/'bin').mkdir();(p/'bin/sh').symlink_to('/bin/busybox');self.assertFalse(rt._resumable_root(p));(p/'bin/busybox').write_text('fixture');self.assertTrue(rt._resumable_root(p));(p/'bin/busybox').unlink();(p/'bin/busybox').symlink_to('/bin/sh');self.assertFalse(rt._resumable_root(p))
    def test_arm_install_preserves_signed_modes_and_bypasses_proxy_only_for_local_index(self):
        with tempfile.TemporaryDirectory() as td:
            root=Path(td);(root/'etc/apk').mkdir(parents=True);libs=root/'libs';libs.mkdir();captured=[]
            def done(argv,**kw):captured.append((argv[-1],kw['env']));return types.SimpleNamespace(returncode=0,stdout=b'')
            with patch.object(rt,'_ensure_native_libs',return_value=(libs,root)),patch.object(rt,'_proot_env',return_value={'HOME':'/root','HTTPS_PROXY':'fixture'}),patch.object(rt,'_ANDROID_ABI','armeabi-v7a'),patch.object(rt,'_DNS_SERVERS',''),patch.object(rt,'_seed_guest_ca_bundle'),patch.object(rt,'_append_log'),patch.object(rt.subprocess,'run',side_effect=done):rt._bootstrap_tools('alpine',root)
            first,env=captured[0];self.assertIn('apk --repositories-file /etc/apk/nemesis-install-',first);self.assertNotIn('--no-chown',first);self.assertNotIn('--allow-untrusted',first);self.assertNotIn('HTTPS_PROXY',env);self.assertIn('sudo -S',captured[1][0]);self.assertFalse(list((root/'etc/apk').glob('nemesis-install-*')))
    def test_android_mirror_private_ephemeral_fixed_repositories(self):
        with tempfile.TemporaryDirectory() as td:
            g=Path(td);(g/'etc/apk').mkdir(parents=True);(g/'etc/apk/repositories').write_text('user config\n');
            with arm.repositories(g,'armhf') as guest:
                f=g/guest.lstrip('/');lines=f.read_text().splitlines();self.assertEqual(len(lines),2);self.assertTrue(lines[0].startswith('http://127.0.0.1:'));self.assertTrue(lines[0].endswith('/main'));self.assertTrue(lines[1].endswith('/community'))
                with self.assertRaises(urllib.error.HTTPError) as e:urllib.request.urlopen(lines[0]+'/x86/other.txt',timeout=3)
                self.assertEqual(e.exception.code,404)
            self.assertFalse(f.exists());self.assertEqual((g/'etc/apk/repositories').read_text(),'user config\n')
