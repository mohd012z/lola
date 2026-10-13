import tempfile
import threading
import unittest
from pathlib import Path

from lola_session_store import SessionStore


class SessionStoreTests(unittest.TestCase):
    def test_append_and_history_isolation(self):
        with SessionStore() as store:
            a = store.append("a", "user", "hello", provenance="user")
            store.append("b", "assistant", "other", provenance="model")
            self.assertEqual(a.sequence, 1)
            self.assertEqual([e.content for e in store.history("a")], ["hello"])
            self.assertEqual([e.content for e in store.history("b")], ["other"])

    def test_persistence_across_reopen(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "sessions.sqlite"
            with SessionStore(path) as store:
                store.append("s", "tool", "done", provenance="tool:echo", metadata={"ok": True})
            with SessionStore(path) as store:
                self.assertEqual(store.history("s")[0].metadata, {"ok": True})

    def test_invalid_inputs_fail_closed(self):
        with SessionStore() as store:
            with self.assertRaises(ValueError):
                store.append("", "user", "x", provenance="user")
            with self.assertRaises(ValueError):
                store.append("s", "user", "x", provenance="")
            with self.assertRaises(TypeError):
                store.append("s", "user", None, provenance="user")
            with self.assertRaises(ValueError):
                store.history("")

    def test_sequence_is_atomic_under_threads(self):
        with SessionStore() as store:
            errors = []
            def worker(index):
                try:
                    store.append("s", "tool", str(index), provenance="test")
                except Exception as exc:
                    errors.append(exc)
            threads = [threading.Thread(target=worker, args=(i,)) for i in range(20)]
            for thread in threads:
                thread.start()
            for thread in threads:
                thread.join()
            self.assertEqual(errors, [])
            self.assertEqual([e.sequence for e in store.history("s")], list(range(1, 21)))


if __name__ == "__main__":
    unittest.main()
