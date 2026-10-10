import tempfile
import unittest
from pathlib import Path
from lola_smali_structure import summarize_text, summarize_tree

SAMPLE = """.class public Lcom/example/Demo;
.super Ljava/lang/Object;
.method public static name(Z)Ljava/lang/String;
    .locals 1
    if-eqz p0, :cond_0
    invoke-static {p0}, Lcom/example/Util;->log(Z)V
    :cond_0
    return-object v0
.end method
"""

class SmaliStructureTests(unittest.TestCase):
    def test_method_and_control_flow(self):
        report = summarize_text(SAMPLE)
        self.assertEqual(report["classes"], ["Lcom/example/Demo;"])
        self.assertEqual(len(report["methods"]), 1)
        self.assertEqual(report["methods"][0]["register_count"], 1)
        self.assertEqual(report["invoke_opcodes"]["invoke-static"], 1)
        self.assertEqual(report["branch_opcodes"]["if-eqz"], 1)

    def test_multidex_smali_directories(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            for folder in ("smali", "smali_classes2"):
                p = root / folder / "com" / "example" / "Demo.smali"
                p.parent.mkdir(parents=True)
                p.write_text(SAMPLE, encoding="utf-8")
            report = summarize_tree(root)
            self.assertEqual(report["totals"], {"files": 2, "methods": 2, "classes": 2})

if __name__ == "__main__":
    unittest.main()
