import hashlib
from pathlib import Path
import pytest

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest, AndroidMNNBenchmarkRunner
from lola_aura_device_benchmark import DeviceIdentity


class IdentityBridge:
    def runtime_identity(self):
        return "mnn-real-observed", "OpenCL"


def request(model):
    return AndroidBenchmarkRequest(
        DeviceIdentity("android", "16", "arm64-v8a", "fixture-phone"),
        "mnn-diffusion", "fixture", str(model), 512, 512, 20, 42,
    )


def test_validated_execution_becomes_hash_bound_manifest(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"model")
    artifact = tmp_path / "image.png"; artifact.write_bytes(b"validated-image")
    values = iter([2048, 1800])
    stores = iter([8192, 8100])
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: next(values), lambda: next(stores))
    manifest = runner.run(request(model), lambda: (True, str(artifact), 1234, "validated"))
    assert manifest.engine.runtime_version == "mnn-real-observed"
    assert manifest.engine.backend == "OpenCL"
    assert manifest.engine.model_sha256 == hashlib.sha256(b"model").hexdigest()
    assert manifest.measurement.artifact_sha256 == hashlib.sha256(b"validated-image").hexdigest()
    assert manifest.measurement.available_ram_mb_before == 2048
    assert manifest.measurement.available_ram_mb_after == 1800


def test_failed_execution_keeps_failure_without_artifact_evidence(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"model")
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    manifest = runner.run(request(model), lambda: (False, "", 77, "native_failed"))
    assert manifest.measurement.success is False
    assert manifest.measurement.artifact_sha256 == ""
    assert manifest.measurement.artifact_bytes == 0


def test_claimed_success_without_validated_artifact_fails_closed(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"model")
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    with pytest.raises(ValueError):
        runner.run(request(model), lambda: (True, "", 10, "bad-contract"))
