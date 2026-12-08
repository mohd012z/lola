from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CPP = ROOT / "android/app/src/main/cpp"

def test_native_runtime_source_location_matches_ci():
    assert (CPP / "../../../../third_party/llama.cpp").resolve() == ROOT / "android/third_party/llama.cpp"
    cmake = (CPP / "CMakeLists.txt").read_text()
    assert "/../../../../third_party/llama.cpp" in cmake
    assert "message(FATAL_ERROR" in cmake
    assert "set(BUILD_SHARED_LIBS OFF" in cmake
    assert "#error Real llama.cpp runtime is mandatory" in (CPP / "lola_llama_jni.cpp").read_text()

def test_real_model_test_not_unconditionally_ignored():
    source = (ROOT / "android/app/src/androidTest/java/com/msa/lola/engine/RealGgufInferenceInstrumentedTest.kt").read_text()
    assert "@Ignore(" not in source
    workflow = (ROOT / ".github/workflows/android-apk.yml").read_text()
    assert "RealGgufInferenceInstrumentedTest" in workflow
    assert "OK \\(1 test\\)" in workflow
