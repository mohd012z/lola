"""P18 GGUF controlled competition tests (thread S9/S10, §25 P18).

The first controlled LCF/CEE vs tiny-GGUF benchmark. The invariant under test
is HONESTY: GGUF is measured where it is real (disk / peak-RAM / cold-start /
params from the actual file via lola_gguf) and estimated where inference is
needed (free-language, which requires the Android engine); LCF/CEE capability
is read from the proven decisive experiment (never fabricated). No overall IQ
score exists; ownership is decided per workload class and a router policy is
emitted. Deterministic, stdlib-only, zero model calls.
"""
from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import lola_gguf_competition as g  # noqa: E402
from lola_gguf_competition import (  # noqa: E402
    GgufAdapter, GgufAdapterError, WORKLOAD_CLASSES, benchmark, lcf_capability, _is_materialized_gguf,
    ownership, run_gguf_competition_smoke,
)
from lola_gguf import TensorInfo, build_gguf_bytes  # noqa: E402


def _synth_gguf(tmp_path):
    p = str(tmp_path / "synth.gguf")
    buf = build_gguf_bytes(
        metadata={"general.architecture": "tiny", "tiny.context_length": 8},
        tensors=[TensorInfo("tok", 1, (4,), 0, 0),
                 TensorInfo("w", 1, (8,), 0, 0)],
        tensor_data=b"\x00" * 16)
    with open(p, "wb") as f:
        f.write(buf)
    return p


def _real_gguf_or_synth(tmp_path):
    real = os.path.join(os.path.dirname(os.path.abspath(g.__file__)),
                        "app", "models",
                        "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf")
    return real if _is_materialized_gguf(real) else _synth_gguf(tmp_path)


def test_smoke_passes():
    d = run_gguf_competition_smoke()
    assert d["passed"] is True
    assert all(d["scenarios"].values())
    assert d["neural_calls"] == 0


def test_adapter_measures_real_hardware(tmp_path):
    p = _synth_gguf(tmp_path)
    a = GgufAdapter.open(p)
    assert a.architecture == "tiny"
    assert a.params == 12
    assert a.disk_bytes == os.path.getsize(p) and a.disk_bytes > 0
    assert a.cold_start_ms >= 0.0
    assert a.peak_rss_kb >= 0
    m = a.as_measurement()
    assert m["disk_source"] == "measured"
    assert m["peak_ram_source"] == "measured"
    assert m["cold_start_source"] == "measured"
    assert m["total_params_source"] == "measured"


def test_adapter_rejects_missing_and_bad():
    with pytest.raises(GgufAdapterError):
        GgufAdapter.open("/no/such/model.gguf")
    # a non-GGUF file is rejected
    import tempfile
    d = tempfile.mkdtemp()
    bad = os.path.join(d, "not.gguf")
    with open(bad, "wb") as f:
        f.write(b"not a gguf at all" * 8)
    with pytest.raises(GgufAdapterError):
        GgufAdapter.open(bad)


def test_direct_construction_requires_open():
    with pytest.raises(TypeError):
        GgufAdapter(path="x", architecture="a", basename="b", tensor_count=0,
                    params=0, context_length=None, disk_bytes=1,
                    cold_start_ms=0.0, peak_rss_kb=0, file_sha256_short="s")


def test_lcf_capability_is_measured_not_fabricated():
    cap = lcf_capability()
    assert cap["false_solved"] == 0
    assert cap["solved"] + cap["declined"] == 20
    assert cap["neural_calls"] == 0
    assert cap["gguf_calls"] == 0
    assert cap["causal_accuracy"] == 1.0
    assert cap["evidence_correctness"] == 1.0
    # transfer is the RENAMED-domain accuracy (the real S1 measure)
    assert 0.0 <= cap["transfer_accuracy"] <= 1.0
    assert cap["transfer_solved"] + cap["transfer_expected"] >= 0
    # provenance: the data source is stated (not a bare number)
    assert cap["source"] and "decisive" in cap["source"].lower()
    # disk is a real byte count from the P16 package
    assert cap["lcf_disk_bytes"] > 0
    assert "measured" in cap["lcf_disk_source"]


