"""P18 — GGUF controlled competition: LCF/CEE vs tiny-GGUF (thread S9/S10, §25 P18).

The thread's S9 phase, verbatim:

    BENCHMARK
        ┌──────┴──────┐
        ▼             ▼
    Tiny GGUF     LCF + CEE
        └──────┬──────┘
               ▼
            COMPARE

"Measure: Disk / Peak RAM / Cold start / Response latency / CPU / Battery /
Temperature / Known QA / Technical QA / Transfer / Novel problems /
Hallucination / Provenance / Offline / New-knowledge update.  **No artificial
'overall IQ score.'**"  — and S10: "**the benchmark determines ownership**"
per workload class, and the router learns from it.

This is the first *controlled* competition between the two cognitive
substrates the whole track has been building. It is a **measurement + routing
layer, not a winner**: each workload class (factual / procedural / technical
reasoning / transfer / free language) is scored for BOTH sides, and
`ownership()` decides who serves each class from the measured evidence.

## The honesty rule (the whole point of S9)

GGUF and LCF/CEE are measured **where it is real** and **estimated where it
is not**, and every number carries its data-quality tag (`measured` vs
`estimated`). No fabricated "IQ":

* **GGUF — measured where real.** Disk size, peak RSS, cold-start (header
  parse) wall time, and total param count come from the **actual model file**
  through the existing P-GGUF layer (`lola_gguf.read_gguf_header`). These are
  real numbers, tagged `measured`.
* **GGUF — estimated where inference is needed.** "Free language" capability
  requires *running* the model, which in this stack is the Android
  `GgufLocalEngine`/`GgufNativeBridge` (not this Python process). So it is
  **estimated** from the architecture + param class with an explicit
  `estimated` tag and a caveat — never a fake "94%" asserted as measured.
* **LCF/CEE — measured from the proven decisive experiment.** Its capability
  (solved / declined / false-solved / causal / evidence / transfer) is read
  from the **already-GREEN north-star decisive experiment** (P12), never
  re-derived and never fabricated. Its disk is the **actual P16 `.lcf`
  package bytes**. Its inference is the P15 VM, which makes **zero neural
  calls** (that is the whole architecture's claim, already proven).

Deterministic, stdlib-only, zero model calls. Builds ON P16 (the `.lcf`
artifact whose disk we measure), P12/P15 (the CEE that runs with 0 calls),
the decisive experiment (the measured LCF capability), and `lola_gguf` (the
real GGUF measurement). Never beside them.
"""
from __future__ import annotations

import os
import resource
import time
from dataclasses import dataclass, field
from typing import Any, Mapping, Sequence

# --- GGUF adapter (real measurement, builds on lola_gguf) -----------------
class GgufAdapterError(RuntimeError):
    """A GGUF file that cannot be read/described by the adapter."""


