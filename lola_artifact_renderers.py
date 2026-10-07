"""P23 multi-format renderers for ArtifactIR.

DOCX/XLSX/PPTX are native editable outputs when their Python libraries exist.
PDF is rendered directly with PyMuPDF when available. HTML remains stdlib.
Every renderer preserves block origin/confidence/evidence in the output.
"""
from __future__ import annotations
from pathlib import Path
from lola_artifact_ir import ArtifactIR
from lola_artifact_html import render_html

def _text(x):
    if isinstance(x,dict): return "\n".join(f"{k}: {v}" for k,v in x.items())
    if isinstance(x,list): return "\n".join(f"• {v}" for v in x)
    return str(x)

def _evidence(block):
    return "; ".join(f"{e.source} {e.location} [{e.node_id}]" for e in block.evidence)

def render_docx(a:ArtifactIR,path):
    from docx import Document
    a.validate(); d=Document(); d.add_heading(a.title,0)
    for b in a.blocks:
        d.add_heading(str(b.kind),1); d.add_paragraph(f"{b.origin.value} • confidence {b.confidence:.2f}")
        d.add_paragraph(_text(b.content))
        if b.evidence:d.add_paragraph("Evidence: "+_evidence(b))
    Path(path).parent.mkdir(parents=True,exist_ok=True);d.save(path);return str(path)

def _xlsx_text(value):
    """Keep artifact-controlled spreadsheet values literal, never executable."""
    value=str(value)
    if value.startswith(("=", "+", "-", "@")):
        return "'" + value
    return value

def render_xlsx(a:ArtifactIR,path):
    from openpyxl import Workbook
    a.validate(); w=Workbook(); s=w.active;s.title="Artifact"
    s.append(["Kind","Origin","Confidence","Content","Evidence"])
    for b in a.blocks:s.append([_xlsx_text(b.kind),_xlsx_text(b.origin.value),b.confidence,_xlsx_text(_text(b.content)),_xlsx_text(_evidence(b))])
    meta=w.create_sheet("Metadata");meta.append(["Title",_xlsx_text(a.title)]);meta.append(["Artifact Type",_xlsx_text(a.artifact_type)])
    Path(path).parent.mkdir(parents=True,exist_ok=True);w.save(path);return str(path)

def render_pptx(a:ArtifactIR,path):
    from pptx import Presentation
    a.validate(); r=Presentation(); slide=r.slides.add_slide(r.slide_layouts[0]);slide.shapes.title.text=a.title
    if len(slide.placeholders)>1:slide.placeholders[1].text=f"{a.artifact_type} • LOLA Artifact IR"
    for b in a.blocks:
        slide=r.slides.add_slide(r.slide_layouts[1]);slide.shapes.title.text=str(b.kind)
        body=f"{b.origin.value} • confidence {b.confidence:.2f}\n\n{_text(b.content)}"
        if b.evidence:body+="\n\nEvidence: "+_evidence(b)
        slide.placeholders[1].text=body
    Path(path).parent.mkdir(parents=True,exist_ok=True);r.save(path);return str(path)

def render_pdf(a:ArtifactIR,path):
    import fitz
    a.validate(); doc=fitz.open()
    blocks=[(a.title,"ARTIFACT",1.0,"")]+[(str(b.kind),b.origin.value,b.confidence,_text(b.content)+("\nEvidence: "+_evidence(b) if b.evidence else "")) for b in a.blocks]
    for title,origin,conf,body in blocks:
        page=doc.new_page();rect=fitz.Rect(54,54,page.rect.width-54,page.rect.height-54)
        text=f"{title}\n{origin} • confidence {conf:.2f}\n\n{body}"
        remaining=page.insert_textbox(rect,text,fontsize=11)\n        if remaining < 0:\n            doc.close()\n            raise ValueError(f"PDF render overflow for block: {title}")\n    Path(path).parent.mkdir(parents=True,exist_ok=True);doc.save(path);doc.close();return str(path)

def render_artifact(a:ArtifactIR,path):
    ext=Path(path).suffix.lower()
    if ext==".html":
        Path(path).parent.mkdir(parents=True,exist_ok=True);Path(path).write_text(render_html(a),encoding="utf-8");return str(path)
    routes={".docx":render_docx,".xlsx":render_xlsx,".pptx":render_pptx,".pdf":render_pdf}
    if ext not in routes:raise ValueError(f"unsupported artifact output: {ext}")
    return routes[ext](a,path)
