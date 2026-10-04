"""Compatibility guard: schema v1 remains importable while Android runner moves to v2."""
from lola_aura_device_benchmark import (
    BenchmarkMeasurement, DeviceBenchmarkManifest, DeviceIdentity,
    EngineIdentity, GenerationParameters,
)


def test_v1_manifest_remains_constructible_and_hashable():
    manifest = DeviceBenchmarkManifest(
        device=DeviceIdentity("android", "16", "arm64-v8a", "legacy-device"),
        engine=EngineIdentity("legacy-engine", "legacy-runtime", "CPU", "legacy-model", "a" * 64, 1),
        parameters=GenerationParameters(256, 256, 1, 1),
        measurement=BenchmarkMeasurement(True, 1, "b" * 64, 1),
    )
    assert manifest.schema_version == 1
    assert len(manifest.manifest_sha256()) == 64
