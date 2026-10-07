import pytest
from lola_artifact_ir import *
from lola_artifact_html import render_html

def ev():
    return EvidenceRef("node-7","manual.pdf","page:4")

def test_creator_preserves_three_truth_classes():
    a=CreatorEngine().create("CEET report","report",
        source_blocks=[("Finding","Pump P1 failed",ev())],
        derived_blocks=[("Analysis","Repeated failure",[ev()],0.8)],
        generated_blocks=[("Proposal","Inspect connector",0.6)])
    assert [b.origin for b in a.blocks]==[Origin.SOURCE,Origin.DERIVED,Origin.GENERATED]
    assert a.blocks[0].evidence and a.blocks[1].evidence
    assert not a.blocks[2].evidence

def test_source_without_evidence_fails_closed():
    b=ArtifactBlock("x","text","claim",Origin.SOURCE,[])
    with pytest.raises(ValueError): b.validate()

def test_generated_cannot_masquerade_as_source_backed():
    b=ArtifactBlock("x","text","new idea",Origin.GENERATED,[ev()])
    with pytest.raises(ValueError): b.validate()

def test_html_exposes_origin_and_evidence_and_escapes():
    a=CreatorEngine().create("<CEET>","report",
        source_blocks=[("Finding","<script>x</script>",ev())],
        generated_blocks=[("Proposal","Check & verify",0.5)])
    html=render_html(a)
    assert "&lt;script&gt;" in html and "<script>" not in html
    assert 'data-origin="SOURCE"' in html and 'data-origin="GENERATED"' in html
    assert "manual.pdf" in html and "node-7" in html

def test_artifact_ids_are_deterministic_for_same_order():
    c=CreatorEngine()
    a=c.create("x","r",generated_blocks=[("note","same",0.5)])
    b=c.create("x","r",generated_blocks=[("note","same",0.5)])
    assert a.blocks[0].id==b.blocks[0].id

def test_confidence_out_of_range_fails():
    with pytest.raises(ValueError):
        CreatorEngine().create("x","r",generated_blocks=[("note","x",1.1)])
