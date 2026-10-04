import json
import unittest

from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters
from lola_aura_device_benchmark_v2 import DeviceBenchmarkManifestV2, DiffusionEngineIdentity, DiffusionExecutionConfig
from lola_aura_device_evidence_ingest import ingest_device_evidence, parse_submitted_report
from lola_aura_diffusion_resources import DiffusionResource, DiffusionResourceSet
from lola_aura_qualification_report import build_qualification_report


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


class AuraDeviceEvidenceIngestTests(unittest.TestCase):
    def test_matching_evidence_is_accepted_and_recomputed(self):
        manifest = valid_manifest()
        submitted = build_qualification_report(manifest)
        result = ingest_device_evidence(manifest, submitted)
        self.assertTrue(result.accepted)
        self.assertEqual(result.reasons, ())
        self.assertEqual(result.qualification_report["status"], "QUALIFIED")

    def test_manifest_hash_tamper_is_rejected(self):
        manifest = valid_manifest()
        submitted = build_qualification_report(manifest)
        submitted["manifest_sha256"] = "0" * 64
        result = ingest_device_evidence(manifest, submitted)
        self.assertFalse(result.accepted)
        self.assertIn("manifest_hash_mismatch", result.reasons)
        self.assertIsNone(result.qualification_report)

    def test_resource_hash_tamper_is_rejected(self):
        manifest = valid_manifest()
        submitted = build_qualification_report(manifest)
        submitted["resource_set_sha256"] = "0" * 64
        result = ingest_device_evidence(manifest, submitted)
        self.assertIn("resource_set_hash_mismatch", result.reasons)

    def test_submitted_qualified_status_is_not_trusted(self):
        manifest = valid_manifest()
        manifest = DeviceBenchmarkManifestV2(
            device=manifest.device, engine=manifest.engine, parameters=manifest.parameters,
            measurement=BenchmarkMeasurement(
                success=False, elapsed_ms=100, artifact_sha256="", artifact_bytes=0,
                available_ram_mb_before=2048, available_ram_mb_after=1024,
                diagnostic="jni_native_exit_-1",
            ),
        )
        submitted = build_qualification_report(manifest)
        submitted["status"] = "QUALIFIED"
        result = ingest_device_evidence(manifest, submitted)
        self.assertFalse(result.accepted)
        self.assertIn("submitted_status_mismatch", result.reasons)

    def test_report_parser_rejects_non_object_json(self):
        with self.assertRaisesRegex(ValueError, "qualification_report_must_be_object"):
            parse_submitted_report(json.dumps(["not", "a", "report"]))


if __name__ == "__main__":
    unittest.main()
