from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
PIN = ROOT / "android" / "aura_mnn_native" / "MNN_PIN.cmake"
CMAKE = ROOT / "android" / "aura_mnn_native" / "CMakeLists.txt"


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