def test_benchmark_has_no_overall_iq(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    assert b["no_overall_iq_score"] is True
    assert "overall_iq" not in b
    assert "overall_score" not in b
    assert "iq" not in b


def test_benchmark_per_class_both_sides(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    assert set(b["classes"]) == set(WORKLOAD_CLASSES)
    for cls in WORKLOAD_CLASSES:
        row = b["classes"][cls]
        assert "lcf" in row and "gguf" in row
        assert 0.0 <= row["lcf"]["score"] <= 1.0
        assert 0.0 <= row["gguf"]["score"] <= 1.0
        # every number carries a provenance tag
        assert row["lcf"]["source"]
        assert row["gguf"]["source"]


def test_gguf_hardware_measured_and_capability_estimated(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    hw = b["gguf"]
    assert hw["disk_bytes"] > 0 and hw["disk_source"] == "measured"
    assert hw["peak_ram_source"] == "measured"
    assert hw["cold_start_source"] == "measured"
    assert hw["total_params"] >= 0
    # capability rows are ESTIMATED (running a GGUF needs the Android engine)
    for cls in WORKLOAD_CLASSES:
        assert b["classes"][cls]["gguf"]["source"].startswith("estimated")


def test_lcf_zero_calls_and_zero_false_solved_in_benchmark(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    assert b["lcf"]["neural_calls"] == 0
    assert b["lcf"]["gguf_calls"] == 0
    assert b["lcf"]["false_solved"] == 0
    # the CEE's disk is the real P16 package bytes (tiny, not a 1-3GB model)
    assert 0 < b["lcf"]["disk_bytes"] < 4096


def test_ownership_determines_per_class_no_fake_iq(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    own = ownership(b)
    assert set(own["owner"]) == set(WORKLOAD_CLASSES)
    # the CEE wins its designed classes; GGUF wins free language (its home)
    assert own["owner"]["procedural"] == "lcf"
    assert own["owner"]["technical_reasoning"] == "lcf"
    assert own["owner"]["free_language"] == "gguf"
    assert "router_policy" in own
    assert set(own["router_policy"]) == set(WORKLOAD_CLASSES)
    # owner + router policy agree
    for cls in WORKLOAD_CLASSES:
        want = "LCF/CEE" if own["owner"][cls] == "lcf" else "GGUF"
        assert own["router_policy"][cls] == want


def test_ownership_is_consistent_with_scores(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    own = ownership(b)
    for cls in WORKLOAD_CLASSES:
        lcf_s = b["classes"][cls]["lcf"]["score"]
        gguf_s = b["classes"][cls]["gguf"]["score"]
        expect = "lcf" if lcf_s >= gguf_s else "gguf"
        assert own["owner"][cls] == expect


def test_benchmark_deterministic(tmp_path):
    p = _real_gguf_or_synth(tmp_path)
    b1 = benchmark(p)
    b2 = benchmark(p)
    assert b1["classes"] == b2["classes"]
    assert b1["lcf"]["false_solved"] == b2["lcf"]["false_solved"]
    assert ownership(b1) == ownership(b2)


def test_provenance_caveats_on_both_sides(tmp_path):
    b = benchmark(_real_gguf_or_synth(tmp_path))
    assert b["caveats"]["lcf"] and any("measured" in c or "decisive" in c
                                       for c in b["caveats"]["lcf"])
    assert b["caveats"]["gguf"] and any("estimated" in c
                                        for c in b["caveats"]["gguf"])


def test_real_model_when_present():
    real = os.path.join(os.path.dirname(os.path.abspath(g.__file__)),
                        "app", "models",
                        "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf")
    if not _is_materialized_gguf(real):
        pytest.skip("real GGUF model not materialized in this checkout")
    a = GgufAdapter.open(real)
    # the 0.5B qwen2: measured facts must be real (not estimated)
    assert a.disk_bytes > 100_000_000          # a real model, not a fixture
    assert a.params > 100_000_000              # 630M params from the header
    assert a.architecture == "qwen2"
    b = benchmark(real)
    assert b["gguf"]["disk_bytes"] == a.disk_bytes
    assert b["gguf"]["total_params"] == a.params


def test_smoke_falls_back_to_synthetic_when_no_model(tmp_path):
    # prove the CI-safe branch: with a synthetic (small) GGUF, the benchmark
    # still produces a full per-class breakdown with measured hardware.
    p = _synth_gguf(tmp_path)
    b = benchmark(p)
    assert b["gguf"]["disk_bytes"] == os.path.getsize(p)
    assert b["classes"]


def test_lfs_pointer_is_not_treated_as_materialized_gguf(tmp_path):
    p = tmp_path / "model.gguf"
    p.write_text(
        "version https://git-lfs.github.com/spec/v1\n"
        "oid sha256:" + "0" * 64 + "\n"
        "size 491400064\n",
        encoding="utf-8",
    )
    assert _is_materialized_gguf(str(p)) is False
