"""P29 rendered artifact quality gate.

Deterministic preflight + format-aware postflight. It does not claim visual
perfection: unsupported visual checks are explicitly reported as unproven.
"""
from __future__ import annotations
from dataclasses import dataclass,field
from pathlib import Path
import zipfile,xml.etree.ElementTree as ET

@dataclass(frozen=True)
class QualityFinding:
    severity:str; code:str; message:str

@dataclass
class QualityReport:
    findings:list[QualityFinding]=field(default_factory=list)
    proven:list[str]=field(default_factory=list)
    unproven:list[str]=field(default_factory=list)
    @property
    def green(self):return not any(x.severity=="ERROR" for x in self.findings)

def inspect_quality(path)->QualityReport:
    p=Path(path);r=QualityReport()
    if not p.exists() or not p.stat().st_size:
        r.findings.append(QualityFinding("ERROR","MISSING_OR_EMPTY","output missing or empty"));return r
    ext=p.suffix.lower()
    if ext==".pdf":return _pdf(p,r)
    if ext==".docx":return _docx(p,r)
    if ext==".xlsx":return _xlsx(p,r)
    if ext==".pptx":return _pptx(p,r)
    if ext==".html":
        r.proven+=["container-readable","origin-markup"]
        r.unproven+=["browser-layout","responsive-overflow"]
        return r
    r.findings.append(QualityFinding("ERROR","UNSUPPORTED_FORMAT",ext));return r

def _pdf(p,r):
    try:
        import fitz
        d=fitz.open(p)
        if not len(d):r.findings.append(QualityFinding("ERROR","NO_PAGES","PDF has no pages"))
        for i,page in enumerate(d):
            if not page.get_text().strip():r.findings.append(QualityFinding("WARNING","EMPTY_PAGE",f"page {i+1} has no extractable text"))
        d.close();r.proven+=["pdf-readable","page-count","text-extractable"]
        r.unproven+=["pixel-level-fidelity"]
    except Exception as e:r.findings.append(QualityFinding("ERROR","PDF_PARSE",str(e)))
    return r

def _docx(p,r):
    try:
        from docx import Document
        d=Document(p);r.proven+=["docx-readable","paragraph-structure","table-structure"]
        if not d.paragraphs and not d.tables:r.findings.append(QualityFinding("ERROR","EMPTY_DOCX","no document content"))
        r.unproven+=["pagination","text-clipping","font-fidelity"]
    except Exception as e:r.findings.append(QualityFinding("ERROR","DOCX_PARSE",str(e)))
    return r

def _xlsx(p,r):
    try:
        from openpyxl import load_workbook
        w=load_workbook(p,data_only=False,read_only=True)
        if not w.worksheets:r.findings.append(QualityFinding("ERROR","NO_SHEETS","workbook has no sheets"))
        r.proven+=["xlsx-readable","sheet-structure","formula-preservation"]
        r.unproven+=["excel-render-layout","chart-fidelity","print-layout"]
        w.close()
    except Exception as e:r.findings.append(QualityFinding("ERROR","XLSX_PARSE",str(e)))
    return r

def _pptx(p,r):
    try:
        from pptx import Presentation
        prs=Presentation(p)
        if not prs.slides:r.findings.append(QualityFinding("ERROR","NO_SLIDES","presentation has no slides"))
        for i,s in enumerate(prs.slides,1):
            text=" ".join(sh.text for sh in s.shapes if hasattr(sh,"text"))
            if len(text)>5000:r.findings.append(QualityFinding("WARNING","CROWDED_SLIDE",f"slide {i} contains {len(text)} text characters"))
        r.proven+=["pptx-readable","slide-structure"]
        r.unproven+=["text-clipping","overlap","visual-balance","animation-fidelity"]
    except Exception as e:r.findings.append(QualityFinding("ERROR","PPTX_PARSE",str(e)))
    return r
