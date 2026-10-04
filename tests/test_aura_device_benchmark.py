import hashlib
import json
import pytest

from lola_aura_device_benchmark import (
    BenchmarkMeasurement, DeviceBenchmarkManifest, DeviceIdentity,
    EngineIdentity, GenerationParameters, sha256_file,
)

MODEL_HASH = "a" * 64
ARTIFACT_HASH = "b" * 64


def manifest(success=True):
    return DeviceBenchmarkManifest(
        DeviceIdentity("android", "16", "arm64-v8a", "fixture-device"),
        EngineIdentity("mnn-diffusion", "3.x", "OpenCL", "fixture-model", MODEL_HASH, 1234),
        GenerationParameters(512, 512, 20, 42),
        BenchmarkMeasurement(success, 12345, ARTIFACT_HASH if success else "", 321 if success else 0,
                             2048, 1800, 8192, 8100, ""),
    )


def test_success_requires_artifact_evidence():
    with pytest.raises(ValueError):
        DeviceBenchmarkManifest(
            DeviceIdentity("android", "16", "arm64-v8a"),
            EngineIdentity("mnn-diffusion", "3.x", "CPU", "m", MODEL_HASH, 1),
            GenerationParameters(512, 512, 20, 1),
            BenchmarkMeasurement(True, 100),
        )


def test_manifest_is_canonical_and_hashable():
    m = manifest()
    raw = m.canonical_json()
    parsed = json.loads(raw)
    assert parsed["engine"]["engine_id"] == "mnn-diffusion"
    assert m.manifest_sha256() == hashlib.sha256(raw.encode()).hexdigest()


def test_failed_benchmark_can_exist_without_artifact():
    m = manifest(False)
    assert m.measurement.success is False
    assert m.measurement.artifact_sha256 == ""


def test_model_hashing_is_streamed_and_exact(tmp_path):
    p = tmp_path / "model.mnn"
    payload = b"model-bytes" * 1000
    p.write_bytes(payload)
    digest, size = sha256_file(str(p), chunk_bytes=17)
    assert digest == hashlib.sha256(payload).hexdigest()
    assert size == len(payload)
