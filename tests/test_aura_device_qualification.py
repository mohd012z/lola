import unittest

from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters
from lola_aura_device_benchmark_v2 import (
    DeviceBenchmarkManifestV2,
    DiffusionEngineIdentity,
    DiffusionExecutionConfig,
)
from lola_aura_device_qualification import DeviceQualificationPolicy, qualify_device_manifest
from lola_aura_diffusion_resources import DiffusionResource, DiffusionResourceSet


def manifest(*, success=True, diagnostic="validated_artifact", backend="CPU", width=512, height=512, elapsed=100, ram_after=1024):
    resources = DiffusionResourceSet("sd15", (DiffusionResource("unet.mnn", "a" * 64, 10),))
    return DeviceBenchmarkManifestV2(
        device=DeviceIdentity("android", "test", "arm64-v8a", "device"),
        engine=DiffusionEngineIdentity(
            "aura-mnn-cpu",
            "MNN-3.6.1-test",
            resources,
            DiffusionExecutionConfig("rev", backend, "fp32", "balanced", True),
        ),
        parameters=GenerationParameters(width, height, 20, 7),
        measurement=BenchmarkMeasurement(
            success=success,
            elapsed_ms=elapsed,
            artifact_sha256=("b" * 64) if success else "",
            artifact_bytes=128 if success else 0,
            available_ram_mb_before=2048,
            available_ram_mb_after=ram_after,
            available_storage_mb_before=4096,
            available_storage_mb_after=4000,
            diagnostic=diagnostic,
        ),
    )


class AuraDeviceQualificationTests(unittest.TestCase):
    def test_valid_cpu_manifest_qualifies(self):
        result = qualify_device_manifest(manifest())
        self.assertTrue(result.qualified)
        self.assertEqual(result.reasons, ())
        self.assertEqual(len(result.manifest_sha256), 64)
        self.assertEqual(len(result.resource_set_sha256), 64)

    def test_generation_failure_fails_closed(self):
        result = qualify_device_manifest(manifest(success=False, diagnostic="jni_native_exit_-1"))
        self.assertFalse(result.qualified)
        self.assertIn("generation_failed", result.reasons)

    def test_unvalidated_artifact_is_rejected(self):
        result = qualify_device_manifest(manifest(diagnostic="jni_native_exit_0"))
        self.assertIn("artifact_not_independently_validated", result.reasons)

    def test_opencl_cannot_enter_cpu_qualification(self):
        result = qualify_device_manifest(manifest(backend="OPENCL"))
        self.assertIn("backend_not_qualified", result.reasons)

    def test_unqualified_dimensions_are_rejected(self):
        result = qualify_device_manifest(manifest(width=768))
        self.assertIn("dimensions_not_qualified", result.reasons)

    def test_optional_budgets_fail_closed(self):
        policy = DeviceQualificationPolicy(max_elapsed_ms=50, min_available_ram_mb_after=1536)
        result = qualify_device_manifest(manifest(elapsed=100, ram_after=1024), policy)
        self.assertIn("latency_budget_exceeded", result.reasons)
        self.assertIn("available_ram_budget_not_met", result.reasons)

    def test_missing_ram_measurement_fails_when_budget_enabled(self):
        policy = DeviceQualificationPolicy(min_available_ram_mb_after=512)
        result = qualify_device_manifest(manifest(ram_after=None), policy)
        self.assertIn("available_ram_budget_not_met", result.reasons)


if __name__ == "__main__":
    unittest.main()
