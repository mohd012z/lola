import os
import tempfile
import unittest

from lola_v2_store import V2Store, VersionConflict


class V2StoreTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db = os.path.join(self.tmp.name, "lola-v2.db")

    def tearDown(self):
        self.tmp.cleanup()

    def test_migrate_is_idempotent_and_persists_after_reopen(self):
        store = V2Store(self.db)
        store.migrate()
        store.migrate()
        store.put_session("s1", {"workspace_id": "w1", "state": "active"}, expected_version=0)
        store.close()
        reopened = V2Store(self.db)
        reopened.migrate()
        record = reopened.get_session("s1")
        self.assertEqual(record["payload"]["workspace_id"], "w1")
        self.assertEqual(record["version"], 1)
        reopened.close()

    def test_transaction_rolls_back(self):
        store = V2Store(self.db)
        store.migrate()
        with self.assertRaises(RuntimeError):
            with store.transaction():
                store.execute("INSERT INTO workspaces(id, root, generation) VALUES(?,?,?)", ("w1", "/tmp/x", 0))
                raise RuntimeError("boom")
        self.assertIsNone(store.query_one("SELECT id FROM workspaces WHERE id=?", ("w1",)))
        store.close()

    def test_version_conflict_is_rejected(self):
        store = V2Store(self.db)
        store.migrate()
        store.put_session("s1", {"state": "one"}, expected_version=0)
        with self.assertRaises(VersionConflict):
            store.put_session("s1", {"state": "two"}, expected_version=0)
        store.close()

    def test_fts_search_or_fallback(self):
        store = V2Store(self.db)
        store.migrate()
        store.index_chunk("w1", "f1", 0, "hydraulic pump pressure low", "digest")
        hits = store.search_chunks("w1", "hydraulic pump", 5)
        self.assertEqual(len(hits), 1)
        self.assertIn("pressure", hits[0]["content"])
        store.close()


if __name__ == "__main__":
    unittest.main()
