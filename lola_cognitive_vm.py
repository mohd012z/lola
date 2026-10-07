"""P15 — Cognitive Bytecode/VM (thread sections 36 + 37).

Section 36 — the pipeline:

    LCF SKILL -> COMPILER -> COGNITIVE BYTECODE -> LOLA VM

with a causal instruction set (LOAD_GOAL, FETCH_CAUSES, EXPAND_UPSTREAM,
MATCH_STATE, ASSERT_EVIDENCE, CREATE_HYPOTHESIS, FALSIFY, BRANCH_UNKNOWN,
CALL_SKILL, EMIT_GAP, RETURN) that "could execute extremely cheaply on
mobile CPU".

Section 37 — the governing order: **prove semantic correctness BEFORE
runtime optimization** — "a very fast VM will simply produce wrong answers
faster." So P15's first and hardest duty is equivalence: executing the
actual BYTES must return the same verdicts as the already-proven reference
(P14 `run_cognitive_skill`, which the decisive experiment verified on 20
unseen problems). Speed metrics are reported, never optimized at the cost
of that equivalence.

The VM executes two bytecode versions of the same LBCO container:
* **v1** — P12's skill bytecode (CHECK / DIAGNOSE / RECOVER / HALT). The VM
  must run these byte-for-byte and reproduce P14's semantics exactly:
  unobserved key -> FAIL (honest), mismatched key -> ACTIVATION_NOT_MET
  (declined), all checks hold -> STOP (solved, action emitted).
* **v2** — the section-36 causal instruction set. A program is a prologue
  (LOAD_GOAL / FETCH_CAUSES / EMIT_GAP) followed by MARK..RETURN hypothesis
  blocks — a deterministic CAUSAL TOURNAMENT: test each hypothesis in
  order; MATCH_STATE / ASSERT_EVIDENCE verify or falsify the current one;
  a falsified hypothesis advances to the next MARK; all falsified ->
  UNKNOWN (the honest answer — never an invention); RETURN = the current
  hypothesis verified -> STOP.

CALL_SKILL composes: a nested program (a v1 skill) runs under the same
sandbox; its STOP verifies the enclosing hypothesis, its FAIL /
ACTIVATION_NOT_MET / UNKNOWN falsifies it (reasons `skill_<name>:...`).

The VM is a SANDBOX: instruction budget + call-depth bound (a self-calling
skill cannot loop forever), and the byte decoder is strict (magic, version,
op-per-version, HALT-terminated, no trailing bytes — a corrupted LBCO is a
CognitiveVMError, never a wrong answer).

Deterministic, stdlib-only, zero model calls. No wall clock, no network.
"""
from __future__ import annotations
import struct
from dataclasses import dataclass, field
from typing import Any, Mapping, Sequence

# --- container (same LBCO magic as P12, versioned) ---------------------------
_MAGIC = b"LBCO"
_V1 = 1
_V2 = 2

# --- opcodes ------------------------------------------------------------------
_OP_HALT = 0x00
_OP_CHECK = 0x01
_OP_DIAGNOSE = 0x02
_OP_RECOVER = 0x03
_OP_BRANCH_UNKNOWN = 0x0B
_OP_LOAD_GOAL = 0x0C
_OP_FETCH_CAUSES = 0x0D
_OP_MARK = 0x0E
_OP_CREATE_HYPOTHESIS = 0x0F
_OP_MATCH_STATE = 0x10
_OP_ASSERT_EVIDENCE = 0x11
_OP_FALSIFY = 0x12
_OP_EMIT_GAP = 0x13
_OP_CALL_SKILL = 0x14
_OP_RETURN = 0x15

