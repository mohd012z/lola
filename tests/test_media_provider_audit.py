import unittest
from tools.media_provider_audit import assess, audit

class MediaProviderAuditTests(unittest.TestCase):
    def test_licensed_media(self):
        item={"name":"Sample","category":"documentary","rights":"licensed","format":"hls","url":"https://example.org/film.m3u8"}
        self.assertTrue(assess(item)["approved"])
    def test_excludes_nollywood(self):
        item={"category":"Nollywood","rights":"licensed","format":"mp4","url":"https://example.org/a.mp4"}
        self.assertIn("content_excluded", assess(item)["reasons"])
    def test_rejects_unverified_rights(self):
        item={"category":"movies","rights":"unknown","format":"mp4","url":"https://example.org/a.mp4"}
        self.assertIn("rights_not_verified", assess(item)["reasons"])
    def test_rejects_local_endpoint(self):
        item={"category":"movies","rights":"licensed","format":"mp4","url":"https://127.0.0.1/movie.mp4"}
        self.assertIn("non_public_destination", assess(item)["reasons"])
    def test_rejects_adult(self):
        item={"category":"movies","adult":True,"rights":"licensed","format":"mp4","url":"https://example.org/a.mp4"}
        self.assertFalse(assess(item)["approved"])
    def test_summary(self):
        self.assertEqual(audit([])["total"],0)

if __name__ == "__main__":
    unittest.main()
