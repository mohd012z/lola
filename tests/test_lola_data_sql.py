import unittest

from lola_data_sql import ColumnSpec, analyze_csv_sql


SCHEMA = (ColumnSpec("team", "TEXT", False), ColumnSpec("qty", "INTEGER"))


class SqlDataTests(unittest.TestCase):
    def test_grouped_aggregate(self):
        result = analyze_csv_sql(b"team,qty\na,2\na,4\nb,\n", SCHEMA, group_by="team", measure="qty")
        self.assertEqual(result["rows"], 3)
        self.assertEqual(result["groups"][0]["mean"], 3)
        self.assertEqual(result["groups"][1]["numeric_count"], 0)

    def test_reject_header_mismatch(self):
        with self.assertRaises(ValueError):
            analyze_csv_sql(b"qty,team\n1,a\n", SCHEMA, group_by="team", measure="qty")

    def test_reject_injection_identifier(self):
        with self.assertRaises(ValueError):
            ColumnSpec('x";DROP TABLE data;--', "TEXT")

    def test_reject_nonfinite(self):
        schema = (ColumnSpec("team", "TEXT"), ColumnSpec("qty", "REAL"))
        with self.assertRaises(ValueError):
            analyze_csv_sql(b"team,qty\na,nan\n", schema, group_by="team", measure="qty")

    def test_reject_bad_row(self):
        with self.assertRaises(ValueError):
            analyze_csv_sql(b"team,qty\na\n", SCHEMA, group_by="team", measure="qty")

    def test_reject_row_limit(self):
        with self.assertRaises(ValueError):
            analyze_csv_sql(b"team,qty\na,1\nb,2\n", SCHEMA, group_by="team", measure="qty", max_rows=1)


if __name__ == "__main__":
    unittest.main()