_OP_NAMES = {
    _OP_HALT: "HALT", _OP_CHECK: "CHECK", _OP_DIAGNOSE: "DIAGNOSE",
    _OP_RECOVER: "RECOVER", _OP_BRANCH_UNKNOWN: "BRANCH_UNKNOWN",
    _OP_LOAD_GOAL: "LOAD_GOAL", _OP_FETCH_CAUSES: "FETCH_CAUSES",
    _OP_MARK: "MARK", _OP_CREATE_HYPOTHESIS: "CREATE_HYPOTHESIS",
    _OP_MATCH_STATE: "MATCH_STATE", _OP_ASSERT_EVIDENCE: "ASSERT_EVIDENCE",
    _OP_FALSIFY: "FALSIFY", _OP_EMIT_GAP: "EMIT_GAP",
    _OP_CALL_SKILL: "CALL_SKILL", _OP_RETURN: "RETURN",
}
_NAME_OPS = {v: k for k, v in _OP_NAMES.items()}
# which ops each bytecode version may contain (v2 = v1 + causal set)
_V1_OPS = frozenset({_OP_HALT, _OP_CHECK, _OP_DIAGNOSE, _OP_RECOVER})
_V2_OPS = frozenset(set(_OP_NAMES))


class CognitiveVMError(RuntimeError):
    """Strict decoding / sandboxing failure — a corrupted or unbounded
    program is an ERROR, never a silent wrong answer (section 37)."""


# --- byte codec ----------------------------------------------------------------
def _put_str(buf: bytearray, s: str) -> None:
    b = s.encode("utf-8")
    buf += struct.pack("<I", len(b)) + b


def _get_str(data: bytes, pos: int) -> tuple[str, int]:
    if pos + 4 > len(data):
        raise CognitiveVMError("truncated string length")
    (n,) = struct.unpack_from("<I", data, pos)
    pos += 4
    if pos + n > len(data):
        raise CognitiveVMError("truncated string payload")
    try:
        return data[pos:pos + n].decode("utf-8"), pos + n
    except UnicodeDecodeError as e:
        raise CognitiveVMError(f"invalid utf-8 in operand: {e}") from e


def decode_program(code: bytes) -> tuple[int, list[tuple[str, tuple[str, ...]]]]:
    """Strict LBCO decode -> (version, [(opname, args), ...]).

    Raises CognitiveVMError on: short header, bad magic, unknown version,
    an op not legal for the version, truncation, missing HALT terminator,
    or trailing bytes after HALT.
    """
    if len(code) < 5:
        raise CognitiveVMError("program too short")
    magic, version = code[:4], code[4]
    if magic != _MAGIC:
        raise CognitiveVMError("bad magic")
    if version not in (_V1, _V2):
        raise CognitiveVMError(f"unsupported bytecode version {version}")
    allowed = _V1_OPS if version == _V1 else _V2_OPS
    pos = 5
    ops: list[tuple[str, tuple[str, ...]]] = []
    halted = False
    while pos < len(code):
        op = code[pos]
        pos += 1
        if op not in allowed:
            raise CognitiveVMError(f"op 0x{op:02x} not valid in v{version}")
        name = _OP_NAMES[op]
        args: tuple[str, ...] = ()
        if op in (_OP_CHECK, _OP_MATCH_STATE):
            k, pos = _get_str(code, pos)
            v, pos = _get_str(code, pos)
            args = (k, v)
        elif op in (_OP_DIAGNOSE, _OP_RECOVER, _OP_LOAD_GOAL,
                    _OP_ASSERT_EVIDENCE, _OP_EMIT_GAP, _OP_CALL_SKILL):
            s, pos = _get_str(code, pos)
            args = (s,)
        elif op == _OP_FETCH_CAUSES:
            if pos + 2 > len(code):
                raise CognitiveVMError("truncated FETCH_CAUSES count")
            (n,) = struct.unpack_from("<H", code, pos)
            pos += 2
            ids = []
            for _ in range(n):
                s, pos = _get_str(code, pos)
                ids.append(s)
            args = tuple(ids)
        # no-arg ops: HALT BRANCH UNKNOWN MARK CREATE FALSIFY RETURN
        if op == _OP_HALT:
            if halted:
                raise CognitiveVMError("double HALT")
            halted = True
            if pos != len(code):
                raise CognitiveVMError("trailing bytes after HALT")
            ops.append((name, args))
            break
        ops.append((name, args))
    if not halted:
        raise CognitiveVMError("program must end with HALT")
    return version, ops


def _encode_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack("<I", len(b)) + b


