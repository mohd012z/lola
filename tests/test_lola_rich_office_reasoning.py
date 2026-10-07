import pytest,zipfile
from lola_xlsx_dependency import build_formula_graph,upstream
from lola_pptx_semantics import inspect_pptx

def test_formula_dependency_graph(tmp_path):
    ox=pytest.importorskip("openpyxl");p=tmp_path/"f.xlsx"
    w=ox.Workbook();s=w.active;s.title="Data";s["A1"]=2;s["B1"]="=A1*3";s["C1"]="=B1+Data!A1";w.save(p)
    g=build_formula_graph(p)
    assert "Data!B1" in g.formulas
    assert "Data!A1" in upstream(g,"Data!C1")
    assert not g.external_refs

def test_pptx_semantics_detects_text_and_never_executes_embedding(tmp_path):
    p=tmp_path/"s.pptx"
    slide='''<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>PUMP P1</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'''
    with zipfile.ZipFile(p,"w") as z:
        z.writestr("ppt/slides/slide1.xml",slide);z.writestr("ppt/embeddings/object.bin",b"do-not-run")
    x=inspect_pptx(p)
    assert any(o.kind=="TEXT" and "PUMP P1" in o.text for o in x.objects)
    assert any("not executed" in w for w in x.warnings)
