import pytest
from lola_artifact_ir import CreatorEngine
from lola_artifact_renderers import render_pdf

def test_pdf_normal_content_renders_and_reopens(tmp_path):
    fitz=pytest.importorskip("fitz")
    a=CreatorEngine().create("Normal","report",generated_blocks=[("Body","short verified content",0.5)])
    p=tmp_path/"ok.pdf";render_pdf(a,p)
    d=fitz.open(p)
    assert len(d)>=2
    assert "short verified content" in "".join(page.get_text() for page in d)
    d.close()

def test_pdf_renderer_fails_closed_when_actual_textbox_overflows(tmp_path):
    pytest.importorskip("fitz")
    # Direct renderer test intentionally bypasses P30 preflight to prove the
    # renderer itself cannot silently accept impossible content.
    a=CreatorEngine().create("Overflow","report",generated_blocks=[("Body","W\n"*5000,0.5)])
    p=tmp_path/"bad.pdf"
    with pytest.raises(ValueError,match="PDF render overflow"):
        render_pdf(a,p)
    assert not p.exists()
