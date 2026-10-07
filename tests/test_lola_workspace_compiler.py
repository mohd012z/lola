import zipfile
from lola_workspace_compiler import compile_workspace, normalize_entity

def _pptx(path, text):
    slide=f'''<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>{text}</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'''
    with zipfile.ZipFile(path,"w") as z: z.writestr("ppt/slides/slide1.xml",slide)

def test_normalization_is_deterministic_not_fuzzy():
    assert normalize_entity("PLC-5")=="PLC 5"
    assert normalize_entity("PLC_5")=="PLC 5"
    assert normalize_entity("Pump P1")=="PUMP P1"
    assert normalize_entity("Pump P1") != normalize_entity("P1")

def test_workspace_links_exact_entity_across_files(tmp_path):
    a=tmp_path/"a.pptx"; b=tmp_path/"b.pptx"
    _pptx(a,"PLC5 ACTIVE"); _pptx(b,"PLC5 maintenance")
    ws=compile_workspace([a,b])
    e=next(x for x in ws.entities.values() if x.canonical=="PLC5")
    assert len(e.mentions)==2
    assert any(d.kind=="CROSS_FILE_ENTITY" and d.subject=="PLC5" for d in ws.discoveries)

def test_conflict_is_reported_not_silently_resolved(tmp_path):
    a=tmp_path/"a.pptx"; b=tmp_path/"b.pptx"
    _pptx(a,"PLC5 ACTIVE"); _pptx(b,"PLC5 INACTIVE")
    ws=compile_workspace([a,b])
    conflict=next(d for d in ws.discoveries if d.kind=="CONFLICT")
    assert conflict.subject=="PLC5"
    assert "resolution required" in conflict.detail

def test_cooccurrence_is_weak_not_causal(tmp_path):
    p=tmp_path/"flow.pptx"; _pptx(p,"PLC5 PS1")
    ws=compile_workspace([p])
    assert ws.relations
    assert all(r.predicate=="CO_OCCURS_WITH" and r.confidence==0.5 for r in ws.relations)

def test_unreadable_document_becomes_warning_not_workspace_crash(tmp_path):
    good=tmp_path/"good.pptx"; _pptx(good,"PLC5 ACTIVE")
    bad=tmp_path/"bad.unknown"; bad.write_text("x")
    ws=compile_workspace([good,bad])
    assert ws.documents
    assert ws.warnings and "Unsupported" in ws.warnings[0]