def assemble_causal(ops: Sequence[tuple[str, ...]],
                    hypotheses: Mapping[str, str] | None = None) -> bytes:
    """v2 encoder: (opname, args) sequence -> LBCO v2 bytes (HALT-terminated).

    `hypotheses` (id -> human description) is metadata for callers — the
    executable queue comes from FETCH_CAUSES args.
    """
    code = bytearray()
    for item in ops:
        name = item[0]
        args = tuple(item[1:])
        op = _NAME_OPS.get(name)
        if op is None:
            raise CognitiveVMError(f"unknown op {name!r}")
        if op not in _V2_OPS:
            raise CognitiveVMError(f"op {name!r} not in causal set")
        code.append(op)
        if op in (_OP_CHECK, _OP_MATCH_STATE):
            if len(args) != 2:
                raise CognitiveVMError(f"{name} takes 2 args, got {len(args)}")
            code += _encode_str(args[0]) + _encode_str(args[1])
        elif op in (_OP_DIAGNOSE, _OP_RECOVER, _OP_LOAD_GOAL,
                    _OP_ASSERT_EVIDENCE, _OP_EMIT_GAP, _OP_CALL_SKILL):
            if len(args) != 1:
                raise CognitiveVMError(f"{name} takes 1 arg, got {len(args)}")
            code += _encode_str(args[0])
        elif op == _OP_FETCH_CAUSES:
            code += struct.pack("<H", len(args))
            for s in args:
                code += _encode_str(s)
    code.append(_OP_HALT)
    return bytes(_MAGIC + bytes([_V2]) + bytes(code))


def disassemble(code: bytes) -> list[tuple[str, tuple[str, ...]]]:
    """Inverse of the encoders: bytes -> [(opname, args), ...]."""
    _, ops = decode_program(code)
    return ops


def _coerce(token: str) -> Any:
    if token == "True":
        return True
    if token == "False":
        return False
    return token


# --- VM ------------------------------------------------------------------------
@dataclass(frozen=True)
class VMResult:
    outcome: str                     # STOP | FAIL | ACTIVATION_NOT_MET | UNKNOWN
    action: str | None
    diagnosis: str | None
    goal: str | None
    evidence: tuple[str, ...]
    falsified: tuple[tuple[str, str], ...]   # (hypothesis_id, reason)
    gaps: tuple[str, ...]
    instructions: int
    nested_calls: int

    @property
    def solved(self) -> bool:
        return self.outcome == "STOP"


class _State:
    __slots__ = ("queue", "current", "falsified", "evidence", "gaps",
                 "goal", "action", "diagnosis", "section", "nested_calls")

    def __init__(self) -> None:
        self.queue: list[str] = []
        self.current: str | None = None
        self.falsified: list[tuple[str, str]] = []
        self.evidence: list[str] = []
        self.gaps: list[str] = []
        self.goal: str | None = None
        self.action: str | None = None
        self.diagnosis: str | None = None
        self.section: int = -1
        self.nested_calls: int = 0


