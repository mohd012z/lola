import threading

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


class BlockingApi(FakeApi):
    def __init__(self):
        super().__init__()
        self.started = threading.Event()
        self.release = threading.Event()
        self.cancel_seen = threading.Event()
        self.generate_returned = threading.Event()
        self.events = []

    def generate(self, handle, prompt, output_path, width, height, steps, seed):
        self.generated.append((handle, prompt, output_path, width, height, steps, seed))
        self.events.append("generate-start")
        self.started.set()
        self.release.wait(2.0)
        self.events.append("generate-end")
        self.generate_returned.set()
        return 0

    def cancel(self, handle):
        self.cancelled.append(handle)
        self.events.append("cancel")
        self.cancel_seen.set()

    def destroy(self, handle):
        self.destroyed.append(handle)
        self.events.append("destroy")


def _start_generation(host, model, output):
    errors = []

    def run():
        try:
            host.generate_image(
                prompt="p",
                model_path=str(model),
                output_path=str(output),
                width=512,
                height=512,
                steps=20,
                seed=1,
            )
        except Exception as exc:  # pragma: no cover - asserted by caller
            errors.append(exc)

    thread = threading.Thread(target=run, daemon=True)
    thread.start()
    return thread, errors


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
    assert api.cancelled == []
    assert api.destroyed == [11]
    with pytest.raises(RuntimeError): host.backend_name()


def test_cancel_reaches_native_while_generation_is_blocked(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = BlockingApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    worker, errors = _start_generation(host, model, tmp_path / "o.png")
    assert api.started.wait(1.0)
    cancel_thread = threading.Thread(target=host.cancel, daemon=True)
    cancel_thread.start()
    try:
        assert api.cancel_seen.wait(0.3), "cancel did not reach native while generation was active"
        assert worker.is_alive()
    finally:
        api.release.set()
    worker.join(1.0); cancel_thread.join(1.0)
    assert not errors


def test_cancel_while_idle_does_not_poison_next_generation(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = FakeApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    assert host.backend_name() == "OpenCL"
    host.cancel()
    assert api.cancelled == []
    assert host.generate_image(prompt="p", model_path=str(model), output_path=str(tmp_path / "o.png"), width=512, height=512, steps=20, seed=1) == 0
    assert api.cancelled == []


def test_late_cancel_after_generation_does_not_poison_next_generation(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = FakeApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    assert host.generate_image(prompt="p", model_path=str(model), output_path=str(tmp_path / "one.png"), width=512, height=512, steps=20, seed=1) == 0
    host.cancel()
    assert api.cancelled == []
    assert host.generate_image(prompt="p", model_path=str(model), output_path=str(tmp_path / "two.png"), width=512, height=512, steps=20, seed=2) == 0


def test_close_cancels_active_generation_before_destroy(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = BlockingApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    worker, errors = _start_generation(host, model, tmp_path / "o.png")
    assert api.started.wait(1.0)
    closer = threading.Thread(target=host.close, daemon=True)
    closer.start()
    try:
        assert api.cancel_seen.wait(0.3), "close did not request cancellation before waiting"
        assert "destroy" not in api.events
    finally:
        api.release.set()
    worker.join(1.0); closer.join(1.0)
    assert not errors
    assert api.destroyed == [11]
    assert api.events.index("cancel") < api.events.index("destroy")
    assert api.events.index("generate-end") < api.events.index("destroy")


def test_close_destroy_is_exactly_once_under_cancel_race(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    api = BlockingApi()
    host = AndroidMNNNativeHost(api, NativeHostConfig(str(model)))
    worker, errors = _start_generation(host, model, tmp_path / "o.png")
    assert api.started.wait(1.0)
    canceller = threading.Thread(target=host.cancel, daemon=True)
    closer = threading.Thread(target=host.close, daemon=True)
    canceller.start(); closer.start()
    try:
        assert api.cancel_seen.wait(0.3)
    finally:
        api.release.set()
    worker.join(1.0); canceller.join(1.0); closer.join(1.0)
    host.close()
    assert not errors
    assert api.destroyed == [11]
