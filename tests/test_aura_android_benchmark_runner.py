import hashlib
import pytest

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest, AndroidMNNBenchmarkRunner
from lola_aura_device_benchmark import DeviceIdentity


class IdentityBridge:
    def runtime_identity(self):
        return "mnn-real-observed", "OpenCL"


def make_resources(root):
    for name, payload in {
        "text_encoder.mnn": b"text",
        "unet.mnn": b"unet",
        "vae_decoder.mnn": b"vae",
        "tokenizer.mtok": b"tokenizer",
    }.items():
        (root / name).write_bytes(payload)


def request(root, **overrides):
    values = dict(
        device=DeviceIdentity("android", "16", "arm64-v8a", "fixture-phone"),
        engine_id="mnn-diffusion", resource_root=str(root), model_family="sd15",
        required_resources=("text_encoder.mnn", "unet.mnn", "vae_decoder.mnn", "tokenizer.mtok"),
        runtime_revision="pinned-revision", precision="fp16", memory_mode="low",
        transformer_fuse=True, width=512, height=512, steps=20, seed=42,
    )
    values.update(overrides)
    return AndroidBenchmarkRequest(**values)


def test_validated_execution_becomes_resource_and_config_bound_manifest(tmp_path):
    make_resources(tmp_path)
    artifact = tmp_path / "image.png"; artifact.write_bytes(b"validated-image")
    values = iter([2048, 1800]); stores = iter([8192, 8100])
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: next(values), lambda: next(stores))
    manifest = runner.run(request(tmp_path), lambda: (True, str(artifact), 1234, "validated"))
    assert manifest.schema_version == 2
    assert manifest.engine.runtime_version == "mnn-real-observed"
    assert manifest.engine.execution.backend == "OpenCL"
    assert manifest.engine.execution.runtime_revision == "pinned-revision"
    assert manifest.engine.execution.memory_mode == "low"
    assert len(manifest.engine.resource_set.resources) == 4
    assert manifest.measurement.artifact_sha256 == hashlib.sha256(b"validated-image").hexdigest()
    assert manifest.measurement.available_ram_mb_before == 2048
    assert manifest.measurement.available_ram_mb_after == 1800


def test_failed_execution_keeps_failure_without_artifact_evidence(tmp_path):
    make_resources(tmp_path)
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    manifest = runner.run(request(tmp_path), lambda: (False, "", 77, "native_failed"))
    assert manifest.measurement.success is False
    assert manifest.measurement.artifact_sha256 == ""
    assert manifest.measurement.artifact_bytes == 0


def test_claimed_success_without_validated_artifact_fails_closed(tmp_path):
    make_resources(tmp_path)
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    with pytest.raises(ValueError):
        runner.run(request(tmp_path), lambda: (True, "", 10, "bad-contract"))


def test_missing_declared_resource_fails_before_execution(tmp_path):
    make_resources(tmp_path)
    (tmp_path / "unet.mnn").unlink()
    called = False
    def execute():
        nonlocal called
        called = True
        return False, "", 1, ""
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    with pytest.raises(FileNotFoundError):
        runner.run(request(tmp_path), execute)
    assert called is False


def test_execution_configuration_changes_manifest_identity(tmp_path):
    make_resources(tmp_path)
    artifact = tmp_path / "image.png"; artifact.write_bytes(b"validated-image")
    runner = AndroidMNNBenchmarkRunner(IdentityBridge(), lambda: None, lambda: None)
    a = runner.run(request(tmp_path, memory_mode="low"), lambda: (True, str(artifact), 10, ""))
    b = runner.run(request(tmp_path, memory_mode="normal"), lambda: (True, str(artifact), 10, ""))
    assert a.resource_set_sha256 == b.resource_set_sha256
    assert a.manifest_sha256() != b.manifest_sha256()
