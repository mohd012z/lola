"""Contract and adversarial tests for LOLA deterministic data summary."""
import json
import unittest

from lola_aura_provider import ProviderRequest
from lola_data_science import CsvSummaryProvider, summarize_csv


class DataScienceTests(unittest.TestCase):
    def test_summary(self):
        result = summarize_csv(b"part,qty\na,2\nb,4\nc,\n")
        self.assertEqual(result.rows, 3)
        self.assertEqual(result.missing["qty"], 1)
        self.assertEqual(result.numeric["qty"]["mean"], 3)
        self.assertNotIn("part", result.numeric)

    def test_duplicate_headers_rejected(self):
        with self.assertRaises(ValueError):
            summarize_csv(b"a,a\n1,2\n")

    def test_bad_row_rejected(self):
        with self.assertRaises(ValueError):
            summarize_csv(b"a,b\n1\n")

    def test_nonfinite_not_numeric(self):
        result = summarize_csv(b"x\nNaN\n")
        self.assertNotIn("x", result.numeric)

    def test_limits(self):
        with self.assertRaises(ValueError):
            summarize_csv(b"x\n1\n2\n", max_rows=1)

    def test_provider(self):
        provider = CsvSummaryProvider({"fixture": b"v\n1\n3\n"})
        request = ProviderRequest(job_id="1", capability="data.csv.summarize",
                                  goal="summarize", references=("fixture",))
        result = provider.execute(request)
        self.assertEqual(result.media_type, "application/json")
        self.assertEqual(json.loads(result.payload)["numeric"]["v"]["mean"], 2)
        self.assertFalse(result.diagnostics["mock"])

    def test_unknown_source_rejected(self):
        provider = CsvSummaryProvider({})
        request = ProviderRequest(job_id="1", capability="data.csv.summarize",
                                  goal="summarize", references=("unknown",))
        with self.assertRaises(ValueError):
            provider.execute(request)


if __name__ == "__main__":
    unittest.main()
