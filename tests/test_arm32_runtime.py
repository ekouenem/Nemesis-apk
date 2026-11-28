import contextlib, pathlib, tempfile, unittest
from unittest.mock import patch
import alpine_install_transport as transport
import proot_runtime as rt

class GuestLaunch(unittest.TestCase):
    def test_host_vars_do_not_reach_python_v8_or_pip(self):
        with patch.object(rt,'_old_arm_kernel',return_value=True), patch.dict('os.environ',{'PYTHONHOME':'/android/private','LD_PRELOAD':'/android/host-lib'}):
            argv=rt._launch(pathlib.Path('/app/libs'),'/guest','/workspace',[],['/bin/sh','-i'])
        clean=argv[argv.index('-i')+1:];self.assertIn('TMPDIR=/tmp',clean);self.assertIn('NODE_OPTIONS=--jitless',clean)
        self.assertNotIn('/android/private',' '.join(clean));self.assertNotIn('LD_PRELOAD',' '.join(clean));self.assertIn('/proc',argv);self.assertIn('-k',argv)
        with patch.object(rt,'_old_arm_kernel',return_value=False):
            argv=rt._launch(pathlib.Path('/app/libs'),'/guest','/workspace',[],['/bin/sh','-i'])
        self.assertNotIn('-k',argv);self.assertNotIn('NODE_OPTIONS=--jitless',argv)

    def test_postinstall_mirror_and_dns_are_per_session_not_mutations(self):
        with tempfile.TemporaryDirectory() as t:
            d=pathlib.Path(t);g=d/'g';scratch=d/'tmp';scratch.mkdir();(g/'etc/apk').mkdir(parents=True)
            conf=g/'etc/apk/repositories';original=b'# comment\nhttps://dl-cdn.alpinelinux.org/alpine/v3.22/main\nhttps://dl-cdn.alpinelinux.org/alpine/v3.22/community\nhttps://custom.invalid/v3.22/main\n';conf.write_bytes(original);res=g/'etc/resolv.conf';res.write_text('search custom\n');
            with patch.object(rt,'_ANDROID_ABI','armeabi-v7a'),patch.object(rt,'_dns_now',return_value=[]):
                with rt._session_mounts(g,scratch,'alpine') as first, rt._session_mounts(g,scratch,'alpine') as second:
                    f=pathlib.Path(first[1].rsplit(':',1)[0]);j=pathlib.Path(second[1].rsplit(':',1)[0]);self.assertNotEqual(f.read_bytes(),j.read_bytes());self.assertIn(b'http://127.0.0.1:',f.read_bytes());self.assertIn(b'https://custom.invalid',f.read_bytes());self.assertEqual(conf.read_bytes(),original);self.assertEqual(len(first),2)
                self.assertEqual(list(scratch.iterdir()),[]);self.assertEqual(res.read_text(),'search custom\n')
            with patch.object(rt,'_dns_now',return_value=['192.0.2.17']):
                with rt._session_mounts(g,scratch,'debian') as mounts:self.assertEqual(pathlib.Path(mounts[1].split(':',1)[0]).read_text(),'nameserver 192.0.2.17\n')
            self.assertEqual(res.read_text(),'search custom\n');self.assertEqual(conf.read_bytes(),original)

    def test_android_user_zero_alias_does_not_disable_mirror_or_allow_guest_links(self):
        with tempfile.TemporaryDirectory() as t, patch.multiple(rt,_FILES_DIR='',_NATIVE_LIB_DIR='',_ANDROID_ABI='',_DNS_SERVERS=''), patch.object(rt,'_native_abi',return_value='armeabi-v7a'), patch.object(rt,'_dns_now',return_value=[]):
            d=pathlib.Path(t);real=d/'data/data';real.mkdir(parents=True);alias=d/'data/user/0';alias.parent.mkdir();alias.symlink_to(real,target_is_directory=True)
            rt.configure(str(alias/'app/files'),'/lib','armeabi-v7a');g=rt._target_path('alpine');etc=g/'etc/apk';etc.mkdir(parents=True);scratch=d/'tmp';scratch.mkdir()
            file=etc/'repositories';original=b'https://dl-cdn.alpinelinux.org/alpine/v3.22/main\n';file.write_bytes(original)
            with rt._session_mounts(g,scratch,'alpine') as mounts:
                self.assertEqual(len(mounts),2);self.assertIn(b'http://127.0.0.1:',pathlib.Path(mounts[1].rsplit(':',1)[0]).read_bytes());self.assertEqual(file.read_bytes(),original)
            external=d/'outside';file.rename(external);file.symlink_to(external)
            with rt._session_mounts(g,scratch,'alpine') as mounts:self.assertEqual(mounts,[])
            self.assertEqual(external.read_bytes(),original)

    def test_custom_only_mirror_does_not_open_listener(self):
        with tempfile.TemporaryDirectory() as t:
            d=pathlib.Path(t);(d/'etc/apk').mkdir(parents=True);(d/'etc/apk/repositories').write_text('https://mirror.example/\n')
            with patch.object(transport,'mirror',side_effect=AssertionError('unneeded listener')),transport.session_repositories(d,d,'armhf') as mounts:self.assertEqual(mounts,[])

    def test_upgrade_marker_requires_real_interpreters(self):
        with tempfile.TemporaryDirectory() as t, patch.object(rt,'_ANDROID_ABI','armeabi-v7a'):
            g=pathlib.Path(t)/'alpine-3.22.8-armhf';g.mkdir();(g/'.nemesis-toolchain-v3').write_text('3');self.assertFalse(rt._toolchain_ready(g));rt._mark_toolchain_ready(g);self.assertTrue(rt._toolchain_ready(g))
