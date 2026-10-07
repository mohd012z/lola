"""Universal Document IR for LOLA workspace cognition.

Normalizes supported local documents into provenance-bearing nodes.  This layer
does not infer facts: it preserves observable content/structure so later
workspace reasoning can distinguish SOURCE from DERIVED/GENERATED material.
"""
from __future__ import annotations
from dataclasses import dataclass, field, asdict
from pathlib import Path
from typing import Any
import hashlib, json, zipfile
from xml.etree import ElementTree as ET

@dataclass(frozen=True)
class Provenance:
    source: str
    family: str
    location: str
    kind: str = "SOURCE"
    confidence: float = 1.0

@dataclass
class DocumentNode:
    id: str
    type: str
    content: Any
    provenance: Provenance
    relationships: list[str] = field(default_factory=list)
    metadata: dict[str, Any] = field(default_factory=dict)

@dataclass
class DocumentIR:
    source: str
    family: str
    sha256: str
    nodes: list[DocumentNode] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)

    def to_dict(self):
        return {
            "source": self.source, "family": self.family, "sha256": self.sha256,
            "nodes": [{**asdict(n), "provenance": asdict(n.provenance)} for n in self.nodes],
            "warnings": self.warnings,
        }

def _sha(path: Path) -> str:
    h=hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda:f.read(1024*1024),b""): h.update(block)
    return h.hexdigest()

def _id(path: Path, location: str, typ: str, ordinal: int) -> str:
    raw=f"{path.resolve()}|{location}|{typ}|{ordinal}".encode()
    return hashlib.sha256(raw).hexdigest()[:20]

def _node(path, family, location, typ, ordinal, content, **metadata):
    return DocumentNode(_id(path,location,typ,ordinal),typ,content,
        Provenance(str(path),family,location),metadata=metadata)

def _docx(path: Path) -> DocumentIR:
    from docx import Document
    d=Document(path); out=DocumentIR(str(path),"docx",_sha(path)); n=0
    for i,p in enumerate(d.paragraphs,1):
        if p.text.strip():
            n+=1; out.nodes.append(_node(path,"docx",f"paragraph:{i}","paragraph",n,p.text,
                style=p.style.name if p.style else None))
    for ti,t in enumerate(d.tables,1):
        for ri,row in enumerate(t.rows,1):
            n+=1; out.nodes.append(_node(path,"docx",f"table:{ti}/row:{ri}","table_row",n,
                [c.text for c in row.cells],table=ti,row=ri))
    return out

def _xlsx(path: Path) -> DocumentIR:
    from openpyxl import load_workbook
    wb=load_workbook(path,data_only=False,read_only=False); out=DocumentIR(str(path),"xlsx",_sha(path)); n=0
    for ws in wb.worksheets:
        for row in ws.iter_rows():
            for c in row:
                if c.value is None: continue
                n+=1; meta={"sheet":ws.title,"coordinate":c.coordinate}
                if isinstance(c.value,str) and c.value.startswith("="): meta["formula"]=c.value
                out.nodes.append(_node(path,"xlsx",f"{ws.title}!{c.coordinate}","cell",n,c.value,**meta))
    return out

def _pdf(path: Path) -> DocumentIR:
    import fitz
    pdf=fitz.open(path); out=DocumentIR(str(path),"pdf",_sha(path)); n=0
    for pi,page in enumerate(pdf,1):
        blocks=page.get_text("blocks")
        if not blocks: out.warnings.append(f"page:{pi}:no-searchable-text; OCR/visual pass required")
        for bi,b in enumerate(blocks,1):
            text=(b[4] or "").strip()
            if not text: continue
            n+=1; out.nodes.append(_node(path,"pdf",f"page:{pi}/block:{bi}","text_block",n,text,
                page=pi,bbox=[b[0],b[1],b[2],b[3]]))
    return out

def _pptx(path: Path) -> DocumentIR:
    # OOXML-native extraction keeps this foundation dependency-light.  A later
    # visual pass will resolve shape geometry, charts, connectors and SmartArt.
    ns={"a":"http://schemas.openxmlformats.org/drawingml/2006/main",
        "p":"http://schemas.openxmlformats.org/presentationml/2006/main"}
    out=DocumentIR(str(path),"pptx",_sha(path)); n=0
    with zipfile.ZipFile(path) as z:
        slides=sorted((x for x in z.namelist() if x.startswith("ppt/slides/slide") and x.endswith(".xml")),
                      key=lambda x:int(Path(x).stem.replace("slide","")))
        for si,name in enumerate(slides,1):
            root=ET.fromstring(z.read(name))
            for shape_i,sp in enumerate(root.findall(".//p:sp",ns),1):
                texts=[(t.text or "") for t in sp.findall(".//a:t",ns)]
                text="".join(texts).strip()
                if text:
                    n+=1; out.nodes.append(_node(path,"pptx",f"slide:{si}/shape:{shape_i}",
                        "text_shape",n,text,slide=si,shape=shape_i))
            notes_name=f"ppt/notesSlides/notesSlide{si}.xml"
            if notes_name in z.namelist():
                notes=ET.fromstring(z.read(notes_name))
                txt=" ".join((t.text or "") for t in notes.findall(".//a:t",ns)).strip()
                if txt:
                    n+=1; out.nodes.append(_node(path,"pptx",f"slide:{si}/notes","speaker_notes",n,txt,slide=si))
    return out

def compile_document(path) -> DocumentIR:
    p=Path(path)
    if not p.is_file(): raise FileNotFoundError(p)
    ext=p.suffix.lower()
    routes={".docx":_docx,".xlsx":_xlsx,".pdf":_pdf,".pptx":_pptx}
    if ext not in routes: raise ValueError(f"Unsupported Universal Document IR format: {ext}")
    return routes[ext](p)

def save_ir(ir: DocumentIR, output) -> str:
    p=Path(output); p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(json.dumps(ir.to_dict(),ensure_ascii=False,indent=2,default=str),encoding="utf-8")
    return str(p)
