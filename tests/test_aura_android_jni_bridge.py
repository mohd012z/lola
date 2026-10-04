from pathlib import Path

from lola_aura_android_jni_bridge import AndroidJniMNNBridge
from lola_aura_mnn_adapter import MNNGenerationRequest


class FakeNative:
    def __init__(self, code=0, payload=b"native-output", fail=None):
        self.code = code
        self.payload = payload
        self.fail = fail
        self.last = None

    def generate_image(self, **kwargs):
        self.last = kwargs
        if self.fail:
            raise self.fail
        Path(kwargs["output_path"]).write_bytes(self.payload)
        return self.code

    def runtime_version(self):
        return "fixture-mnn-3.x"

    def backend_name(self):
        return "OpenCL"


def request():
    return MNNGenerationRequest("a small aircraft cabin", "/models/diffusion.mnn", 512, 512, 20, 42)


def test_bridge_passes_bounded_request_fields_to_native(tmp_path):
    native = FakeNative()
    bridge = AndroidJniMNNBridge(native)
    output = tmp_path / "image.png"
    result = bridge.generate(request(), output)
    assert result.success is True
    assert result.output_path == str(output.resolve())
    assert native.last == {
        "prompt": "a small aircraft cabin",
        "model_path": "/models/diffusion.mnn",
        "output_path": str(output.resolve()),
        "width": 512,
        "height": 512,
        "steps": 20,
        "seed": 42,
    }


def test_native_zero_does_not_validate_artifact(tmp_path):
    native = FakeNative(payload=b"not-an-image")
    result = AndroidJniMNNBridge(native).generate(request(), tmp_path / "bad.png")
    # Transport success only. ImageArtifactValidator remains downstream authority.
    assert result.success is True
    assert Path(result.output_path).read_bytes() == b"not-an-image"


def test_nonzero_native_exit_fails_closed(tmp_path):
    result = AndroidJniMNNBridge(FakeNative(code=7)).generate(request(), tmp_path / "out.png")
    assert result.success is False
    assert result.diagnostic == "jni_native_exit_7"


def test_native_exception_is_type_only_bounded_diagnostic(tmp_path):
    secret = "do-not-leak-native-message"
    result = AndroidJniMNNBridge(FakeNative(fail=RuntimeError(secret))).generate(request(), tmp_path / "out.png")
    assert result.success is False
    assert result.diagnostic == "jni_RuntimeError"
    assert secret not in result.diagnostic


def test_runtime_identity_is_observed_not_inferred():
    assert AndroidJniMNNBridge(FakeNative()).runtime_identity() == ("fixture-mnn-3.x", "OpenCL")
