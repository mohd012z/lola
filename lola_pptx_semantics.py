"""P26 richer PPTX OOXML semantics without executing embedded content."""
from __future__ import annotations
from dataclasses import dataclass,field
from pathlib import Path
import zipfile,xml.etree.ElementTree as ET,re

@dataclass(frozen=True)
class SlideObject:
    slide:int; kind:str; name:str; text:str=""; target:str=""

@dataclass
class PresentationSemantics:
    objects:list[SlideObject]=field(default_factory=list)
    warnings:list[str]=field(default_factory=list)

def inspect_pptx(path)->PresentationSemantics:
    out=PresentationSemantics()
    with zipfile.ZipFile(path) as z:
        names=set(z.namelist())
        slides=sorted((n for n in names if re.fullmatch(r"ppt/slides/slide\d+\.xml",n)),
                      key=lambda n:int(re.search(r"(\d+)",n).group(1)))
        for idx,name in enumerate(slides,1):
            root=ET.fromstring(z.read(name))
            for el in root.iter():
                tag=el.tag.rsplit("}",1)[-1]
                if tag=="sp":
                    texts=[x.text or "" for x in el.iter() if x.tag.rsplit("}",1)[-1]=="t"]
                    if texts:out.objects.append(SlideObject(idx,"TEXT","shape"," ".join(texts)))
                elif tag=="pic":out.objects.append(SlideObject(idx,"IMAGE","picture"))
                elif tag=="graphicFrame":out.objects.append(SlideObject(idx,"GRAPHIC","graphicFrame"))
                elif tag=="cxnSp":out.objects.append(SlideObject(idx,"CONNECTOR","connector"))
        for n in names:
            if n.startswith("ppt/embeddings/"):out.warnings.append(f"embedded object not executed: {n}")
            if n.startswith("ppt/charts/"):out.warnings.append(f"chart present for later semantic decoding: {n}")
    return out
