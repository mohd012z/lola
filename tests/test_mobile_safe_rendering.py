"""Static mobile UI regression checks; no Android or network needed."""
import unittest
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1] / "lola_mobile.py"

class MobileRenderingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = SOURCE.read_text(encoding="utf-8")

    def test_target_metadata_is_text(self):
        body = self.source.split("async function refreshTargets(){", 1)[1].split("async function loadTargetRecord", 1)[0]
        self.assertNotIn("d.innerHTML", body)
        self.assertIn("heading.textContent=x.name", body)
        self.assertIn("d.onclick=()=>loadTargetRecord(x.id)", body)

    def test_model_metadata_is_text(self):
        body = self.source.split("async function refreshModels(){", 1)[1].split("function currentGgufFile", 1)[0]
        self.assertNotIn("d.innerHTML", body)
        self.assertIn("ident.textContent=m.id", body)
        self.assertIn("d.appendChild(del);root.appendChild(d)", body)

if __name__ == "__main__":
    unittest.main()
