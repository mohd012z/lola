import json
import tempfile
import unittest
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
from registration_journal import Journal, status_target, ORIGIN, PATH

BODY = b'{"label":"fixture","agents":[{"ref":"one"}]}'
TARGET = ORIGIN + PATH + 'batch-1/'

class JournalTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / 'journal.db'
        self.j = Journal(self.path)
    def tearDown(self):
        self.j.close()
        self.tmp.cleanup()
    def test_default_dry_run(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_: self.fail('network'))[1], ('PREPARED', None))
    def test_accepted(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_:(202, {'status_url':TARGET}), True)[1], ('ACCEPTED',TARGET))
    def test_duplicate(self):
        self.j.submit_once(BODY, lambda *_:(202, {'status_url':TARGET}), True)
        calls=[]
        key,state=self.j.submit_once(BODY, lambda *args: calls.append(args), True)
        self.assertEqual(calls,[]); self.assertEqual(state,('ACCEPTED',TARGET))
    def test_timeout(self):
        def timeout(*_): raise TimeoutError()
        key, state = self.j.submit_once(BODY, timeout, True)
        self.assertEqual(state, ('UNKNOWN',None))
        self.j.close(); self.j = Journal(self.path)
        self.assertFalse(self.j.claim(key))
    def test_crash_after_claim(self):
        key = self.j.prepare(BODY); self.assertTrue(self.j.claim(key))
        self.j.close(); self.j = Journal(self.path)
        self.assertFalse(self.j.claim(key)); self.assertEqual(self.j.get(key)[0], 'SUBMITTING')
    def test_untrusted_redirect(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_:(302, {}), True)[1][0], 'UNKNOWN')
    def test_untrusted_status_url(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_:(202, {'status_url':'https://evil.example/batch'}), True)[1][0], 'UNKNOWN')
    def test_rate_limit(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_:(429, {}), True)[1][0], 'UNKNOWN')
    def test_rejected(self):
        self.assertEqual(self.j.submit_once(BODY, lambda *_:(401, {}), True)[1][0], 'REJECTED')
    def test_canonical_digest(self):
        self.assertEqual(self.j.prepare(BODY),self.j.prepare(json.dumps(json.loads(BODY), indent=2, sort_keys=True).encode()))
    def test_count(self):
        with self.assertRaises(ValueError): self.j.prepare(b'{"agents":[]}')
    def test_target(self):
        self.assertEqual(status_target(PATH+'batch-1/'), TARGET)
        for url in ('http://agenticmarket.exchange'+PATH+'batch-1/', TARGET+'?x=1', 'https://agenticmarket.exchange@evil.example'+PATH+'batch-1/',ORIGIN+PATH+'../'):
            with self.assertRaises(ValueError): status_target(url)
    def test_concurrent_claim(self):
        key=self.j.prepare(BODY)
        def claim(_):
            j=Journal(self.path)
            try: return j.claim(key)
            finally: j.close()
        with ThreadPoolExecutor(max_workers=8) as pool:
            self.assertEqual(sum(pool.map(claim,range(16))),1)

if __name__ == '__main__': unittest.main()
