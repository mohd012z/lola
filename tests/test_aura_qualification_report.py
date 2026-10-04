import json
import unittest

from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters
from lola_aura_device_benchmark_v2 import DeviceBenchmarkManifestV2, DiffusionEngineIdentity, DiffusionExecutionConfig
from lola_aura_diffusion_resources import DiffusionResource, DiffusionResourceSet
from lola_aura_qualification_report import build_qualification_report, qualification_report_json


def valid_manifest():
    resources = DiffusionResourceSet("sd15", (DiffusionResource("unet.mnn", "a" * 64, 10),))
    return DeviceBenchmarkManifestV2(
        device=DeviceIdentity("android", "test", "arm64-v8a", "device"),
        engine=DiffusionEngineIdentity(
            "aura-mnn-cpu", "MNN-test", resources,
            DiffusionExecutionConfig("rev", "CPU", "fp32", "balanced", True),
        ),
        parameters=GenerationParameters(512, 512, 20, 7),
        measurement=BenchmarkMeasurement(
            success=True, elapsed_ms=100, artifact_sha256="b" * 64,
            artifact_bytes=128, available_ram_mb_before=2048,
            available_ram_mb_after=1024, diagnostic="validated_artifact",
        ),
    )


class AuraQualificationReportTests(unittest.TestCase):
    def test_report_is_bound_to_evidence(self):
        manifest = valid_manifest()
        report = build_qualification_report(manifest)
        self.assertEqual(report["status"], "QUALIFIED")
        self.assertTrue(report["qualified"])
        self.assertEqual(report["manifest_sha256"], manifest.manifest_sha256())
        self.assertEqual(report["resource_set_sha256"], manifest.resource_set_sha256)

    def test_report_json_is_deterministic_and_parseable(self):
        manifest = valid_manifest()
        first = qualification_report_json(manifest)
        second = qualification_report_json(manifest)
        self.assertEqual(first, second)
        parsed = json.loads(first)
        self.assertEqual(parsed["schema_version"], 1)
        self.assertEqual(parsed["reasons"], [])


if __name__ == "__main__":
    unittest.main()
