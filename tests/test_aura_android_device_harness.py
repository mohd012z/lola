import struct
import tempfile
import unittest
from pathlib import Path

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest
from lola_aura_android_device_harness import run_android_device_qualification
from lola_aura_device_benchmark import DeviceIdentity
from lola_aura_device_challenge import issue_device_challenge


class FakeNative:
    def generate_image(self, *, prompt, model_path, output_path, width, height, steps, seed):
        header = b"\x89PNG\r\n\x1a\n" + struct.pack(">I", 13) + b"IHDR" + struct.pack(">II", width, height)
        Path(output_path).write_bytes(header + b"\x00" * 64)
        return 0

    def runtime_version(self):
        return "MNN-test"

    def backend_name(self):
        return "CPU"


class AuraAndroidDeviceHarnessTests(unittest.TestCase):
    def test_harness_composes_native_generation_to_final_session(self):
        with tempfile.TemporaryDirectory() as tmp:
            model = Path(tmp) / "unet.mnn"
            model.write_bytes(b"model")
            request = AndroidBenchmarkRequest(
                device=DeviceIdentity("android", "test", "arm64-v8a", "device"),
                engine_id="aura-mnn-cpu", resource_root=tmp, model_family="sd15",
                required_resources=("unet.mnn",), runtime_revision="rev-1",
                precision="fp32", memory_mode="balanced", transformer_fuse=True,
                width=512, height=512, steps=20, seed=7,
            )
            challenge = issue_device_challenge("rev-1", now=1000)
            result = run_android_device_qualification(
                native=FakeNative(), benchmark_request=request, challenge=challenge,
                prompt="test", output_path=Path(tmp) / "out.png",
                available_ram_mb=lambda: 2048, available_storage_mb=lambda: 4096,
                expected_build_revision="rev-1", now=1001,
            )
            self.assertTrue(result.session.accepted)
            self.assertEqual(len(result.manifest_sha256), 64)
            self.assertEqual(len(result.artifact_sha256), 64)

    def test_expired_challenge_stops_before_native_generation(self):
        class MustNotRun(FakeNative):
            def generate_image(self, **kwargs):
                raise AssertionError("native generation must not run")

        challenge = issue_device_challenge("rev-1", ttl_seconds=60, now=1000)
        request = AndroidBenchmarkRequest(
            device=DeviceIdentity("android", "test", "arm64-v8a", "device"),
            engine_id="aura-mnn-cpu", resource_root="/unused", model_family="sd15",
            required_resources=("unused",), runtime_revision="rev-1", precision="fp32",
            memory_mode="balanced", transformer_fuse=True, width=512, height=512, steps=20, seed=7,
        )
        result = run_android_device_qualification(
            native=MustNotRun(), benchmark_request=request, challenge=challenge,
            prompt="test", output_path="/unused/out.png", available_ram_mb=lambda: None,
            available_storage_mb=lambda: None, expected_build_revision="rev-1", now=1061,
        )
        self.assertFalse(result.session.accepted)
        self.assertIn("challenge_expired", result.session.reasons)

    def test_build_revision_mismatch_stops_before_native_generation(self):
        challenge = issue_device_challenge("rev-1", now=1000)
        request = AndroidBenchmarkRequest(
            device=DeviceIdentity("android", "test", "arm64-v8a", "device"),
            engine_id="aura-mnn-cpu", resource_root="/unused", model_family="sd15",
            required_resources=("unused",), runtime_revision="rev-2", precision="fp32",
            memory_mode="balanced", transformer_fuse=True, width=512, height=512, steps=20, seed=7,
        )
        result = run_android_device_qualification(
            native=FakeNative(), benchmark_request=request, challenge=challenge,
            prompt="test", output_path="/unused/out.png", available_ram_mb=lambda: None,
            available_storage_mb=lambda: None, expected_build_revision="rev-1", now=1001,
        )
        self.assertFalse(result.session.accepted)
        self.assertIn("benchmark_build_revision_mismatch", result.session.reasons)


if __name__ == "__main__":
    unittest.main()
