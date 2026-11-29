"""Static contract for the actual Android APK verification step."""
from pathlib import Path
import unittest


class AndroidApkGateTest(unittest.TestCase):
    def test_apk_verification_fails_closed_and_checks_signature(self):
        workflow = (Path(__file__).resolve().parents[1] / '.github/workflows/android-build.yml').read_text()
        self.assertIn('      - name: Verify APK (manifest, signature, alignment, checksum)', workflow)
        step = workflow.split('      - name: Verify APK (manifest, signature, alignment, checksum)', 1)[1]
        step = step.split('      - name: Upload APK artifact', 1)[0]
        for required in (
            'set -euo pipefail',
            'test -s "$APK"',
            'aapt2" dump badging "$APK"',
            'grep -q "^package: name=',
            'grep -q "^sdkVersion:',
            'grep -q "^targetSdkVersion:',
            'apksigner" verify --verbose --print-certs "$APK"',
            'zipalign" -c 4 "$APK"',
            'sha256sum "$APK"',
        ):
            self.assertIn(required, step)
        self.assertNotIn('|| true', step)


if __name__ == '__main__':
    unittest.main()