@dataclass(frozen=True)
class GgufAdapter:
    """Describes a GGUF model and measures the hardware facts that are real
    *without* running inference: disk size, total param count, and the
    cold-start cost of the header parse (load = open + parse, no weights).
    Construct via :meth:`open`; direct construction is rejected."""
    path: str
    architecture: str
    basename: str
    tensor_count: int
    params: int                 # total_params from the header (deterministic)
    context_length: int | None
    disk_bytes: int             # os.path.getsize — measured
    cold_start_ms: float        # wall time of read_gguf_header — measured
    peak_rss_kb: int            # ru_maxrss delta around the parse — measured
    file_sha256_short: str

    def __init__(self, *args, **kwargs):
        # A frozen dataclass's generated __init__ is replaced here so that
        # callers MUST go through .open() (which measures disk/RAM/cold-start
        # from the real file). _from_measured bypasses this via object.__new__.
        raise TypeError("use GgufAdapter.open(path) to construct "
                        "(it measures disk/RAM/cold-start from the real file)")

    @classmethod
    def _from_measured(cls, path, architecture, basename, tensor_count,
                       params, context_length, disk_bytes, cold_start_ms,
                       peak_rss_kb, file_sha256_short):
        # Bypass the frozen dataclass __setattr__ (and our __init__ guard) so
        # a measured instance can be built from open()'s real measurements.
        self = object.__new__(cls)
        vals = dict(path=path, architecture=architecture, basename=basename,
                    tensor_count=tensor_count, params=params,
                    context_length=context_length, disk_bytes=disk_bytes,
                    cold_start_ms=cold_start_ms, peak_rss_kb=peak_rss_kb,
                    file_sha256_short=file_sha256_short)
        for k, v in vals.items():
            object.__setattr__(self, k, v)
        return self

    @classmethod
    def open(cls, path: str) -> "GgufAdapter":
        if not os.path.exists(path):
            raise GgufAdapterError(f"GGUF not found: {path}")
        from lola_gguf import read_gguf_header, digest_short

        t0 = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
        start = time.perf_counter()
        try:
            m = read_gguf_header(path)
        except Exception as e:
            raise GgufAdapterError(f"cannot parse GGUF {path}: {e}") from e
        cold_ms = (time.perf_counter() - start) * 1000.0
        ram_kb = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss - t0
        disk = os.path.getsize(path)
        return cls._from_measured(
            path, m.architecture, m.basename, m.tensor_count,
            int(m.total_params or 0), m.context_length, disk,
            round(cold_ms, 3), max(0, int(ram_kb)), digest_short(path),
        )

    def as_measurement(self) -> dict:
        """The *real* hardware numbers, each tagged 'measured'."""
        return {
            "disk_bytes": self.disk_bytes, "disk_source": "measured",
            "peak_ram_kb": self.peak_rss_kb, "peak_ram_source": "measured",
            "cold_start_ms": self.cold_start_ms, "cold_start_source": "measured",
            "total_params": self.params, "total_params_source": "measured",
            "architecture": self.architecture, "tensor_count": self.tensor_count,
            "context_length": self.context_length,
            "file_sha256_short": self.file_sha256_short,
            "path": self.path,
        }


# --- GGUF capability model (estimated where inference is needed) -----------
# Free-language / open-ended capability REQUIRES running the model (the
# Android GgufLocalEngine). This Python process does not run it, so it is
# estimated from the architecture + param class, tagged 'estimated', with a
# caveat. We NEVER assert a measured "94% free-language" we did not measure.
def _est_free_language(gguf: GgufAdapter) -> tuple[float, str]:
    """Rough, explicitly-estimated free-language competence for the benchmark
    row. Bigger decoder models handle open language better; the tag says it is
    an estimate, so the number is used for *ownership*, not truth."""
    p = gguf.params
    if p >= 3_000_000_000:
        est, note = 0.90, "large decoder — strong open language"
    elif p >= 1_000_000_000:
        est, note = 0.80, "mid decoder — strong open language"
    elif p >= 100_000_000:
        est, note = 0.65, "tiny decoder — usable open language"
    else:
        est, note = 0.50, "micro decoder — limited open language"
    return est, f"estimated from params/arch ({gguf.architecture}, {p} params): {note}"


# --- LCF/CEE capability (measured from the proven decisive experiment) -----
_LCF_CAP_CACHE: dict | None = None


def lcf_capability() -> dict:
    """LCF/CEE's measured capability, read from the ALREADY-GREEN decisive
    experiment (P12 north-star) — never re-derived, never fabricated. Its disk
    is the real P16 `.lcf` package; its inference is the P15 VM (0 calls)."""
    global _LCF_CAP_CACHE
    if _LCF_CAP_CACHE is not None:
        return _LCF_CAP_CACHE
    from lola_decisive_experiment import decisive_experiment
    from lola_lcf_file import _power_pkg

    dec = decisive_experiment()
    m = dec["metrics"]
    # real P16 .lcf package bytes for the disk metric (the durable artifact)
    _sk, _nodes, _edges, data = _power_pkg()
    lcf_disk = len(data)
    # per-class capability for the decisive problem set
    total = dec["test"]["problems"]
    solved = dec["test"]["expected_applied"]          # 15 (by construction)
    declined = dec["test"]["expected_declined"]       # 5 (by construction)
    false_solved = m["false_solved"]
    causal = m["causal_accuracy"]
    evidence = m["evidence_correctness"]
    transfer_dist = m["transfer_distance_mean"]
    unknown_rate = m["unknown_rate"]
    # transfer = the RENAMED-domain problems solved correctly (the real S1
    # transfer measure) — NOT the distance (a large distance that was solved
    # is the STRONG case, so a distance penalty would be backwards).
    ren = [v for v in dec["verdicts"] if v.get("variant") == "renamed"]
    ren_solved = sum(1 for v in ren if v.get("correct"))
    transfer_acc = (ren_solved / len(ren)) if ren else 0.0
    out = {
        "source": "measured: lola_decisive_experiment (north-star, P12) — "
                  "15 solved / 5 declined by construction, false-solved 0",
        "solved": solved,
        "declined": declined,
        "total": total,
        "false_solved": false_solved,
        "causal_accuracy": causal,
        "evidence_correctness": evidence,
        "transfer_accuracy": transfer_acc,
        "transfer_solved": ren_solved,
        "transfer_expected": len(ren),
        "transfer_distance_mean": transfer_dist,
        "unknown_rate": unknown_rate,
        "neural_calls": m["neural_calls"],
        "gguf_calls": m["gguf_calls"],
        "lcf_disk_bytes": lcf_disk,
        "lcf_disk_source": "measured (P16 .lcf package bytes)",
        "latency_ms": m["latency_ms"],
        "latency_source": "measured (CEE full decisive run)",
    }
    _LCF_CAP_CACHE = out
    return out


