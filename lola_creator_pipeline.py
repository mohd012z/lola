"""P32 auditable end-to-end Creator Pipeline."""
from __future__ import annotations
from dataclasses import dataclass
from pathlib import Path
from lola_artifact_ir import ArtifactIR
from lola_layout_preflight import preflight,LayoutReport
from lola_creator_repair import repair_layout,RepairAction
from lola_artifact_renderers import render_artifact
from lola_creator_critic import inspect_artifact,inspect_render,CriticReport
from lola_artifact_quality import inspect_quality,QualityReport

@dataclass
class PipelineResult:
    output:str
    artifact:ArtifactIR
    preflight_before:LayoutReport
    repairs:list[RepairAction]
    preflight_after:LayoutReport
    artifact_critic:CriticReport
    render_critic:CriticReport
    quality:QualityReport
    @property
    def green(self):
        return (self.preflight_after.green and self.artifact_critic.green
                and self.render_critic.green and self.quality.green)

def create_verified(artifact:ArtifactIR,output,*,auto_repair=True)->PipelineResult:
    ext=Path(output).suffix.lower().lstrip(".")
    artifact_critic=inspect_artifact(artifact)
    if not artifact_critic.green:
        raise ValueError("artifact failed structural/provenance critic")
    before=preflight(artifact,ext)
    working=artifact;actions=[]
    if auto_repair and not before.green:
        rr=repair_layout(artifact,ext);working=rr.artifact;actions=rr.actions
    after=preflight(working,ext)
    if not after.green:
        raise ValueError("artifact remains unsafe for target layout after repair")
    render_artifact(working,output)
    render_check=inspect_render(output)
    quality=inspect_quality(output)
    return PipelineResult(str(output),working,before,actions,after,artifact_critic,render_check,quality)
