from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
CANONICAL = ROOT / "android" / "aura_mnn_native"
COMPAT = ROOT / "android" / "aura_native"
PIN = CANONICAL / "MNN_PIN.cmake"
CMAKE = CANONICAL / "CMakeLists.txt"
CANONICAL_HEADER = CANONICAL / "include" / "aura_mnn_native.h"
CANONICAL_README = CANONICAL / "README.md"
COMPAT_HEADER = COMPAT / "include" / "aura_mnn_native.h"
COMPAT_README = COMPAT / "README.md"
WORKFLOW = ROOT / ".github" / "workflows" / "aura-mnn-native-build.yml"


def test_mnn_pin_is_full_immutable_commit_and_expected_release():
    text = PIN.read_text(encoding="utf-8")
    assert 'AURA_MNN_VERSION "3.6.1"' in text
    match = re.search(r'AURA_MNN_GIT_COMMIT "([0-9a-f]+)"', text)
    assert match and len(match.group(1)) == 40
    assert match.group(1) == "d407447ed56c4121a11ccbd266dc184ca1ead0c2"


def test_pin_declares_android_diffusion_capabilities():
    text = PIN.read_text(encoding="utf-8")
    for option in (
        "MNN_LOW_MEMORY=ON", "MNN_BUILD_DIFFUSION=ON", "MNN_BUILD_LLM=ON",
        "MNN_IMGCODECS=ON", "MNN_OPENCL=ON", "MNN_SEP_BUILD=OFF",
        "MNN_SUPPORT_TRANSFORMER_FUSE=ON",
    ):
        assert option in text


def test_native_build_does_not_silently_fetch_mnn():
    text = CMAKE.read_text(encoding="utf-8")
    lowered = text.lower()
    assert "fetchcontent" not in lowered
    assert "externalproject_add" not in lowered
    assert "aura_mnn_source_commit" in lowered
    assert "does not match the audited aura pin" in lowered


def test_canonical_native_header_is_versioned_integer_handle_abi():
    text = CANONICAL_HEADER.read_text(encoding="utf-8")
    assert "#define AURA_MNN_ABI_VERSION 1" in text
    assert "int64_t aura_mnn_create" in text
    assert "int32_t aura_mnn_abi_version(void);" in text
    assert "const char* aura_mnn_backend_name(int64_t handle);" in text
    assert "AuraMnnContext*" not in text


def test_compatibility_tree_is_explicitly_non_production_and_abi_incompatible():
    header = COMPAT_HEADER.read_text(encoding="utf-8")
    readme = COMPAT_README.read_text(encoding="utf-8").lower()
    assert "AuraMnnContext *aura_mnn_create" in header
    assert "compatibility/introspection-only" in readme
    assert "not" in readme and "production" in readme and "generation" in readme
    assert "borrowed" in readme and "tensor" in readme and "pointer" in readme


def test_canonical_readme_describes_real_cpu_adapter_not_stale_stub_only_state():
    text = CANONICAL_README.read_text(encoding="utf-8")
    lowered = text.lower()
    assert "aura_mnn_cpu_adapter.cpp" in text
    assert "AURA_MNN_ENABLE_REAL=ON" in text
    assert "canonical" in lowered and "generation" in lowered
    assert "currently fails configuration" not in lowered
    assert "unimplemented adapter" not in lowered
    assert "physical" in lowered and "production" in lowered


def test_native_build_proof_requires_version_and_backend_symbols():
    text = WORKFLOW.read_text(encoding="utf-8")
    for symbol in (
        "aura_mnn_create", "aura_mnn_generate", "aura_mnn_cancel",
        "aura_mnn_destroy", "aura_mnn_runtime_version",
        "aura_mnn_abi_version", "aura_mnn_backend_name",
    ):
        assert symbol in text