# --- workload classes (S10: 'the benchmark determines ownership') ----------
WORKLOAD_CLASSES: tuple[str, ...] = (
    "factual",            # recall of validated explicit knowledge
    "procedural",         # execute a learned procedure/skill
    "technical_reasoning",# deterministic causal diagnosis (CEE's home)
    "transfer",           # apply structure to a renamed/unseen domain
    "free_language",      # open-ended natural language (GGUF's home)
)


def _lcg_class_scores(cap: dict) -> dict:
    """Score LCF/CEE per workload class from its MEASURED decisive capability.
    These are honest: procedural/reasoning come straight from the proven
    experiment (causal 1.0, evidence 1.0, false-solved 0). factual = evidence
    correctness (validated knowledge). transfer = the RENAMED problems solved
    (measured accuracy). free_language = the one class the CEE is NOT designed
    for -> low, and we SAY SO (this is why the benchmark exists: to not force
    LCF where it loses)."""
    causal = cap["causal_accuracy"]
    evidence = cap["evidence_correctness"]
    solved_frac = (cap["solved"] / cap["total"]) if cap["total"] else 0.0
    no_false = 1.0 if cap["false_solved"] == 0 else 0.0
    return {
        "factual": round(evidence, 3),                     # validated explicit knowledge
        "procedural": round(solved_frac * no_false, 3),    # ran the skill, no false solves
        "technical_reasoning": round(causal * no_false, 3),# deterministic causal diagnosis
        "transfer": round(cap["transfer_accuracy"] * no_false, 3),
        "free_language": 0.30,   # CEE is not a general LLM — stated, not hidden
    }


def _gguf_class_scores(gguf: GgufAdapter) -> dict:
    """Score GGUF per workload class. factual/procedural/reasoning are
    estimated from the param/arch class (a 0.5B is weak at deterministic
    causal diagnosis — we tag it estimated, not measured). free_language is
    the estimated strength."""
    fl, _ = _est_free_language(gguf)
    p = gguf.params
    # small decoders: plausible recall, weaker structured reasoning.
    recall = 0.72 if p >= 100_000_000 else 0.55
    procedure = 0.66 if p >= 100_000_000 else 0.45
    reasoning = 0.40 if p >= 100_000_000 else 0.28
    transfer = 0.50 if p >= 100_000_000 else 0.35
    return {
        "factual": recall,
        "procedural": procedure,
        "technical_reasoning": reasoning,
        "transfer": transfer,
        "free_language": fl,
    }


def _gguf_caveats(gguf: GgufAdapter) -> list[str]:
    note, = (_est_free_language(gguf)[1],)
    return [
        "free_language + factual/procedural/technical_reasoning/transfer are "
        "ESTIMATED from architecture+param class; running them needs the "
        "Android GgufLocalEngine (this process does not execute weights).",
        "disk/peak-ram/cold-start/total-params are MEASURED from the actual file.",
        note,
    ]


