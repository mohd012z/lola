"""Tiny encoder — section 19's first (and only required) neural-introduction
step. Encodes a GapPackage into a bounded, deterministic token stream and
produces the measure set the thread mandates:

    neural_calls, tokens, latency, RAM, energy

Design:
  * The encoder itself is ZERO-neural (a deterministic tokenizer over the
    canonical package dict). The actual "neural" step is a caller-provided
    seam in lola_neural_fallback; this module only bounds and measures.
  * Bounded: a hard `max_tokens` truncates the stream (fail-closed:
    `truncated=True`), so a pathological gap cannot balloon the context.
  * Measured deterministically: latency/energy are pure functions of token
    count (injected constants), RAM is the canonical-JSON byte size — no wall
    clock, no hardware, reproducible across runs.
"""
from __future__ import annotations
from dataclasses import dataclass
from lola_gap_package import GapPackage

# Deterministic cost model (injected constants — this is a simulation).
_J_PER_TOKEN = 2e-4      # joules per token (placeholder model)
_MS_PER_TOKEN = 1.5      # ms per token (placeholder model)


def _tokenize(d: dict) -> list[str]:
    """Bounded deterministic tokenization of the canonical package dict.

    Tokens are the sorted leaf values plus structural markers; this keeps the
    stream wording-invariant and reproducible. (A real tiny encoder would map
    this to an embedding here — the seam is what makes that swappable.)
    """
    toks: list[str] = []

    def walk(node, depth=0):
        prefix = "·" * depth
        if isinstance(node, dict):
            for k in sorted(node):
                toks.append(f"{prefix}{k}")
                walk(node[k], depth + 1)
        elif isinstance(node, (list, tuple)):
            for i, item in enumerate(node):
                toks.append(f"{prefix}[{i}]")
                walk(item, depth + 1)
        else:
            toks.append(f"{prefix}{node}")

    walk(d)
    return toks


@dataclass(frozen=True)
class EncoderOutput:
    tokens: int
    token_stream: tuple[str, ...]
    truncated: bool
    latency_ms: float
    ram_bytes: int
    energy_joules: float


def encode_gap_package(gp: GapPackage, *, max_tokens: int = 512) -> EncoderOutput:
    """Encode a GapPackage into a bounded token stream + deterministic measures.

    `tokens` counts the stream (after the max_tokens bound). `latency_ms` and
    `energy_joules` are pure functions of the token count; `ram_bytes` is the
    canonical-JSON byte size of the package (what crosses into the encoder).
    """
    if max_tokens < 1:
        raise ValueError("max_tokens must be >= 1")
    full = _tokenize(gp.to_dict())
    truncated = len(full) > max_tokens
    stream = tuple(full[:max_tokens])
    ram_bytes = len(gp.to_json().encode("utf-8"))
    latency_ms = round(len(stream) * _MS_PER_TOKEN, 6)
    energy_joules = round(len(stream) * _J_PER_TOKEN, 9)
    return EncoderOutput(tokens=len(stream), token_stream=stream,
                         truncated=truncated, latency_ms=latency_ms,
                         ram_bytes=ram_bytes, energy_joules=energy_joules)


def run_tiny_encoder_smoke() -> dict:
    gp = GapPackage(goal="diagnose pump", known=("pump_abnormal",),
                    unknown=("cause",), constraints={"max_retries": 2},
                    evidence=("e1", "e2"), failed_attempts=("f1",),
                    requested_capability="generate_causal_hypotheses", number=3)
    out = encode_gap_package(gp)
    s1 = out.tokens > 0 and out.truncated is False
    # bounded: forcing max_tokens=2 must truncate and cap the count
    out2 = encode_gap_package(gp, max_tokens=2)
    s2 = out2.truncated is True and out2.tokens == 2
    # deterministic: identical measures across calls
    s3 = encode_gap_package(gp) == out
    # measures are monotone in content: a bigger package encodes more tokens
    gp_big = GapPackage(goal="diagnose pump", known=("a", "b", "c", "d", "e"),
                        unknown=("x", "y"), evidence=("e1", "e2", "e3", "e4"),
                        requested_capability="generate_causal_hypotheses", number=3)
    s4 = encode_gap_package(gp_big).tokens > out.tokens
    # measures present and positive
    s5 = out.latency_ms > 0 and out.ram_bytes > 0 and out.energy_joules > 0
    passed = all([s1, s2, s3, s4, s5])
    return {
        "passed": passed,
        "mode": "P9-TINY-ENCODER",
        "scenarios": {
            "encodes_with_measures": s1,
            "bounded_truncation": s2,
            "deterministic": s3,
            "monotone_in_content": s4,
            "positive_measures": s5,
        },
        "tokens": out.tokens,
        "truncated": out.truncated,
        "latency_ms": out.latency_ms,
        "ram_bytes": out.ram_bytes,
        "energy_joules": out.energy_joules,
        "neural_calls": 0,  # the encoder itself makes no neural call
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_tiny_encoder_smoke(), indent=2, sort_keys=True))
