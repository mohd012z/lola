from pathlib import Path
import tempfile, subprocess, os, hashlib, shutil

SOURCE=Path(__file__).resolve().parents[1] / 'verify-release-apk.sh'
RESULTS=[]

def run_case(label, with_apk, with_sdk, checksum, bad_signature=False, missing_sha256=False):
    with tempfile.TemporaryDirectory(prefix='lola-release-gate-') as folder:
        root=Path(folder)
        shutil.copy2(SOURCE,root/'verify-release-apk.sh')
        apk=root/'out'/'lola-aigentic-debug.apk'
        apk.parent.mkdir(parents=True)
        if with_apk: apk.write_bytes(b'MOCK-NOT-AN-APK-THIS-IS-A-FIXTURE')
        if checksum=='valid':
            (root/'out'/'lola-aigentic-debug.sha256').write_text(hashlib.sha256(apk.read_bytes()).hexdigest()+'  '+apk.name+'\n')
        elif checksum=='invalid':
            (root/'out'/'lola-aigentic-debug.sha256').write_text('0'*64+'  '+apk.name+'\n')
        env=os.environ.copy()
        env.pop('ANDROID_HOME',None);env.pop('ANDROID_SDK_ROOT',None)
        if with_sdk:
            sdk=root/'sdk';build=sdk/'build-tools'/'34.0.0';build.mkdir(parents=True)
            scripts={
                'apksigner':('#!/bin/sh\nexit 4\n' if bad_signature else '#!/bin/sh\necho "Signer #1 certificate SHA-256 digest: '+('a'*64)+'"\n'),
                'zipalign':'#!/bin/sh\nexit 0\n',
                'aapt':"#!/bin/sh\necho \"package: name='com.lola.aigentic' versionCode='13' versionName='0.2.11'\"\necho \"sdkVersion:'24'\"\necho \"targetSdkVersion:'34'\"\n"
            }
            for name,script in scripts.items():
                exe=build/name;exe.write_text(script);exe.chmod(0o755)
            env['ANDROID_HOME']=str(sdk)
        bash_path=shutil.which('bash')
        if missing_sha256:
            minimal_bin=root/'minimal-bin'
            minimal_bin.mkdir()
            for tool in ('dirname', 'mkdir', 'tee'):
                (minimal_bin/tool).symlink_to(shutil.which(tool))
            env['PATH']=str(minimal_bin)
        r=subprocess.run([bash_path,str(root/'verify-release-apk.sh')],env=env,text=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        log=r.stdout+r.stderr
        results={'missing_apk': (r.returncode==2 and 'BLOCKED | APK file' in log),
                 'no_sdk':(r.returncode==2 and 'BLOCKED | SDK release tools' in log),
                 'bad_hash':(r.returncode==1 and 'FAIL | Published checksum' in log),
                 'bad_sign':(r.returncode==1 and 'FAIL | APK cryptographic signature' in log),
                 'missing_sha256':(r.returncode==2 and 'BLOCKED | Artifact SHA-256 calculated' in log and 'BLOCKED | Published checksum' in log and 'FAIL | Published checksum' not in log),
                 'mock_positive':(r.returncode==2 and 'PASS | Android manifest identity' in log and 'BLOCKED | Physical-device install' in log)}
        passed=results[label]
        RESULTS.append((label,passed,r.returncode,log.splitlines()[-1] if log else ''))
        assert passed, f'FAIL CASE {label}: {log}'

run_case('missing_apk',False,False,None)
run_case('no_sdk',True,False,'valid')
run_case('bad_hash',True,True,'invalid')
run_case('bad_sign',True,True,'valid',True)
run_case('mock_positive',True,True,'valid')
run_case('missing_sha256',True,False,'valid',missing_sha256=True)
for name,passed,code,summary in RESULTS:print(f'{name}: {"PASS" if passed else "FAIL"} exit={code} summary={summary}')
print(f'PASS {sum(v[1] for v in RESULTS)}/{len(RESULTS)} controlled tests; these do not verify a real APK')