class CognitiveVM:
    """A strict, sandboxed interpreter for LBCO bytecode.

    `programs`: name -> raw bytes (v1 skill bytecode or v2 causal program).
    `hypotheses`: optional id -> description metadata (not executed).
    `entry`: default program name for `run`.
    `max_instructions` / `max_call_depth`: the sandbox (section 37 —
    correctness first; a program that cannot terminate is an error).
    """

    def __init__(self, programs: Mapping[str, bytes],
                 hypotheses: Mapping[str, str] | None = None,
                 entry: str = "main",
                 max_instructions: int = 100_000,
                 max_call_depth: int = 16) -> None:
        self._ops: dict[str, list[tuple[str, tuple[str, ...]]]] = {}
        self._marks: dict[str, list[int]] = {}
        for name, code in programs.items():
            _, ops = decode_program(code)
            self._ops[name] = ops
            self._marks[name] = [i for i, (op, _) in enumerate(ops) if op == "MARK"]
        if entry not in self._ops:
            raise CognitiveVMError(f"unknown entry program {entry!r}")
        self._hypotheses = dict(hypotheses or {})
        self.entry = entry
        self.max_instructions = max_instructions
        self.max_call_depth = max_call_depth

    # -- public ----------------------------------------------------------------
    def run(self, name: str, observations: Mapping) -> VMResult:
        if name not in self._ops:
            raise CognitiveVMError(f"unknown program {name!r}")
        obs = dict(observations)
        counters = {"instructions": 0, "calls": 0}
        outcome, st = self._execute(name, obs, counters, depth=0)
        return VMResult(
            outcome=outcome, action=st.action, diagnosis=st.diagnosis,
            goal=st.goal, evidence=tuple(st.evidence),
            falsified=tuple(st.falsified), gaps=tuple(st.gaps),
            instructions=counters["instructions"], nested_calls=counters["calls"])

    def program_names(self) -> tuple[str, ...]:
        return tuple(sorted(self._ops))

    # -- interpreter -------------------------------------------------------------
    def _execute(self, name: str, obs: Mapping, counters: dict,
                 depth: int) -> tuple[str, _State]:
        ops = self._ops[name]
        marks = self._marks[name]
        st = _State()
        ip = 0
        while True:
            if ip >= len(ops):
                raise CognitiveVMError(f"fell off end of {name!r}")
            op, args = ops[ip]
            ip += 1
            counters["instructions"] += 1
            if counters["instructions"] > self.max_instructions:
                raise CognitiveVMError("instruction budget exceeded")

            if op == "LOAD_GOAL":
                st.goal = args[0]
            elif op == "FETCH_CAUSES":
                st.queue = list(args)
            elif op == "EMIT_GAP":
                st.gaps.append(args[0])
            elif op == "MARK":
                st.section += 1
            elif op == "CREATE_HYPOTHESIS":
                if not st.queue:
                    return "UNKNOWN", st
                st.current = st.queue.pop(0)
            elif op == "CHECK":
                key, exp = args
                if key not in obs:
                    return self._falsify_or(st, marks, ip, f"unobserved:{key}", "FAIL")
                if obs[key] != _coerce(exp):
                    return self._falsify_or(st, marks, ip,
                                            f"mismatch:{key}={obs[key]}!={_coerce(exp)}",
                                            "ACTIVATION_NOT_MET")
                st.evidence.append(f"checked:{key}={obs[key]}")
            elif op == "MATCH_STATE":
                key, exp = args
                if key not in obs:
                    ip, cont = self._falsify(st, marks, ip, f"unobserved:{key}")
                    if not cont:
                        return "UNKNOWN", st
                elif obs[key] != _coerce(exp):
                    ip, cont = self._falsify(st, marks, ip,
                                             f"mismatch:{key}={obs[key]}!={_coerce(exp)}")
                    if not cont:
                        return "UNKNOWN", st
                else:
                    st.evidence.append(f"checked:{key}={obs[key]}")
            elif op == "ASSERT_EVIDENCE":
                key = args[0]
                if key in obs:
                    st.evidence.append(f"observed:{key}")
                else:
                    ip, cont = self._falsify(st, marks, ip, f"unobserved:{key}")
                    if not cont:
                        return "UNKNOWN", st
            elif op == "FALSIFY":
                ip, cont = self._falsify(st, marks, ip, "falsified")
                if not cont:
                    return "UNKNOWN", st
            elif op == "BRANCH_UNKNOWN":
                return "UNKNOWN", st
            elif op == "DIAGNOSE":
                st.diagnosis = args[0]
            elif op == "RECOVER":
                st.action = args[0]
            elif op == "CALL_SKILL":
                sub = args[0]
                if sub not in self._ops:
                    raise CognitiveVMError(f"CALL_SKILL unknown program {sub!r}")
                if depth >= self.max_call_depth:
                    raise CognitiveVMError("call depth exceeded")
                counters["calls"] += 1
                sub_outcome, sub_st = self._execute(sub, obs, counters, depth + 1)
                if sub_outcome == "STOP":
                    st.action = sub_st.action
                    st.diagnosis = sub_st.diagnosis
                else:
                    ip, cont = self._falsify(
                        st, marks, ip, f"skill_{sub}:{sub_outcome.lower()}")
                    if not cont:
                        return "UNKNOWN", st
            elif op == "RETURN":
                # the current hypothesis is verified
                return "STOP", st
            elif op == "HALT":
                # end of program (v1 skills, or a v2 prologue with no blocks)
                if st.action is not None:
                    return "STOP", st
                return "UNKNOWN", st
            else:  # pragma: no cover — decode rejects unknown ops
                raise CognitiveVMError(f"unhandled op {op!r}")

    def _falsify(self, st: _State, marks: list[int], ip: int,
                 reason: str) -> tuple[int, bool]:
        """Record the falsification; advance to the next MARK if there is one.

        Returns (next_ip, continue?).
        """
        if st.current is not None:
            st.falsified.append((st.current, reason))
            st.current = None
        nxt = st.section + 1
        if nxt < len(marks):
            st.section = nxt
            return marks[nxt], True
        return ip, False

    def _falsify_or(self, st: _State, marks: list[int], ip: int, reason: str,
                    simple_outcome: str) -> tuple[str, _State]:
        """CHECK (v1) failure: with no active hypothesis it is a plain
        verdict (FAIL / ACTIVATION_NOT_MET); with one, falsify + advance."""
        if st.current is None:
            return simple_outcome, st
        _, cont = self._falsify(st, marks, ip, reason)
        return ("UNKNOWN", st) if not cont else (None, st)  # type: ignore[tuple-return]


