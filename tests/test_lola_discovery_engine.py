import zipfile
from lola_workspace_compiler import compile_workspace
from lola_discovery_engine import discover

def _pptx(path,text):
    slide=f'''<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>{text}</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'''
    with zipfile.ZipFile(path,"w") as z:z.writestr("ppt/slides/slide1.xml",slide)

def test_conflict_remains_observed_and_unresolved(tmp_path):
    a=tmp_path/"a.pptx"; b=tmp_path/"b.pptx"
    _pptx(a,"PLC5 ACTIVE"); _pptx(b,"PLC5 INACTIVE")
    report=discover(compile_workspace([a,b]))
    x=next(i for i in report.insights if i.category=="CONTRADICTION")
    assert x.kind=="OBSERVED" and x.requires_validation
    assert len(x.evidence)==2

def test_missing_reference_is_hypothesis_not_fact(tmp_path):
    p=tmp_path/"manual.pptx"; _pptx(p,"See Drawing 37 before maintenance")
    report=discover(compile_workspace([p]))
    x=next(i for i in report.insights if i.category=="GAP")
    assert x.kind=="HYPOTHESIS"
    assert x.confidence < 1 and x.requires_validation

def test_cross_file_pattern_is_derived_with_evidence(tmp_path):
    a=tmp_path/"a.pptx"; b=tmp_path/"b.pptx"
    _pptx(a,"Hydraulic inspection required"); _pptx(b,"Hydraulic maintenance record")
    report=discover(compile_workspace([a,b]))
    x=next(i for i in report.insights if i.category=="PATTERN" and i.subject=="HYDRAULIC")
    assert x.kind=="DERIVED" and len(x.evidence)==2

def test_opportunity_requires_three_sources_and_is_hypothesis(tmp_path):
    paths=[]
    for i in range(3):
        p=tmp_path/f"{i}.pptx"; _pptx(p,"PLC5 maintenance"); paths.append(p)
    report=discover(compile_workspace(paths))
    x=next(i for i in report.insights if i.category=="OPPORTUNITY" and i.subject=="PLC5")
    assert x.kind=="HYPOTHESIS" and x.requires_validation

def test_every_insight_is_evidence_bounded(tmp_path):
    a=tmp_path/"a.pptx"; b=tmp_path/"b.pptx"
    _pptx(a,"PLC5 ACTIVE See Drawing 37"); _pptx(b,"PLC5 INACTIVE")
    report=discover(compile_workspace([a,b]))
    assert report.insights
    assert report.evidence_coverage==1.0
    assert all(i.evidence for i in report.insights)
