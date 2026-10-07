from lola_artifact_ir import CreatorEngine,EvidenceRef,Origin
from lola_layout_preflight import preflight
from lola_creator_repair import repair_layout

def test_pptx_repair_turns_overflow_green_without_changing_truth():
    ev=EvidenceRef("n1","manual.pdf","p1")
    a=CreatorEngine().create("x","report",source_blocks=[("Finding","word "*500,ev)])
    assert not preflight(a,"pptx").green
    r=repair_layout(a,"pptx")
    assert r.actions and preflight(r.artifact,"pptx").green
    assert all(b.origin==Origin.SOURCE for b in r.artifact.blocks)
    assert all(b.evidence==[ev] for b in r.artifact.blocks)
    assert "".join(b.content for b in r.artifact.blocks).replace(" ","")==a.blocks[0].content.replace(" ","")

def test_repair_does_not_mutate_input():
    a=CreatorEngine().create("x","report",generated_blocks=[("Body","x "*1000,0.4)])
    before=(a.blocks[0].id,a.blocks[0].content)
    repair_layout(a,"pptx")
    assert (a.blocks[0].id,a.blocks[0].content)==before

def test_small_artifact_requires_no_repair():
    a=CreatorEngine().create("x","report",generated_blocks=[("Body","short",0.4)])
    r=repair_layout(a,"pptx")
    assert not r.actions and len(r.artifact.blocks)==1
