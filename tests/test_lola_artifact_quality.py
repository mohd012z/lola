import pytest
from lola_artifact_ir import CreatorEngine,EvidenceRef
from lola_artifact_renderers import render_artifact
from lola_artifact_quality import inspect_quality

def artifact():
    return CreatorEngine().create("QA","report",
      source_blocks=[("Fact","verified",EvidenceRef("n","src","p1"))],
      generated_blocks=[("Proposal","review",0.5)])

@pytest.mark.parametrize("ext,module,proof",[
 ("docx","docx","docx-readable"),("xlsx","openpyxl","xlsx-readable"),
 ("pptx","pptx","pptx-readable"),("pdf","fitz","pdf-readable")])
def test_native_outputs_are_reopenable(tmp_path,ext,module,proof):
    pytest.importorskip(module);p=tmp_path/f"a.{ext}";render_artifact(artifact(),p)
    q=inspect_quality(p)
    assert q.green and proof in q.proven
    assert q.unproven

def test_html_truthfully_marks_layout_unproven(tmp_path):
    p=tmp_path/"a.html";render_artifact(artifact(),p);q=inspect_quality(p)
    assert q.green and "responsive-overflow" in q.unproven

def test_missing_output_fails_closed(tmp_path):
    q=inspect_quality(tmp_path/"missing.pdf")
    assert not q.green and q.findings[0].code=="MISSING_OR_EMPTY"
