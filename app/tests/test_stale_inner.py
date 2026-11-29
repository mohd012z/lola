import os, tempfile, pathlib, subprocess, shutil, unittest
SOURCE = pathlib.Path(__file__).resolve().parents[1] / 'build-local-apk.sh'
class Tests(unittest.TestCase):
    def run_mock(self,mode):
        with tempfile.TemporaryDirectory() as t:
            root=pathlib.Path(t); app=root/'app'; app.mkdir(); shutil.copyfile(SOURCE,app/SOURCE.name)
            sdk=root/'sdk'; tools=sdk/'build-tools/34.0.0';tools.mkdir(parents=True)
            platform=sdk/'platforms/android-34';platform.mkdir(parents=True);(platform/'android.jar').touch()
            bin=root/'bin';bin.mkdir()
            def write(p,s):p.write_text(s);p.chmod(0o755)
            write(bin/'java','#!/bin/sh\necho \'openjdk version "17.0.1"\' >&2\n')
            for n in ('apksigner','zipalign'):write(tools/n,'#!/bin/sh\nexit 0\n')
            wrapper=app/'gradle/wrapper';wrapper.mkdir(parents=True);(wrapper/'gradle-wrapper.jar').touch()
            apk=app/'app/build/outputs/apk/debug/app-debug.apk';apk.parent.mkdir(parents=True);apk.write_bytes(b'old apk')
            write(app/'gradlew','#!/bin/sh\ncase "$1" in\n :app:assembleDebug) '+ ('printf "new apk" > app/build/outputs/apk/debug/app-debug.apk' if mode=='new' else 'true')+';;\nesac\nexit 0\n')
            env=dict(os.environ,ANDROID_HOME=str(sdk),ANDROID_SDK_ROOT=str(sdk),PATH=str(bin)+':'+os.environ['PATH'],LOLA_VERIFY_INSTALL='0')
            r=subprocess.run(['bash',str(app/SOURCE.name)],env=env,text=True,capture_output=True)
            out=app/'out/lola-aigentic-debug.apk'
            return r.returncode,out.read_bytes() if out.exists() else None,r.stdout+r.stderr
    def test_old_internal_apk_cannot_be_published(self):
        rc,artifact,log=self.run_mock('stale');self.assertNotEqual(rc,0,log);self.assertIsNone(artifact)
    def test_new_apk_published(self):
        rc,artifact,log=self.run_mock('new');self.assertEqual(rc,0,log);self.assertEqual(artifact,b'new apk')
