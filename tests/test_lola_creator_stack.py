import zipfile,pytest
from lola_artifact_ir import CreatorEngine,EvidenceRef
from lola_creator_critic import inspect_artifact,inspect_render
from lola_artifact_renderers import render_artifact
from lola_workspace_compiler import compile_workspace
from lola_discovery_engine import discover
from lola_workspace_lcf import compile_workspace_lcf
from lola_lcf_file import parse_lcf
from lola_creator_planner import CreatorRequest,plan_artifact

def ev():return EvidenceRef("n1","manual.pdf","page:1")
def art():return CreatorEngine().create("Report","report",source_blocks=[("Fact","P1 active",ev())],generated_blocks=[("Proposal","Review P1",0.6)])

def _pptx(path,text):
    slide=f'''<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>{text}</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'''
    with zipfile.ZipFile(path,"w") as z:z.writestr("ppt/slides/slide1.xml",slide)

def test_html_renderer_and_critic(tmp_path):
    p=tmp_path/"x.html";render_artifact(art(),p)
    assert inspect_artifact(art()).green and inspect_render(p).green

@pytest.mark.parametrize("ext,module",[
    ("docx","docx"),("xlsx","openpyxl"),("pptx","pptx"),("pdf","fitz")])
def test_native_renderers(tmp_path,ext,module):
    pytest.importorskip(module)
    p=tmp_path/f"x.{ext}";render_artifact(art(),p)
    assert p.stat().st_size>0 and inspect_render(p).green

def test_workspace_lcf_and_creator_planner_end_to_end(tmp_path):
    a=tmp_path/"a.pptx";b=tmp_path/"b.pptx"
    _pptx(a,"PLC5 ACTIVE");_pptx(b,"PLC5 INACTIVE")
    ws=compile_workspace([a,b]);report=discover(ws)
    blob=compile_workspace_lcf(ws);container=parse_lcf(blob)
    assert set(container.names())=={"documents","entities","relations","discoveries"}
    artifact=plan_artifact(CreatorRequest("Workspace audit","report","Find conflicts"),ws,report)
    assert inspect_artifact(artifact).green
    assert any(b.origin.value=="DERIVED" for b in artifact.blocks)
    assert any(b.origin.value=="GENERATED" and b.kind=="Goal" for b in artifact.blocks)
