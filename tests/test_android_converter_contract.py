"""Contract tests for LOLA's optional Android converter adapters.

Run: python -m unittest discover -s tests -p 'test_android_converter_contract.py'
These tests require no proprietary APK or external conversion binary.
"""
import unittest
from unittest.mock import patch
import tempfile
from pathlib import Path
import lola_android_converter as converter


class ConverterContractTests(unittest.TestCase):
    def test_missing_baksmali_is_explicit(self):
        with tempfile.TemporaryDirectory() as d, patch.object(converter, "tools", return_value={"baksmali": None, "smali": None, "jadx": None, "java": None}):
            result = converter.dex_to_smali(Path(d) / "classes.dex", Path(d) / "out")
            self.assertFalse(result["ok"])
            self.assertEqual(result["missing"], "baksmali")
            self.assertNotIn("returncode", result)

    def test_missing_smali_is_explicit(self):
        with tempfile.TemporaryDirectory() as d, patch.object(converter, "tools", return_value={"baksmali": None, "smali": None, "jadx": None, "java": None}):
            result = converter.smali_to_dex(Path(d) / "smali", Path(d) / "classes.dex")
            self.assertFalse(result["ok"])
            self.assertEqual(result["missing"], "smali")

    def test_conversion_matrix_declares_fidelity(self):
        matrix = converter.conversion_matrix()
        self.assertTrue(any(x["from"] == "DEX" and x["to"] == "SMALI" for x in matrix))
        self.assertTrue(all("fidelity" in x for x in matrix))


if __name__ == "__main__":
    unittest.main()
