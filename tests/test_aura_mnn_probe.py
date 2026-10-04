import json
import sys

from lola_aura_engine_probe import AcceleratorState, ProbeStatus
from lola_aura_mnn_probe import MNNProbeConfig, probe_mnn


def test_mnn_presence_does_not_infer_opencl(tmp_path):
    runtime = tmp_path / "libMNN.so"; runtime.write_text("x")
    model = tmp_path / "model.mnn"; model.write_text("x")
    r = probe_mnn(MNNProbeConfig(str(runtime), str(model)))
    assert r.status == ProbeStatus.READY_FOR_BENCHMARK
    assert r.accelerator == AcceleratorState.UNKNOWN


def test_required_opencl_without_evidence_blocks(tmp_path):
    runtime = tmp_path / "libMNN.so"; runtime.write_text("x")
    model = tmp_path / "model.mnn"; model.write_text("x")
    r = probe_mnn(MNNProbeConfig(str(runtime), str(model), require_opencl=True))
    assert r.status == ProbeStatus.PROBE_BLOCKED


def test_explicit_opencl_evidence_admits_benchmark(tmp_path):
    runtime = tmp_path / "libMNN.so"; runtime.write_text("x")
    model = tmp_path / "model.mnn"; model.write_text("x")
    payload = json.dumps({"accelerator":"AVAILABLE","backend":"OpenCL","version":"mnn-test"})
    cmd = (sys.executable, "-c", f"print({payload!r})")
    r = probe_mnn(MNNProbeConfig(str(runtime), str(model), cmd, True))
    assert r.status == ProbeStatus.READY_FOR_BENCHMARK
    assert r.backend == "OpenCL"
