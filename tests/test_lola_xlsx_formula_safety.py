import pytest
from lola_artifact_ir import CreatorEngine
from lola_artifact_renderers import render_xlsx

@pytest.mark.parametrize("payload",["=1+1","+cmd","-2+3","@SUM(A1:A2)"])
def test_xlsx_artifact_text_never_becomes_formula(tmp_path,payload):
    openpyxl=pytest.importorskip("openpyxl")
    a=CreatorEngine().create(payload,"report",generated_blocks=[(payload,payload,0.5)])
    p=tmp_path/"safe.xlsx";render_xlsx(a,p)
    w=openpyxl.load_workbook(p,data_only=False);s=w["Artifact"]
    assert s["A2"].data_type=="s" and s["A2"].value.startswith("'")
    assert s["D2"].data_type=="s" and s["D2"].value.startswith("'")
    assert w["Metadata"]["B1"].data_type=="s" and w["Metadata"]["B1"].value.startswith("'")

def test_normal_text_is_unchanged(tmp_path):
    openpyxl=pytest.importorskip("openpyxl")
    a=CreatorEngine().create("Normal","report",generated_blocks=[("Body","safe text",0.5)])
    p=tmp_path/"safe.xlsx";render_xlsx(a,p)
    w=openpyxl.load_workbook(p,data_only=False)
    assert w["Artifact"]["D2"].value=="safe text"