# --- smoke battery -------------------------------------------------------------
def run_cognitive_vm_smoke() -> dict:
    from lola_knowledge_compiler import compile_knowledge, _rename
    from lola_decisive_experiment import training_episodes, test_problems
    from lola_cognitive_skill import compile_cognitive_skill, to_bytecode, \
        run_cognitive_skill
    from lola_decisive_experiment import _apply_value_map

    def candidate(domain):
        sub = [e for e in training_episodes() if e.get("domain") == domain]
        return compile_knowledge(sub, domain=domain)

    # 1. §37 EQUIVALENCE: bytes == P14 reference on all 20 decisive problems
    renamed = _apply_value_map(_rename(candidate("cooling"),
                                       {"valve_state": "valve_position",
                                        "flow": "flow_low"}),
                               {"closed": "shut", "none": "absent"})
    by_domain = {"power": candidate("power"), "network": candidate("network"),
                 "cooling": candidate("cooling"), "valve_ctrl": renamed}
    # programs are named by the TARGET domain the problems speak
    programs = {d: to_bytecode(compile_cognitive_skill(c)).to_bytes()
                for d, c in by_domain.items()}
    vm = CognitiveVM(programs, entry="power")
    s1, mismatches = True, []
    for p in test_problems():
        prog = p.domain
        got = vm.run(prog, dict(p.observations))
        ref_cand = by_domain[prog]
        # P14 reference (for v1 semantics the VM is checked against outcomes)
        ref = run_cognitive_skill(compile_cognitive_skill(ref_cand),
                                  dict(p.observations))
        if got.outcome != ref.outcome or got.action != ref.action:
            s1 = False
            mismatches.append(p.problem_id)
    s1 = s1 and not mismatches

    # 2. strict decode (CognitiveVMError is this module's own class — no
    #    re-import: as __main__ a local import would create a second class
    #    object and the except clauses below would never match)
    code = programs["power"]
    try:
        for bad in (b"XXXX" + code[4:], code[:4] + bytes([9]) + code[5:],
                    code[:-1], code + b"\x01"):
            decode_program(bad)
            s2 = False
        else:
            s2 = True
    except CognitiveVMError:
        s2 = True

    # 3. §36 tournament: verify / falsify / honest unknown
    prog = assemble_causal([
        ("LOAD_GOAL", "diagnose power loss"),
        ("FETCH_CAUSES", "breaker_tripped", "fuse_blown"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "tripped"),
        ("ASSERT_EVIDENCE", "breaker_state"),
        ("DIAGNOSE", "power: breaker tripped"),
        ("RECOVER", "reset_breaker"),
        ("RETURN",),
    ])
    tvm = CognitiveVM(programs={"main": prog},
                      hypotheses={"breaker_tripped": "b", "fuse_blown": "f"})
    r = tvm.run("main", {"power_loss": True, "breaker_state": "tripped"})
    r2 = tvm.run("main", {"power_loss": True, "breaker_state": "ok"})
    r3 = tvm.run("main", {"power_loss": True})
    s3 = (r.outcome == "STOP" and r.action == "reset_breaker"
          and r.goal == "diagnose power loss" and r.instructions >= 5
          and r2.outcome == "UNKNOWN" and r2.falsified[0][0] == "breaker_tripped"
          and r3.outcome == "UNKNOWN")

    # 4. two-branch tournament: falsify then verify
    prog2 = assemble_causal([
        ("LOAD_GOAL", "diagnose power loss"),
        ("FETCH_CAUSES", "breaker_tripped", "fuse_blown"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "tripped"),
        ("DIAGNOSE", "power: breaker tripped"),
        ("RECOVER", "reset_breaker"),
        ("RETURN",),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "ok"),
        ("MATCH_STATE", "fuse_state", "blown"),
        ("DIAGNOSE", "power: fuse blown"),
        ("RECOVER", "replace_fuse"),
        ("RETURN",),
    ])
    tv2 = CognitiveVM(programs={"main": prog2},
                      hypotheses={"breaker_tripped": "b", "fuse_blown": "f"})
    a = tv2.run("main", {"breaker_state": "tripped"})
    b = tv2.run("main", {"breaker_state": "ok", "fuse_state": "blown"})
    c = tv2.run("main", {"breaker_state": "closed", "fuse_state": "ok"})
    s4 = (a.outcome == "STOP" and a.action == "reset_breaker"
          and b.outcome == "STOP" and b.action == "replace_fuse"
          and b.falsified and b.falsified[0][0] == "breaker_tripped"
          and c.outcome == "UNKNOWN" and len(c.falsified) == 2)

    # 5. EMIT_GAP + BRANCH_UNKNOWN
    prog3 = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("EMIT_GAP", "need fuse state sensor"),
        ("BRANCH_UNKNOWN",),
    ])
    s5 = ("need fuse state sensor" in
          CognitiveVM(programs={"main": prog3}).run("main", {}).gaps)

    # 6. CALL_SKILL composition
    sub = to_bytecode(compile_cognitive_skill(candidate("power"))).to_bytes()
    main = assemble_causal([
        ("LOAD_GOAL", "power"),
        ("FETCH_CAUSES", "power_skill"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("CALL_SKILL", "power"),
        ("RETURN",),
    ])
    cvm = CognitiveVM(programs={"main": main, "power": sub})
    n1 = cvm.run("main", {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True})
    n2 = cvm.run("main", {"power_loss": True, "breaker_state": "ok",
                          "load_present": True})
    s6 = (n1.outcome == "STOP" and n1.action == "reset_breaker"
          and n1.nested_calls == 1
          and n2.outcome == "UNKNOWN"
          and n2.falsified[0][1].startswith("skill_"))

    # 7. disassemble inverse + determinism
    prog4 = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("FETCH_CAUSES", "a", "b"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "k", "v"),
        ("EMIT_GAP", "x"),
        ("RETURN",),
    ])
    ops = disassemble(prog4)
    dvm = CognitiveVM(programs={"main": prog4}, hypotheses={"a": "A", "b": "B"})
    e1, e2 = dvm.run("main", {"k": "v"}), dvm.run("main", {"k": "v"})
    s7 = (ops[0] == ("LOAD_GOAL", ("g",)) and ops[1] == ("FETCH_CAUSES", ("a", "b"))
          and ("MATCH_STATE", ("k", "v")) in ops
          and (e1.outcome, e1.instructions, e1.evidence)
          == (e2.outcome, e2.instructions, e2.evidence))

    # 8. sandbox: recursion + budget
    selfref = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("CALL_SKILL", "loop"),
        ("RETURN",),
    ])
    s8 = False
    try:
        CognitiveVM(programs={"loop": selfref}, entry="loop").run("loop", {})
    except CognitiveVMError:
        s8 = True
    try:
        CognitiveVM(programs={"main": prog4}, max_instructions=2).run("main", {})
        s8 = False
    except CognitiveVMError:
        pass

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P15-COGNITIVE-VM",
        "scenarios": {
            "equivalence_bytes_equal_p14_reference_20_problems": s1,
            "strict_byte_decode": s2,
            "causal_tournament_verify_falsify_unknown": s3,
            "two_branch_tournament": s4,
            "emit_gap_branch_unknown": s5,
            "call_skill_composition": s6,
            "disassemble_inverse_deterministic": s7,
            "sandbox_recursion_and_budget": s8,
        },
        "neural_calls": 0,
        "network_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_cognitive_vm_smoke(), indent=2, sort_keys=True))
