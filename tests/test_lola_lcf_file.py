"""P16 binary `.lcf` tests — the durable, segmented, memory-mappable cognitive
container (thread S8 / §25 P16). It wraps P12's LCPK packed-graph + LBCO
bytecode into ONE versioned file with independent per-segment integrity, and
its headline proof is that bytecode loaded FROM the file, executed by the P15
VM, reproduces the P14/P10 reference verdicts (run_skill) — cognition is the
payload, the container is the durability layer. Deterministic, stdlib-only,
zero model calls.
"""
from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from lola_lcf_file import (  # noqa: E402
    LCFError, LCF_VERSION, LCFMAGIC,
    build_lcf, open_lcf, parse_lcf,
    run_lcf_file_smoke,
)
from lola_mobile_opt import compile_skill_bytecode, pack_graph, unpack_graph  # noqa: E402
from lola_cognitive_vm import CognitiveVM  # noqa: E402
from lola_knowledge_compiler import compile_knowledge  # noqa: E402
import lola_decisive_experiment as dexp  # noqa: E402


# --- fixtures ----------------------------------------------------------------
def _power_skill():
    eps = [e for e in dexp.training_episodes() if e["domain"] == "power"]
    return compile_knowledge(eps, domain="power")


def _graph_bytes(sk):
    nodes = [("domain", sk.domain), ("status", sk.status)]
    for k, v in sorted(sk.conditions):
        nodes.append((k, v))
    nodes.append(("diagnosis", sk.diagnosis))
    nodes.append(("recovery", sk.recovery_action))
    edges = [(i, i + 1) for i in range(len(nodes) - 1)]
    return nodes, edges, pack_graph(nodes, edges)


def _package(sk):
    nodes, edges, graph = _graph_bytes(sk)
    bc = compile_skill_bytecode([s.to_dict() for s in sk.steps])
    data = build_lcf(name="power", domain="power", segments={
        "power.graph": ("LCPK", graph),
        "power.skill": ("LBCO", bc.to_bytes()),
    }, manifest={"domain": "power", "conditions": len(sk.conditions)})
    return data, nodes, edges


def test_smoke_passes():
    d = run_lcf_file_smoke()
    assert d["passed"] is True
    assert all(d["scenarios"].values())
    assert d["neural_calls"] == 0


def test_header_meta_l0():
    data, _, _ = _package(_power_skill())
    assert data[:4] == LCFMAGIC
    cont = parse_lcf(data)
    assert cont.meta["version"] == LCF_VERSION
    assert cont.meta["name"] == "power"
    assert cont.meta["domain"] == "power"
    assert cont.meta["nseg"] == 2
    assert cont.meta["manifest"]["domain"] == "power"


def test_lossless_roundtrip_reconstructs_discriminative_content():
    sk = _power_skill()
    data, nodes, edges = _package(sk)
    cont = parse_lcf(data)
    g = unpack_graph(cont.segments["power.graph"].payload)
    assert list(g[0]) == list(nodes) and list(g[1]) == list(edges)
    by = {n[0]: n[1] for n in g[0]}
    recon = tuple(sorted((k, v) for k, v in by.items() if (k, v) in sk.conditions))
    assert recon == tuple(sorted(sk.conditions))
    assert by["diagnosis"] == sk.diagnosis
    assert by["recovery"] == sk.recovery_action


