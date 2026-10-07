import zipfile
import pytest
from lola_document_ir import compile_document

def test_docx_ir_preserves_source_and_structure(tmp_path):
    docx=pytest.importorskip("docx", reason="python-docx is an optional document capability")
    p=tmp_path/"sample.docx"; d=docx.Document(); d.add_heading("Maintenance",1); d.add_paragraph("Inspect pump P1.")
    t=d.add_table(rows=1,cols=2); t.cell(0,0).text="P1"; t.cell(0,1).text="Active"; d.save(p)
    ir=compile_document(p)
    assert ir.family=="docx"
    assert any(n.content=="Inspect pump P1." for n in ir.nodes)
    assert any(n.type=="table_row" for n in ir.nodes)
    assert all(n.provenance.kind=="SOURCE" for n in ir.nodes)

def test_xlsx_ir_preserves_formula_not_only_value(tmp_path):
    openpyxl=pytest.importorskip("openpyxl", reason="openpyxl is an optional document capability")
    p=tmp_path/"sample.xlsx"; wb=openpyxl.Workbook(); ws=wb.active; ws.title="Stock"
    ws["A1"]="Qty"; ws["A2"]=2; ws["A3"]=3; ws["A4"]="=SUM(A2:A3)"; wb.save(p)
    ir=compile_document(p)
    formula=next(n for n in ir.nodes if n.provenance.location=="Stock!A4")
    assert formula.metadata["formula"]=="=SUM(A2:A3)"

def test_pptx_is_first_class_and_reads_slide_text_and_notes(tmp_path):
    # Hard gate: OOXML PPTX extraction intentionally needs only the stdlib.
    p=tmp_path/"sample.pptx"
    slide='''<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>CEET Pump Flow</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'''
    notes='''<p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Check P1 before start.</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:notes>'''
    with zipfile.ZipFile(p,"w") as z:
        z.writestr("ppt/slides/slide1.xml",slide); z.writestr("ppt/notesSlides/notesSlide1.xml",notes)
    ir=compile_document(p)
    assert ir.family=="pptx"
    assert any(n.content=="CEET Pump Flow" for n in ir.nodes)
    assert any(n.type=="speaker_notes" and "P1" in n.content for n in ir.nodes)

def test_pdf_without_searchable_text_marks_visual_ocr_requirement(tmp_path):
    fitz=pytest.importorskip("fitz", reason="PyMuPDF is an optional document capability")
    p=tmp_path/"scan.pdf"; doc=fitz.open(); doc.new_page(); doc.save(p)
    ir=compile_document(p)
    assert "page:1:no-searchable-text; OCR/visual pass required" in ir.warnings
