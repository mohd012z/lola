import pytest
from lola_artifact_ir import ArtifactIR,ArtifactBlock,Origin
from lola_creator_critic import inspect_artifact
from lola_creator_pipeline import create_verified

def unsupported_derived():
    return ArtifactIR("Derived","report",[ArtifactBlock("d1","finding","inferred claim",Origin.DERIVED,[],0.8)])

def test_derived_without_evidence_is_hard_error():
    report=inspect_artifact(unsupported_derived())
    assert not report.green
    assert any(f.severity=="ERROR" and f.code=="DERIVED_NO_EVIDENCE" for f in report.findings)

def test_verified_pipeline_never_renders_unsupported_derivation(tmp_path):
    p=tmp_path/"must-not-exist.html"
    with pytest.raises(ValueError):
        create_verified(unsupported_derived(),p)
    assert not p.exists()
