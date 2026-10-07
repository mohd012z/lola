"""P27 deterministic XLSX formula dependency graph.

Parses references only; never executes workbook formulas or external links.
"""
from __future__ import annotations
from dataclasses import dataclass
import re
_CELL=re.compile(r"(?:(?:'([^']+)'|([A-Za-z0-9_ ]+))!)?\$?([A-Z]{1,3})\$?(\d+)")
@dataclass(frozen=True)
class FormulaEdge:
    source:str; target:str; kind:str="CELL_REF"

@dataclass
class FormulaGraph:
    formulas:dict[str,str]; edges:list[FormulaEdge]; external_refs:list[str]

def build_formula_graph(path)->FormulaGraph:
    from openpyxl import load_workbook
    wb=load_workbook(path,data_only=False,read_only=False,keep_links=False)
    formulas={};edges=[];external=[]
    for ws in wb.worksheets:
        for row in ws.iter_rows():
            for c in row:
                if not isinstance(c.value,str) or not c.value.startswith("="):continue
                src=f"{ws.title}!{c.coordinate}";formulas[src]=c.value
                if "[" in c.value and "]" in c.value:external.append(src)
                for m in _CELL.finditer(c.value):
                    sheet=(m.group(1) or m.group(2) or ws.title).strip()
                    target=f"{sheet}!{m.group(3)}{m.group(4)}"
                    edges.append(FormulaEdge(src,target))
    return FormulaGraph(formulas,edges,external)

def upstream(graph:FormulaGraph,cell:str)->set[str]:
    todo=[cell];seen=set()
    rev={}
    for e in graph.edges:rev.setdefault(e.source,[]).append(e.target)
    while todo:
        cur=todo.pop()
        for nxt in rev.get(cur,[]):
            if nxt not in seen:seen.add(nxt);todo.append(nxt)
    return seen
