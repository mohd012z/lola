"""P25 WorkspaceIR -> durable LCF package."""
from __future__ import annotations
import json,hashlib
from lola_lcf_file import build_lcf
from lola_workspace_compiler import WorkspaceIR

def compile_workspace_lcf(ws:WorkspaceIR,name="workspace")->bytes:
    docs=[{"source":d.source,"family":d.family,"sha256":d.sha256} for d in ws.documents]
    entities={k:{"canonical":v.canonical,"aliases":sorted(v.aliases),"mentions":v.mentions} for k,v in ws.entities.items()}
    relations=[r.__dict__ for r in ws.relations]
    discoveries=[{"kind":d.kind,"subject":d.subject,"detail":d.detail,"evidence":list(d.evidence),"confidence":d.confidence} for d in ws.discoveries]
    payloads={
      "documents":("JSON",json.dumps(docs,sort_keys=True,separators=(",",":")).encode()),
      "entities":("JSON",json.dumps(entities,sort_keys=True,separators=(",",":")).encode()),
      "relations":("JSON",json.dumps(relations,sort_keys=True,separators=(",",":")).encode()),
      "discoveries":("JSON",json.dumps(discoveries,sort_keys=True,separators=(",",":")).encode()),
    }
    fingerprint=hashlib.sha256(b"".join(x[1] for x in payloads.values())).hexdigest()
    return build_lcf(name,"workspace",payloads,{"schema":"lola.workspace.v1","fingerprint":fingerprint,"document_count":len(docs)})
