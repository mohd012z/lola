import unittest
from scripts.validate_actions_history import validate


def page(total, *ids):
    return {"total_count": total, "workflow_runs": [{"id": i} for i in ids]}


class ActionsHistoryTests(unittest.TestCase):
    def test_complete(self):
        self.assertEqual(validate([page(3, 1, 2), page(3, 3)]), 3)

    def test_empty_repository(self):
        self.assertEqual(validate([page(0)]), 0)

    def test_missing_pages(self):
        for value in ([], None, {}):
            with self.subTest(value=value), self.assertRaises(ValueError):
                validate(value)

    def test_truncated_history(self):
        with self.assertRaises(ValueError):
            validate([page(3, 1, 2)])

    def test_count_drift(self):
        with self.assertRaises(ValueError):
            validate([page(2, 1), page(3, 2)])

    def test_duplicate(self):
        with self.assertRaises(ValueError):
            validate([page(2, 1), page(2, 1)])

    def test_malformed_page(self):
        for value in (None, {"total_count": 1}, {"total_count": True, "workflow_runs": []}, page(-1)):
            with self.subTest(value=value), self.assertRaises(ValueError):
                validate([value])

    def test_invalid_id(self):
        for value in (0, -1, True, "1", None):
            with self.subTest(value=value), self.assertRaises(ValueError):
                validate([page(1, value)])

    def test_excess_rows(self):
        with self.assertRaises(ValueError):
            validate([page(1, 1, 2)])


if __name__ == "__main__":
    unittest.main()