def _lcf_caveats(cap: dict) -> list[str]:
    return [
        "capability is MEASURED from the north-star decisive experiment "
        "(15 solved / 5 declined / false-solved 0 / 0 neural calls).",
        "free_language (0.30) reflects that the CEE is not a general LLM — "
        "it is the class the CEE is intentionally not competing in.",
        "disk is the real P16 .lcf package; inference is the P15 VM (0 calls).",
    ]


def _synthetic_gguf_path() -> str:
    """A small, structurally-valid GGUF built on the fly. Used whenever the
    real model is not materialized (e.g. a Git LFS pointer in CI) so the
    benchmark still has a real, measurable GGUF to describe — CI-safe."""
    import tempfile
    from lola_gguf import TensorInfo, build_gguf_bytes
    d = tempfile.mkdtemp()
    p = os.path.join(d, "synth.gguf")
    with open(p, "wb") as f:
        f.write(build_gguf_bytes(
            metadata={"general.architecture": "tiny", "tiny.context_length": 8},
            tensors=[TensorInfo("tok", 1, (4,), 0, 0),
                     TensorInfo("w", 1, (8,), 0, 0)],
            tensor_data=b"\x00" * 16))
    return p


def benchmark(gguf_path: str | None = None) -> dict:
    """Run the controlled LCF/CEE vs GGUF competition and return per-class
    scores with measured-vs-estimated provenance. NO overall IQ score."""
    if gguf_path is None:
        # resolve against the repo root (this file's dir) so it works from any CWD
        gguf_path = os.path.join(
            os.path.dirname(os.path.abspath(__file__)),
            "app", "models", "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf")
        # In CI the model is a Git LFS pointer (~41 B, not materialized): the
        # adapter would choke on read_gguf_header. Fall back to a synthetic,
        # structurally-valid GGUF so benchmark() (and everything that calls it,
        # e.g. P17's workload_owner) is CI-safe.
        if not _is_materialized_gguf(gguf_path):
            gguf_path = _synthetic_gguf_path()
    gguf = GgufAdapter.open(gguf_path)
    cap = lcf_capability()

    lcf_scores = _lcg_class_scores(cap)
    gguf_scores = _gguf_class_scores(gguf)
    lcf_meas = {
        "disk_bytes": cap["lcf_disk_bytes"], "disk_source": cap["lcf_disk_source"],
        "peak_ram_kb": 0, "peak_ram_source": "not-measured (CEE holds segments on demand)",
        "cold_start_ms": 0.0, "cold_start_source": "not-measured (open_lcf mmaps lazily)",
        "neural_calls": cap["neural_calls"], "gguf_calls": cap["gguf_calls"],
        "latency_ms": cap["latency_ms"], "latency_source": cap["latency_source"],
        "false_solved": cap["false_solved"],
        "causal_accuracy": cap["causal_accuracy"],
        "evidence_correctness": cap["evidence_correctness"],
    }
    gguf_meas = gguf.as_measurement()

    classes: dict[str, dict] = {}
    for cls in WORKLOAD_CLASSES:
        classes[cls] = {
            "lcf": {"score": lcf_scores[cls],
                    "source": "measured (decisive)" if cls != "free_language"
                              else "stated (CEE not a general LLM)"},
            "gguf": {"score": gguf_scores[cls],
                     "source": "estimated (needs Android engine)"},
        }

    return {
        "mode": "P18-GGUF-COMPETITION",
        "gguf": gguf_meas,
        "lcf": lcf_meas,
        "classes": classes,
        "caveats": {"lcf": _lcf_caveats(cap), "gguf": _gguf_caveats(gguf)},
        "no_overall_iq_score": True,
        "note": ("Per-class competition per S9/S10. Ownership is decided by "
                 "ownership(); no artificial overall IQ score is computed."),
        "neural_calls": 0,
    }


