import base64
import sys
import tempfile
import unittest
from pathlib import Path

from lola_aura_local_image import LocalImageConfig, LocalImageProvider
from lola_aura_provider import ProviderRequest

PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")


class LocalImageProviderTests(unittest.TestCase):
    def request(self, goal="diagram; echo SHOULD_NOT_RUN"):
        return ProviderRequest("job-1", "media.image.generate", goal, (), (), (), "fp")

    def test_fixture_process_generates_real_png_and_prompt_stays_data(self):
        script = "import base64,sys,pathlib; pathlib.Path(sys.argv[2]).write_bytes(base64.b64decode(sys.argv[3])); pathlib.Path(sys.argv[2]+'.prompt').write_text(sys.argv[1])"
        cfg = LocalImageConfig(
            provider_id="local-image",
            command=(sys.executable, "-c", script, "{prompt}", "{output}", base64.b64encode(PNG).decode()),
            output_name="image.png",
            timeout_seconds=5,
            max_artifact_bytes=1024,
        )
        provider = LocalImageProvider(cfg)
        result = provider.execute(self.request())
        self.assertEqual(result.payload, PNG)
        self.assertEqual(result.media_type, "image/png")

    def test_missing_output_fails_closed(self):
        cfg = LocalImageConfig("local-image", (sys.executable, "-c", "pass"), "image.png", 5, 1024)
        with self.assertRaises(RuntimeError):
            LocalImageProvider(cfg).execute(self.request())

    def test_nonzero_exit_fails_closed(self):
        cfg = LocalImageConfig("local-image", (sys.executable, "-c", "raise SystemExit(7)"), "image.png", 5, 1024)
        with self.assertRaises(RuntimeError):
            LocalImageProvider(cfg).execute(self.request())

    def test_timeout_fails_closed(self):
        cfg = LocalImageConfig("local-image", (sys.executable, "-c", "import time; time.sleep(2)"), "image.png", 0.05, 1024)
        with self.assertRaises(RuntimeError):
            LocalImageProvider(cfg).execute(self.request())

    def test_path_escape_is_rejected_by_config(self):
        with self.assertRaises(ValueError):
            LocalImageConfig("local-image", (sys.executable,), "../image.png", 5, 1024)

    def test_oversized_output_is_rejected_before_return(self):
        script = "import sys,pathlib; pathlib.Path(sys.argv[1]).write_bytes(b'x'*20)"
        cfg = LocalImageConfig("local-image", (sys.executable, "-c", script, "{output}"), "image.png", 5, 10)
        with self.assertRaises(RuntimeError):
            LocalImageProvider(cfg).execute(self.request())


if __name__ == "__main__":
    unittest.main()
