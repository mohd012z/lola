import tempfile
import unittest
from pathlib import Path
import struct

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest, AndroidMNNBenchmarkRunner
from lola_aura_device_benchmark import DeviceIdentity
from lola_aura_device_proof import run_device_proof
from lola_aura_mnn_bridge import BridgeResult


class FakeBridge:
    def runtime_identity(self):
        return "MNN-3.6.1-test", "CPU"

    def generate(self, request, output_path):
        header = b"\x89PNG\r\n\x1a\n" + struct.pack(">I", 13) + b"IHDR" + struct.pack(">II", request.width, request.height)
        Path(output_path).write_bytes(header + (b"\x00" * 64))
        return BridgeResult(True, str(output_path), 123, "jni_native_exit_0")


class AuraDeviceProofTests(unittest.TestCase):
    def test_validated_generation_is_bound_to_manifest_parameters(self):
        bridge = FakeBridge()
        runner = AndroidMNNBenchmarkRunner(bridge, lambda: 4096, lambda: 8192)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "model"
            root.mkdir()
            resource = root / "test-resource.mnn"
            resource.write_bytes(b"fixture-model-resource")
            request = AndroidBenchmarkRequest(
                device=DeviceIdentity("test-device", "arm64-v8a", "android-test"),
                engine_id="aura-mnn-cpu",
                resource_root=str(root),
                model_family="sd15",
                required_resources=(resource.name,),
                runtime_revision="test-rev",
                precision="fp32",
                memory_mode="balanced",
                transformer_fuse=True,
                width=512,
                height=512,
                steps=20,
                seed=7,
            )
            manifest = run_device_proof(
                runner,
                request,
                prompt="test prompt",
                output_path=Path(tmp) / "out.png",
            )

        self.assertTrue(manifest.measurement.success)
        self.assertEqual(manifest.measurement.elapsed_ms, 123)
        self.assertEqual(manifest.measurement.diagnostic, "validated_artifact")
        self.assertEqual(manifest.parameters.width, 512)
        self.assertEqual(manifest.parameters.height, 512)
        self.assertEqual(manifest.parameters.steps, 20)
        self.assertEqual(manifest.parameters.seed, 7)
        self.assertTrue(manifest.measurement.artifact_sha256)
        self.assertGreater(manifest.measurement.artifact_bytes, 32)
        self.assertEqual(manifest.engine.execution.backend, "CPU")
        self.assertEqual(len(manifest.engine.resource_set.resources), 1)
        self.assertEqual(manifest.engine.resource_set.resources[0].relative_path, "test-resource.mnn")
        self.assertEqual(manifest.engine.resource_set.resources[0].byte_length, len(b"fixture-model-resource"))
        self.assertTrue(manifest.engine.resource_set.resources[0].sha256)


if __name__ == "__main__":
    unittest.main()
