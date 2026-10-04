import hashlib
import json
import pytest

from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters
from lola_aura_device_benchmark_v2 import (
    DeviceBenchmarkManifestV2, DiffusionEngineIdentity, DiffusionExecutionConfig,
)
from lola_aura_diffusion_resources import DiffusionResource, DiffusionResourceSet


def resources():
    return DiffusionResourceSet("sd15", (
        DiffusionResource("text_encoder.mnn", "a" * 64, 10),
        DiffusionResource("unet.mnn", "b" * 64, 20),
        DiffusionResource("vae_decoder.mnn", "c" * 64, 30),
        DiffusionResource("tokenizer.mtok", "d" * 64, 40),
    ))


def manifest(backend="CPU", memory="low"):
    return DeviceBenchmarkManifestV2(
        DeviceIdentity("android", "16", "arm64-v8a", "fixture-phone"),
        DiffusionEngineIdentity(
            "mnn-diffusion", "3.x", resources(),
            DiffusionExecutionConfig("pinned-revision", backend, "low", memory, True),
        ),
        GenerationParameters(512, 512, 20, 42),
        BenchmarkMeasurement(True, 1000, "e" * 64, 123),
    )


def test_v2_binds_complete_resource_set_and_configuration():
    m = manifest()
    raw = json.loads(m.canonical_json())
    assert raw["schema_version"] == 2
    assert raw["engine"]["resource_set"]["model_family"] == "sd15"
    assert raw["engine"]["execution"]["backend"] == "CPU"
    assert m.resource_set_sha256 == resources().sha256()
    assert m.manifest_sha256() == hashlib.sha256(m.canonical_json().encode()).hexdigest()


def test_backend_or_memory_mode_changes_manifest_identity():
    assert manifest("CPU").manifest_sha256() != manifest("OpenCL").manifest_sha256()
    assert manifest("CPU", "low").manifest_sha256() != manifest("CPU", "normal").manifest_sha256()


def test_success_without_validated_artifact_fails_closed():
    with pytest.raises(ValueError):
        DeviceBenchmarkManifestV2(
            DeviceIdentity("android", "16", "arm64-v8a"),
            DiffusionEngineIdentity("mnn-diffusion", "3.x", resources(), DiffusionExecutionConfig("rev", "CPU")),
            GenerationParameters(512, 512, 20, 1),
            BenchmarkMeasurement(True, 100),
        )
