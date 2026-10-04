import pytest

from lola_aura_android_native_host import AndroidMNNNativeHost, NativeHostConfig


class FakeApi:
    def __init__(self, opencl_handle=11, cpu_handle=22):
        self.opencl_handle = opencl_handle
        self.cpu_handle = cpu_handle
        self.created = []
        self.generated = []
        self.cancelled = []
        self.destroyed = []

    def create(self, model_path, backend):
        self.created.append((model_path, backend))
        return self.opencl_handle if backend == "OpenCL" else self.cpu_handle

    def generate(self, handle, prompt, output_path, width, height, steps, seed):
        self.generated.append((handle, prompt, output_path, width, height, steps, seed))
        return 0

    def cancel(self, handle): self.cancelled.append(handle)
    def destroy(self, handle): self.destroyed.append(handle)
    def runtime_version(self): return "fixture-mnn"


def test_context_is_loaded_once_and_reused(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = FakeApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    for n in range(2):
        assert host.generate_image(prompt="p", model_path=str(model), output_path=str(tmp_path / f"{n}.png"), width=512, height=512, steps=20, seed=n) == 0
    assert len(api.created) == 1
    assert len(api.generated) == 2
    host.close()
    assert api.destroyed == [11]


def test_opencl_failure_falls_back_to_cpu_when_allowed(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = FakeApi(opencl_handle=0, cpu_handle=22)
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model), True, True))
    assert host.backend_name() == "CPU"
    assert [x[1] for x in api.created] == ["OpenCL", "CPU"]
    host.close()


def test_opencl_failure_does_not_fallback_when_disabled(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    host = AndroidMNNNativeHost(FakeApi(opencl_handle=0), NativeHostConfig(str(model), True, False))
    with pytest.raises(RuntimeError): host.backend_name()


def test_model_path_cannot_change_after_host_configuration(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    other = tmp_path / "other.mnn"; other.write_bytes(b"y")
    host = AndroidMNNNativeHost(FakeApi(), NativeHostConfig(str(model)))
    with pytest.raises(ValueError):
        host.generate_image(prompt="p", model_path=str(other), output_path=str(tmp_path / "o.png"), width=512, height=512, steps=20, seed=1)


def test_cancel_and_close_are_idempotent_and_close_blocks_reuse(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = FakeApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    assert host.backend_name() == "OpenCL"
    host.cancel(); host.close(); host.close()
    assert api.cancelled == [11]
    assert api.destroyed == [11]
    with pytest.raises(RuntimeError): host.backend_name()
