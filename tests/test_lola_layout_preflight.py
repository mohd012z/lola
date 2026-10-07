from lola_artifact_ir import CreatorEngine
from lola_layout_preflight import preflight,split_long_text

def make(text):
    return CreatorEngine().create("x","report",generated_blocks=[("body",text,0.5)])

def test_pptx_crowding_and_overflow_are_distinct():
    assert preflight(make("x"*1000),"pptx").risks[0].code=="SLIDE_CROWDING_RISK"
    r=preflight(make("x"*2000),"pptx")
    assert not r.green and r.risks[0].code=="SLIDE_OVERFLOW_RISK"

def test_pdf_single_page_overflow_fails_closed():
    assert not preflight(make("x"*4000),"pdf").green

def test_small_content_is_green():
    for target in ("pptx","docx","xlsx","pdf","html"):
        assert preflight(make("short"),target).green

def test_split_is_loss_bounded_and_respects_limit():
    chunks=split_long_text("alpha beta gamma delta",10)
    assert all(len(x)<=10 for x in chunks)
    assert " ".join(chunks)=="alpha beta gamma delta"

def test_unknown_target_is_error():
    assert not preflight(make("x"),"bin").green
