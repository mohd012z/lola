import tempfile
import unittest
from pathlib import Path
import struct

from lola_aura_mnn_bridge import BridgeResult
from lola_aura_validated_execution import ValidatedGenerationRequest, execute_validated_generation


class FakeBridge:
    def __init__(self, result, payload=b""):
        self.result = result
        self.payload = payload

    def generate(self, request, output_path):
        if self.payload:
            Path(output_path).write_bytes(self.payload)
        return self.result


def png_fixture(width=512, height=512):
    # The production validator rejects trivially small artifacts before decode.
    # Keep this fixture large enough to exercise the later validation gates.
    header = b"\x89PNG\r\n\x1a\n" + struct.pack(">I", 13) + b"IHDR" + struct.pack(">II", width, height)
    return header + (b"\x00" * 64)


class AuraValidatedExecutionTests(unittest.TestCase):
    def setUp(self):
        self.request = ValidatedGenerationRequest("test prompt", "/model", 512, 512, 20, 7)

    def run_case(self, bridge, probe=None):
        with tempfile.TemporaryDirectory() as tmp:
            kwargs = {} if probe is None else {"image_probe": probe}
            return execute_validated_generation(bridge, self.request, Path(tmp) / "out.png", **kwargs)

    def test_transport_failure_never_promotes_artifact(self):
        result = self.run_case(FakeBridge(BridgeResult(False, "x", 9, "jni_native_exit_-1")))
        self.assertFalse(result[0])
        self.assertEqual(result[1], "")

    def test_success_without_file_fails_closed(self):
        result = self.run_case(FakeBridge(BridgeResult(True, "x", 9, "jni_native_exit_0")))
        self.assertEqual(result[3], "artifact_missing")

    def test_trivially_small_artifact_fails_before_decode(self):
        bridge = FakeBridge(BridgeResult(True, "x", 9, "jni_native_exit_0"), b"tiny")
        result = self.run_case(bridge)
        self.assertEqual(result[3], "artifact_too_small")

    def test_wrong_dimensions_fail_closed(self):
        bridge = FakeBridge(BridgeResult(True, "x", 9, "jni_native_exit_0"), png_fixture(256, 256))
        result = self.run_case(bridge)
        self.assertEqual(result[3], "artifact_dimension_mismatch")

    def test_valid_png_is_promoted(self):
        bridge = FakeBridge(BridgeResult(True, "x", 9, "jni_native_exit_0"), png_fixture())
        result = self.run_case(bridge)
        self.assertTrue(result[0])
        self.assertTrue(result[1].endswith("out.png"))
        self.assertEqual(result[2], 9)
        self.assertEqual(result[3], "validated_artifact")

    def test_probe_failure_fails_closed(self):
        bridge = FakeBridge(BridgeResult(True, "x", 9, "jni_native_exit_0"), png_fixture())
        result = self.run_case(bridge, lambda _: (_ for _ in ()).throw(ValueError("bad")))
        self.assertEqual(result[3], "artifact_decode_failed")


if __name__ == "__main__":
    unittest.main()
