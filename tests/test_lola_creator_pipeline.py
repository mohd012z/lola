import pytest
from lola_artifact_ir import CreatorEngine,EvidenceRef
from lola_creator_pipeline import create_verified

def small():
    return CreatorEngine().create("Verified","report",
      source_blocks=[("Fact","P1 active",EvidenceRef("n1","manual.pdf","p1"))],
      generated_blocks=[("Proposal","Review connector",0.5)])

def test_html_pipeline_is_green_and_auditable(tmp_path):
    r=create_verified(small(),tmp_path/"r.html")
    assert r.green and r.output.endswith(".html")
    assert r.preflight_before.green and r.preflight_after.green
    assert "responsive-overflow" in r.quality.unproven

def test_pipeline_repairs_pptx_overflow_before_render(tmp_path):
    pytest.importorskip("pptx")
    a=CreatorEngine().create("Long","report",generated_blocks=[("Body","word "*600,0.5)])
    r=create_verified(a,tmp_path/"r.pptx")
    assert not r.preflight_before.green
    assert r.repairs and r.preflight_after.green and r.green
    assert len(r.artifact.blocks)>1

def test_no_auto_repair_fails_closed(tmp_path):
    pytest.importorskip("pptx")
    a=CreatorEngine().create("Long","report",generated_blocks=[("Body","word "*600,0.5)])
    with pytest.raises(ValueError,match="remains unsafe"):
        create_verified(a,tmp_path/"r.pptx",auto_repair=False)

def test_invalid_artifact_never_renders(tmp_path):
    from lola_artifact_ir import ArtifactIR,ArtifactBlock,Origin
    a=ArtifactIR("x","r",[ArtifactBlock("x","fact","claim",Origin.SOURCE,[])])
    with pytest.raises(ValueError):
        create_verified(a,tmp_path/"bad.html")
    assert not (tmp_path/"bad.html").exists()