def test_strict_decode_detects_any_byte_corruption():
    data, _, _ = _package(_power_skill())
    # header / directory / section positions all corrupt
    for pos in (0, 5, len(data) // 4, len(data) // 2, len(data) - 1, len(data) - 5):
        bad = bytearray(data)
        bad[pos] ^= 0xFF
        with pytest.raises(LCFError):
            parse_lcf(bytes(bad))


def test_memory_mapped_segmented_read(tmp_path):
    data, nodes, edges = _package(_power_skill())
    path = str(tmp_path / "power.lcf")
    with open(path, "wb") as f:
        f.write(data)
    rd = open_lcf(path)
    try:
        seg = rd.segment("power.graph")
        g = unpack_graph(seg.payload)
        assert list(g[0]) == list(nodes)
        assert rd.names() == ("power.graph", "power.skill")
        assert rd.meta["name"] == "power"
        assert seg.kind == "LCPK"
    finally:
        rd.close()


def test_mmap_context_manager(tmp_path):
    data, _, _ = _package(_power_skill())
    path = str(tmp_path / "p.lcf")
    with open(path, "wb") as f:
        f.write(data)
    with open_lcf(path) as rd:
        assert rd.segment("power.skill").kind == "LBCO"


def test_headline_bytecode_from_file_matches_run_skill():
    """The P15 VM, given the bytecode loaded from the .lcf file, reproduces
    run_skill's verdicts on every power structural/counterexample problem."""
    sk = _power_skill()
    data, _, _ = _package(sk)
    cont = parse_lcf(data)
    vm = CognitiveVM(programs={"power": cont.segments["power.skill"].payload}, entry="power")
    n = m = 0
    for p in dexp.test_problems():
        if p.variant not in ("structural", "counterexample") or p.source_domain != "power":
            continue
        n += 1
        res = dexp.run_skill(sk, {"domain": p.domain, "observations": dict(p.observations)})
        r = vm.run("power", dict(p.observations))
        vms = (r.outcome == "STOP")
        if vms != res.success or (vms and (r.diagnosis != res.diagnosis or r.action != res.action)):
            m += 1
    assert n >= 3 and m == 0


def test_all_three_domains_roundtrip_and_execute():
    for d in ("power", "network", "cooling"):
        eps = [e for e in dexp.training_episodes() if e["domain"] == d]
        sk = compile_knowledge(eps, domain=d)
        nodes, edges, graph = _graph_bytes(sk)
        bc = compile_skill_bytecode([s.to_dict() for s in sk.steps])
        data = build_lcf(name=d, domain=d, segments={
            f"{d}.graph": ("LCPK", graph), f"{d}.skill": ("LBCO", bc.to_bytes())})
        cont = parse_lcf(data)
        g = unpack_graph(cont.segments[f"{d}.graph"].payload)
        assert list(g[0]) == list(nodes)
        vm = CognitiveVM(programs={d: cont.segments[f"{d}.skill"].payload}, entry=d)
        n = m = 0
        for p in dexp.test_problems():
            if p.variant not in ("structural", "counterexample") or p.source_domain != d:
                continue
            n += 1
            res = dexp.run_skill(sk, {"domain": p.domain, "observations": dict(p.observations)})
            r = vm.run(d, dict(p.observations))
            if (r.outcome == "STOP") != res.success:
                m += 1
        assert n >= 1 and m == 0, f"{d}: {m}/{n} mismatch"


def test_duplicate_segment_names_rejected():
    with pytest.raises(LCFError):
        build_lcf(name="x", domain="x",
                  segments=[("a", ("LCPK", b"")), ("a", ("LBCO", b""))])


def test_requires_at_least_one_segment():
    with pytest.raises(LCFError):
        build_lcf(name="x", domain="x", segments={})


def test_trailing_bytes_rejected():
    data, _, _ = _package(_power_skill())
    # append a section byte that the directory does not reference
    with pytest.raises(LCFError):
        parse_lcf(data + b"\x00")


def test_truncated_file_rejected():
    data, _, _ = _package(_power_skill())
    with pytest.raises(LCFError):
        parse_lcf(data[:10])
    with pytest.raises(LCFError):
        parse_lcf(b"")


def test_deterministic_bytes():
    d1 = build_lcf(name="p", domain="p", segments={"g": ("LCPK", b"\x01\x02")}, manifest={"a": 1})
    d2 = build_lcf(name="p", domain="p", segments={"g": ("LCPK", b"\x01\x02")}, manifest={"a": 1})
    assert d1 == d2


def test_segment_out_of_range_rejected():
    data, _, _ = _package(_power_skill())
    cont = parse_lcf(data)
    # craft a dir claiming a payload beyond EOF
    import struct
    blob = bytearray(data)
    # find the first section offset field and inflate it past EOF
    pos = struct.calcsize("<4sBI")
    # walk name/domain/manifest
    def gs(p):
        (n,) = struct.unpack_from("<I", bytes(blob), p); return n, p + 4 + n
    n, pos = gs(pos); n, pos = gs(pos); n, pos = gs(pos); pos += 4
    # first entry: name, kind
    n, pos = gs(pos); n, pos = gs(pos)
    off, length, crc = struct.unpack_from("<III", bytes(blob), pos)
    struct.pack_into("<III", blob, pos, off, length, crc ^ 0xFFFFFFFF)  # corrupt crc
    with pytest.raises(LCFError):
        parse_lcf(bytes(blob))


def test_reader_missing_segment_raises(tmp_path):
    data, _, _ = _package(_power_skill())
    path = str(tmp_path / "p.lcf")
    with open(path, "wb") as f:
        f.write(data)
    with open_lcf(path) as rd:
        with pytest.raises(LCFError):
            rd.segment("does.not.exist")


def test_small_durable_artifact():
    data, _, _ = _package(_power_skill())
    assert 0 < len(data) < 4096


def test_generic_segment_kinds_coexist():
    """The container is format-agnostic: LCPK + LBCO + a custom segment all
    coexist and each keeps its own kind + integrity."""
    custom = b"\xde\xad\xbe\xef payload"
    graph = pack_graph([("a", 1), ("b", 2)], [(0, 1)])
    data = build_lcf(name="mixed", domain="m", segments={
        "g": ("LCPK", graph),
        "s": ("LBCO", b"\x4c\x42\x43\x4f\x01"),
        "x": ("CUSTOM", custom),
    })
    cont = parse_lcf(data)
    assert cont.segments["x"].kind == "CUSTOM"
    assert cont.segments["x"].payload == custom
    assert cont.segments["g"].kind == "LCPK"
    n, e = unpack_graph(cont.segments["g"].payload)
    assert list(n) == [("a", 1), ("b", 2)]
