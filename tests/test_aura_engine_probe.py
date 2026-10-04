import json
import os
import sys
import time

from lola_aura_engine_probe import (
    AcceleratorState, EngineProbeConfig, ProbeStatus, benchmark_admitted,
    probe_engine, probe_fingerprint,
)


def test_missing_required_runtime_or_model_blocks(tmp_path):
    model = tmp_path / "model.mnn"; model.write_bytes(b"x")
    r = probe_engine(EngineProbeConfig("e", str(tmp_path / "missing"), str(model)), use_cache=False)
    assert r.status == ProbeStatus.PROBE_BLOCKED
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    r = probe_engine(EngineProbeConfig("e", str(runtime), str(tmp_path / "missing-model")), use_cache=False)
    assert r.status == ProbeStatus.PROBE_BLOCKED


def test_present_structure_is_ready_but_accelerator_remains_unknown(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model.mnn"; model.write_bytes(b"123")
    r = probe_engine(EngineProbeConfig("e", str(runtime), str(model)), use_cache=False)
    assert r.status == ProbeStatus.READY_FOR_BENCHMARK
    assert r.accelerator == AcceleratorState.UNKNOWN
    assert r.model_bytes == 3
    assert benchmark_admitted(r)


def test_explicit_backend_json_can_report_accelerator(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model"; model.write_text("x")
    payload = json.dumps({"accelerator":"AVAILABLE","backend":"OpenCL","version":"3"})
    cmd = (sys.executable, "-c", f"print({payload!r})")
    r = probe_engine(EngineProbeConfig("e", str(runtime), str(model), backend_probe_command=cmd, require_accelerator=True), use_cache=False)
    assert r.status == ProbeStatus.READY_FOR_BENCHMARK
    assert r.accelerator == AcceleratorState.AVAILABLE
    assert r.backend == "OpenCL"


def test_malformed_backend_never_becomes_available(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model"; model.write_text("x")
    cmd = (sys.executable, "-c", "print('not-json')")
    r = probe_engine(EngineProbeConfig("e", str(runtime), str(model), backend_probe_command=cmd, require_accelerator=True), use_cache=False)
    assert r.status == ProbeStatus.PROBE_BLOCKED
    assert r.accelerator == AcceleratorState.UNKNOWN


def test_timeout_is_bounded_and_blocked(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model"; model.write_text("x")
    cmd = (sys.executable, "-c", "import time; time.sleep(2)")
    r = probe_engine(EngineProbeConfig("e", str(runtime), str(model), backend_probe_command=cmd, timeout_seconds=0.05), use_cache=False)
    assert r.status == ProbeStatus.PROBE_BLOCKED
    assert "timeout" in r.diagnostic


def test_fingerprint_changes_when_model_metadata_changes(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model"; model.write_text("a")
    cfg = EngineProbeConfig("e", str(runtime), str(model))
    a = probe_fingerprint(cfg)
    model.write_text("changed")
    os.utime(model, None)
    b = probe_fingerprint(cfg)
    assert a != b
