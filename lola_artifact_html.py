"""Deterministic HTML renderer for ArtifactIR.

This is the first renderer proof: escaped output, visible provenance class, and
no mutation of the canonical artifact model.
"""
from __future__ import annotations
from html import escape
from lola_artifact_ir import ArtifactIR, Origin

def _body(content):
    if isinstance(content,list):
        return "<ul>"+ "".join(f"<li>{escape(str(x))}</li>" for x in content)+"</ul>"
    if isinstance(content,dict):
        rows="".join(f"<tr><th>{escape(str(k))}</th><td>{escape(str(v))}</td></tr>" for k,v in content.items())
        return "<table>"+rows+"</table>"
    return f"<p>{escape(str(content))}</p>"

def render_html(artifact: ArtifactIR) -> str:
    artifact.validate()
    sections=[]
    for b in artifact.blocks:
        evidence=""
        if b.evidence:
            evidence="<details><summary>Evidence</summary><ul>"+ "".join(
                f"<li>{escape(e.source)} — {escape(e.location)} [{escape(e.node_id)}]</li>" for e in b.evidence
            )+"</ul></details>"
        sections.append(
            f'<section data-origin="{b.origin.value}" data-confidence="{b.confidence:.2f}">'
            f'<h2>{escape(b.kind)}</h2><span class="origin">{b.origin.value}</span>'
            f'{_body(b.content)}{evidence}</section>'
        )
    return (
        '<!doctype html><html><head><meta charset="utf-8"><title>'+
        escape(artifact.title)+'</title></head><body><main><h1>'+
        escape(artifact.title)+'</h1>'+''.join(sections)+'</main></body></html>'
    )