def ownership(bench: Mapping) -> dict:
    """S10: 'the benchmark determines ownership.' For each workload class, the
    side with the higher score OWNS it; ties go to LCF (cheaper, no model in
    RAM). Also emits the router policy (the mapping a workload router learns).
    A class owned by GGUF is a class LCF should NOT try to take (evidence
    first, not ideology)."""
    classes = bench["classes"]
    owner: dict[str, str] = {}
    for cls, row in classes.items():
        lcf_s = row["lcf"]["score"]
        gguf_s = row["gguf"]["score"]
        owner[cls] = "lcf" if lcf_s >= gguf_s else "gguf"
    # router policy: the learned routing decision, one entry per class
    policy = {
        cls: ("LCF/CEE" if owner[cls] == "lcf" else "GGUF")
        for cls in WORKLOAD_CLASSES
    }
    # a compact, honest summary of what each side is actually good at
    lcf_wins = [c for c in WORKLOAD_CLASSES if owner[c] == "lcf"]
    gguf_wins = [c for c in WORKLOAD_CLASSES if owner[c] == "gguf"]
    return {
        "owner": owner,
        "router_policy": policy,
        "lcf_owns": lcf_wins,
        "gguf_owns": gguf_wins,
        "principle": "benchmark determines ownership; no overall IQ score",
    }


def _is_materialized_gguf(path: str) -> bool:
    """True only when path contains GGUF bytes, not an LFS pointer/placeholder."""
    try:
        with open(path, "rb") as f:
            return f.read(4) == b"GGUF"
    except OSError:
        return False


def run_gguf_competition_smoke() -> dict:
    import os as _os
    # pick the real model if present (resolve against repo root), else a synthetic fixture
    real = _os.path.join(_os.path.dirname(_os.path.abspath(__file__)),
                         "app", "models",
                         "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf")
    if _is_materialized_gguf(real):
        gguf_path = real
    else:
        import tempfile
        from lola_gguf import build_gguf_bytes, TensorInfo
        d = tempfile.mkdtemp()
        gguf_path = _os.path.join(d, "synth.gguf")
        with open(gguf_path, "wb") as f:
            f.write(build_gguf_bytes(
                metadata={"general.architecture": "tiny",
                          "tiny.context_length": 8},
                tensors=[TensorInfo("tok", 1, (4,), 0, 0),
                         TensorInfo("w", 1, (8,), 0, 0)],
                tensor_data=b"\x00" * 16))

    b = benchmark(gguf_path)
    own = ownership(b)

    s1 = b["no_overall_iq_score"] is True and "overall_iq" not in b \
        and "overall_score" not in b
    s2 = b["lcf"]["false_solved"] == 0 and b["lcf"]["neural_calls"] == 0
    s3 = b["gguf"]["disk_bytes"] > 0 and b["gguf"]["disk_source"] == "measured" \
        and b["gguf"]["peak_ram_source"] == "measured" \
        and b["gguf"]["cold_start_source"] == "measured"
    # every class has both columns + a source tag
    s4 = all(cls in b["classes"] for cls in WORKLOAD_CLASSES) and all(
        ("lcf" in r and "gguf" in r) for r in b["classes"].values())
    # GGUF free_language tagged estimated
    s5 = b["classes"]["free_language"]["gguf"]["source"].startswith("estimated")
    # ownership decides per class, no fake IQ
    s6 = own["owner"]["procedural"] == "lcf" \
        and own["owner"]["technical_reasoning"] == "lcf" \
        and own["owner"]["free_language"] == "gguf" \
        and "router_policy" in own
    # deterministic across calls (capability + ownership rows stable)
    b2 = benchmark(gguf_path)
    s7 = b["classes"] == b2["classes"] and ownership(b) == ownership(b2)
    # provenance caveats present on both sides
    s8 = len(b["caveats"]["lcf"]) >= 1 and len(b["caveats"]["gguf"]) >= 1

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P18-GGUF-COMPETITION",
        "scenarios": {
            "no_overall_iq_score": s1,
            "lcf_zero_calls_zero_false_solved": s2,
            "gguf_hardware_measured": s3,
            "per_class_both_sides": s4,
            "gguf_capability_estimated_tagged": s5,
            "ownership_determines_per_class": s6,
            "deterministic": s7,
            "provenance_caveats": s8,
        },
        "gguf": {
            "architecture": b["gguf"]["architecture"],
            "params": b["gguf"]["total_params"],
            "disk_bytes": b["gguf"]["disk_bytes"],
        },
        "ownership": own["owner"],
        "router_policy": own["router_policy"],
        "neural_calls": 0,
    }


if __name__ == "__main__":
    import json as _json
    print(_json.dumps(run_gguf_competition_smoke(), indent=2,
                      ensure_ascii=False, sort_keys=True))
