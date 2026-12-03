import hashlib
import unittest
from prepare_language_corpus import prepare


def row(source, prompt, language='ms', approved=True):
    return dict(source_id=source, license='reviewed-test-fixture', language=language,
                prompt=prompt, answer='Jawapan 中文 العربية 😀', approved=approved)


class CorpusTests(unittest.TestCase):
    def setUp(self):
        sources = [str(i) for i in range(30)]
        self.eval = next(s for s in sources if int(hashlib.sha256(s.encode()).hexdigest(), 16) % 5 == 0)
        self.train = next(s for s in sources if int(hashlib.sha256(s.encode()).hexdigest(), 16) % 5 != 0)
        self.rows = [row(self.eval, 'Soalan'), row(self.train, 'Question', 'en')]

    def test_approval(self):
        out = prepare(self.rows + [row('x', 'private', approved=False), row('y', 'other', approved='true')])
        self.assertEqual(sum(map(len, out.values())), 2)

    def test_unicode(self):
        self.assertIn('中文 العربية 😀', prepare(self.rows)['train'][0]['messages'][1]['content'])

    def test_source_isolation(self):
        out = prepare(self.rows + [row(self.eval, '另一问题', 'zh')])
        self.assertEqual(len(out['eval']), 2)
        self.assertFalse({r['source_id'] for r in out['train']} & {r['source_id'] for r in out['eval']})

    def test_duplicate(self):
        with self.assertRaises(ValueError):
            prepare(self.rows + [row('different', '  question  ')])

    def test_invalid_language(self):
        with self.assertRaises(ValueError):
            prepare(self.rows + [row('x', 'different', 'unknown')])

    def test_no_eval(self):
        with self.assertRaises(ValueError):
            prepare([self.rows[1]])

    def test_required_metadata(self):
        bad = row('x', 'another'); del bad['license']
        with self.assertRaises(ValueError):
            prepare(self.rows + [bad])


if __name__ == '__main__':
    unittest.main()
