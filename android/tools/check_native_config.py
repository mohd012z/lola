import json, pathlib, shutil, subprocess, tempfile, sys
source=pathlib.Path(sys.argv[1]).resolve()
with tempfile.TemporaryDirectory() as t:
    root=pathlib.Path(t); cpp=root/'android/app/src/main/cpp'; cpp.mkdir(parents=True)
    shutil.copyfile(source,cpp/'CMakeLists.txt')
    (cpp/'lola_llama_jni.cpp').write_text('int fixture_only = 0;\n')
    # Host configuration fixture, not an Android build or a real inference engine.
    lib=root/'liblog-fixture.a'; lib.touch()
    def configure(name,strict):
        return subprocess.run(['cmake','-S',str(cpp),'-B',str(root/name),'-Dlog-lib='+str(lib),'-DLOLA_REQUIRE_LLAMA='+('ON' if strict else 'OFF'),'-DCMAKE_EXPORT_COMPILE_COMMANDS=ON'],text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    def ok(label,cond,detail=''):
        if not cond: raise AssertionError(label+'\n'+detail)
        print('PASS '+label)
    a=configure('missing_strict',True)
    ok('missing real-engine directory fails strict configuration',a.returncode!=0 and 'LOLA native inference required' in a.stdout,a.stdout)
    b=configure('missing_optional',False)
    ok('optional stub emits explicit warning',b.returncode==0 and 'building explicit stub JNI library' in b.stdout,b.stdout)
    # Wrong root-level path deliberately contains a target: must not satisfy strict build.
    wrong=root/'third_party/llama.cpp'; wrong.mkdir(parents=True); (wrong/'CMakeLists.txt').write_text('add_library(llama INTERFACE)\n')
    c=configure('wrong_path',True)
    ok('root-level decoy does not satisfy Android engine lookup',c.returncode!=0 and 'LOLA native inference required' in c.stdout,c.stdout)
    real=root/'android/third_party/llama.cpp'; real.mkdir(parents=True);(real/'CMakeLists.txt').write_text('add_library(not_llama INTERFACE)\n')
    d=configure('wrong_target',True)
    ok('malformed provisioned engine rejected',d.returncode!=0 and 'does not define target llama' in d.stdout,d.stdout)
    (real/'CMakeLists.txt').write_text('add_library(llama INTERFACE)\n')
    e=configure('valid_path',True)
    ok('Android-relative engine selected in strict mode',e.returncode==0 and 'LOLA native inference: llama.cpp linked' in e.stdout,e.stdout)
    commands=json.loads((root/'valid_path/compile_commands.json').read_text())
    ok('real-engine compile definition emitted',any('LOLA_HAS_LLAMA_CPP=1' in x.get('command','') for x in commands))
    print('6/6 configuration checks passed (host CMake, synthetic targets only)')
