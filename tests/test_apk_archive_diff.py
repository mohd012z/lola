import tempfile
import unittest
import zipfile
from pathlib import Path
from lola_apk_archive_diff import compare, inventory

class ApkArchiveDiffTests(unittest.TestCase):
    def test_added_removed_modified(self):
        with tempfile.TemporaryDirectory() as d:
            a, b = Path(d)/"a.apk", Path(d)/"b.apk"
            with zipfile.ZipFile(a,"w") as z:
                z.writestr("classes.dex", "old")
                z.writestr("old.txt", "old")
                z.writestr("same.txt", "same")
            with zipfile.ZipFile(b,"w") as z:
                z.writestr("classes.dex", "new")
                z.writestr("new.txt", "new")
                z.writestr("same.txt", "same")
            r = compare(a,b)
            self.assertEqual(r["added"], ["new.txt"])
            self.assertEqual(r["removed"], ["old.txt"])
            self.assertEqual(r["modified"], ["classes.dex"])
            self.assertEqual(r["unchanged_count"], 1)

    def test_rejects_traversal(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"unsafe.apk"
            with zipfile.ZipFile(p,"w") as z:
                z.writestr("../outside", "bad")
            with self.assertRaises(ValueError):
                inventory(p)

if __name__ == "__main__":
    unittest.main()
