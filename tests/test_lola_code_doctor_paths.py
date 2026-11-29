"""Regression tests for Code Doctor's nested source-path handling."""
import shutil
import tempfile
import unittest
from pathlib import Path

import lola_code_doctor as doctor


class NestedSyntaxCheckPaths(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(dir=Path.cwd())
        self.root = Path(self.tmp.name).relative_to(Path.cwd())
        (self.root / 'nested').mkdir()

    def tearDown(self):
        self.tmp.cleanup()

    def check_file(self, filename, source, expected_ok):
        path = self.root / 'nested' / filename
        path.write_text(source, encoding='utf-8')
        result = doctor.inspect(path)
        self.assertEqual(result['failed_checks'], 0 if expected_ok else 1, result)
        self.assertEqual(result['checks'][0]['ok'], expected_ok, result)
        self.assertNotIn('No such file or directory', result['checks'][0].get('stderr', ''))
        self.assertNotIn('MODULE_NOT_FOUND', result['checks'][0].get('stderr', ''))

    @unittest.skipUnless(shutil.which('node'), 'Node.js unavailable')
    def test_valid_nested_javascript(self):
        self.check_file('valid.js', 'const answer = 42;\n', True)

    @unittest.skipUnless(shutil.which('node'), 'Node.js unavailable')
    def test_invalid_nested_javascript_still_fails(self):
        self.check_file('invalid.js', 'const = ;\n', False)

    @unittest.skipUnless(shutil.which('bash'), 'Bash unavailable')
    def test_valid_nested_shell(self):
        self.check_file('valid.sh', '#!/usr/bin/env bash\necho ok\n', True)

    @unittest.skipUnless(shutil.which('bash'), 'Bash unavailable')
    def test_invalid_nested_shell_still_fails(self):
        self.check_file('invalid.sh', '#!/usr/bin/env bash\nif then\n', False)


if __name__ == '__main__':
    unittest.main()
