"""P12 — mobile optimization (thread section 22).

Only AFTER cognition is proven (P11, #140 merged) — "do not reverse this
order". P12 makes the proven competence cheap to hold and run on a phone:

    SQLite optimize / integer IDs / packed graphs / hot skill cache / mmap /
    incremental reasoning / binary LCF / cognitive bytecode

P12 is a PERFORMANCE layer over the P0-P11 cognitive stack, not a change to
its semantics: it stores, packs, caches, and serves — it never reasons
differently. Everything here is deterministic, stdlib-only, zero model calls.
"""
from __future__ import annotations
import hashlib
import json
import os
import sqlite3
import struct
import zlib
from collections import OrderedDict
from dataclasses import dataclass
from typing import Callable, Mapping, Sequence

# ---------------------------------------------------------------------------
# SQLite optimize + integer IDs  (MobileStore)
# ---------------------------------------------------------------------------
# Mobile-tuned pragmas (the "SQLite optimize" line):
#   journal_mode=WAL      -> concurrent read while the phone writes, no full-lock
#   synchronous=NORMAL    -> safe under WAL, ~10x faster than FULL
#   mmap_size=4MiB        -> zero-copy read path for hot pages
#   cache_size=-2000      -> ~2MB page cache (phone-friendly)
#   temp_store=MEMORY
#   init/cache_size/pragmas
_MOBILE_PRAGMAS = (
    ("journal_mode", "WAL"),
    ("synchronous", "NORMAL"),
    ("mmap_size", str(4 * 1024 * 1024)),
    ("cache_size", "-2000"),
    ("temp_store", "MEMORY"),
)


class MobileStore:
    """SQLite store tuned for a phone: WAL + NORMAL + mmap + integer rowids.

    Skills are keyed by INTEGER rowid (autoincrement) — not string keys — so
    lookups are a single indexed integer op. The name is a UNIQUE secondary
    index (upsert-by-name is still O(log n) via the index, the primary key is
    the cheap integer).
    """

    def __init__(self, path: str) -> None:
        self.path = path
        self.db = sqlite3.connect(path)
        self.db.execute("PRAGMA busy_timeout = 500")
        for k, v in _MOBILE_PRAGMAS:
            self.db.execute(f"PRAGMA {k} = {v}")
        self.db.execute(
            "CREATE TABLE IF NOT EXISTS skills ("
            "  id INTEGER PRIMARY KEY AUTOINCREMENT,"
            "  name TEXT NOT NULL UNIQUE,"
            "  payload BLOB NOT NULL"
            ")"
        )
        self.db.commit()

    def journal_mode(self) -> str:
        return str(self.db.execute("PRAGMA journal_mode").fetchone()[0]).lower()

    def synchronous(self) -> str:
        return {0: "OFF", 1: "NORMAL", 2: "FULL", 3: "EXTRA", 4: "FAST"}.get(
            int(self.db.execute("PRAGMA synchronous").fetchone()[0]), "UNKNOWN")

    def upsert_skill(self, name: str, payload: bytes) -> int:
        """Insert or update a skill; returns its INTEGER id."""
        payload = bytes(payload)
        cur = self.db.execute(
            "INSERT INTO skills (name, payload) VALUES (?, ?) "
            "ON CONFLICT(name) DO UPDATE SET payload=excluded.payload",
            (name, payload),
        )
        self.db.commit()
        if cur.lastrowid:
            return int(cur.lastrowid)
        # conflict path: lastrowid is 0 -> fetch by name
        row = self.db.execute("SELECT id FROM skills WHERE name=?", (name,)).fetchone()
        return int(row[0])

    def get_skill(self, id_: int) -> str:
        row = self.db.execute("SELECT name FROM skills WHERE id=?", (int(id_),)).fetchone()
        return str(row[0]) if row else ""

    def get_payload(self, id_: int) -> bytes:
        row = self.db.execute("SELECT payload FROM skills WHERE id=?", (int(id_),)).fetchone()
        return bytes(row[0]) if row else b""

    def count(self) -> int:
        return int(self.db.execute("SELECT COUNT(*) FROM skills").fetchone()[0])

    def close(self) -> None:
        self.db.close()


# ---------------------------------------------------------------------------
# binary LCF / packed graphs  (pack_graph / unpack_graph)
# ---------------------------------------------------------------------------
_MAGIC = b"LCPK"          # binary LCF packed-graph magic
_VERSION = 1


def _encode_value(v) -> tuple[int, bytes]:
    tag = 0
    data = b""
    if isinstance(v, bool):
        tag = 1
        data = b"\x01" if v else b"\x00"
    elif isinstance(v, (int, float)):
        tag = 2
        data = str(v).encode("utf-8")
    else:
        tag = 3
        data = str(v).encode("utf-8")
    return tag, data


def _decode_value(tag: int, data: bytes):
    if tag == 1:
        return bool(data[0])
    if tag == 2:
        s = data.decode("utf-8")
        return int(s) if s.lstrip("-").isdigit() else float(s)
    return data.decode("utf-8")


def pack_graph(nodes: Sequence[tuple], edges: Sequence[tuple[int, int]]) -> bytes:
    """Pack a labeled directed graph into a small, checksummed binary blob.

    Layout: LCPK | ver | nNodes | nEdges | node blob | edge blob | crc32
    Deterministic (no timestamps, no dict order). Values are typed (bool/int/
    float/str) so a round-trip is lossless for the skill's condition set.
    """
    node_parts = bytearray()
    for node in nodes:
        label = str(node[0])
        value = node[1] if len(node) > 1 else None
        if value is None:
            tag, data = 0, b""
        else:
            tag, data = _encode_value(value)
        lb = label.encode("utf-8")
        node_parts += struct.pack("<BHB", tag, len(lb), len(data)) + lb + data
    edge_parts = b"".join(struct.pack("<ii", int(a), int(b)) for a, b in edges)
    body = struct.pack("<4sBII", _MAGIC, _VERSION, len(nodes), len(edges)) \
        + bytes(node_parts) + edge_parts
    crc = struct.pack("<I", zlib.crc32(body) & 0xFFFFFFFF)
    return body + crc


def unpack_graph(blob: bytes) -> tuple[list, list]:
    """Inverse of pack_graph. Raises ValueError on any corruption."""
    if len(blob) < 16:
        raise ValueError("packed graph too short")
    magic, ver, n, m = struct.unpack("<4sBII", blob[:13])
    if magic != _MAGIC:
        raise ValueError("bad packed-graph magic")
    if ver != _VERSION:
        raise ValueError(f"unsupported packed-graph version {ver}")
    if len(blob) < 17:
        raise ValueError("packed graph missing crc trailer")
    body, crc = blob[:-4], blob[-4:]
    if struct.unpack("<I", crc)[0] != (zlib.crc32(body) & 0xFFFFFFFF):
        raise ValueError("packed graph checksum mismatch")
    # walk nodes
    pos = 13
    nodes = []
    for _ in range(n):
        tag, llb, ldata = struct.unpack("<BHB", blob[pos:pos + 4]); pos += 4
        lb = blob[pos:pos + llb].decode("utf-8"); pos += llb
        data = blob[pos:pos + ldata]; pos += ldata
        if tag == 0:
            nodes.append((lb,))
        else:
            nodes.append((lb, _decode_value(tag, data)))
    edges = []
    for _ in range(m):
        a, b = struct.unpack("<ii", blob[pos:pos + 8]); pos += 8
        edges.append((a, b))
    if pos != len(blob) - 4:
        raise ValueError("packed graph trailing bytes")
    return (nodes, edges)


# ---------------------------------------------------------------------------
# hot skill cache  (HotSkillCache)
# ---------------------------------------------------------------------------
class HotSkillCache:
    """Bounded LRU cache of compiled skills (the "hot skill cache" line).

    Compiled skills are the expensive artifact on a phone; holding a small
    number of them in memory (bounded, deterministic LRU eviction) avoids
    recompiling on every hit. The cache is a pure memoization layer — it never
    changes what a skill returns, only how often the compile function runs.
    """

    def __init__(self, capacity: int = 8) -> None:
        if capacity < 1:
            raise ValueError("capacity must be >= 1")
        self.capacity = capacity
        self._d: "OrderedDict[str, object]" = OrderedDict()
        self.hits = 0
        self.misses = 0

    def get_or_compile(self, key: str, compile_fn: Callable[[str], object]) -> object:
        if key in self._d:
            self._d.move_to_end(key)
            self.hits += 1
            return self._d[key]
        self.misses += 1
        value = compile_fn(key)
        self._d[key] = value
        if len(self._d) > self.capacity:
            self._d.popitem(last=False)  # evict LRU
        return value

    def size(self) -> int:
        return len(self._d)


# ---------------------------------------------------------------------------
# incremental reasoning  (IncrementalReasoner)
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class QueryFingerprint:
    digest: str


def fingerprint_query(query: Mapping) -> QueryFingerprint:
    """Order-invariant fingerprint of a reasoning query (the 'incremental
    reasoning' key). Known/unknown sets are sorted so a semantically identical
    query that arrives in a different field order is a cache hit."""
    canonical = {
        "goal": str(query.get("goal", "")),
        "known": sorted(str(x) for x in (query.get("known") or ())),
        "unknown": sorted(str(x) for x in (query.get("unknown") or ())),
        "capability": str(query.get("requested_capability", "")),
    }
    blob = json.dumps(canonical, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return QueryFingerprint(hashlib.sha256(blob).hexdigest())


class IncrementalReasoner:
    """Memoizes a reasoning function over its query fingerprint.

    Incremental = a repeat of the same logical question (any field order) is
    served from cache with ZERO re-reasoning. Different questions still call
    the reasoner. The reasoner is a seam (no model here), so this is pure
    incremental caching of an already-proven cognition step.
    """

    def __init__(self) -> None:
        self._cache: dict[str, object] = {}
        self.hits = 0
        self.misses = 0

    def ask(self, query: Mapping, reason: Callable[[Mapping], object]) -> object:
        fp = fingerprint_query(query).digest
        if fp in self._cache:
            self.hits += 1
            return self._cache[fp]
        self.misses += 1
        result = reason(query)
        self._cache[fp] = result
        return result


# ---------------------------------------------------------------------------
# cognitive bytecode  (compile_skill_bytecode)
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class BytecodeProgram:
    code: bytes
    program: tuple[str, ...]

    def to_bytes(self) -> bytes:
        return self.code


_OP_CHECK = 0x01
_OP_DIAGNOSE = 0x02
_OP_RECOVER = 0x03
_OP_HALT = 0x00


def _put_str(buf: bytearray, s: str) -> None:
    b = s.encode("utf-8")
    buf += struct.pack("<I", len(b)) + b


def compile_skill_bytecode(steps: Sequence[Mapping]) -> BytecodeProgram:
    """Compile a P10 CandidateSkill step list into a tiny cognitive bytecode.

    This is the "cognitive bytecode" line: the skill's check->diagnose->
    recover procedure becomes a small, inspectable, versioned program that a
    mobile runtime can execute without re-parsing the JSON step list every
    time. Pure encoding of already-proven steps — it changes no reasoning.
    """
    program: list[str] = []
    code = bytearray()
    for step in steps:
        kind = str(step.get("kind", ""))
        if kind == "check":
            code.append(_OP_CHECK)
            _put_str(code, str(step.get("key", "")))
            _put_str(code, str(step.get("expected", "")))
            program.append(f"CHECK {step.get('key')} = {step.get('expected')}")
        elif kind == "diagnose":
            code.append(_OP_DIAGNOSE)
            _put_str(code, str(step.get("value", "")))
            program.append(f"DIAGNOSE {step.get('value')}")
        elif kind == "recover":
            code.append(_OP_RECOVER)
            _put_str(code, str(step.get("value", "")))
            program.append(f"RECOVER {step.get('value')}")
        else:
            raise ValueError(f"unknown step kind {kind!r}")
    code.append(_OP_HALT)
    header = struct.pack("<4sB", b"LBCO", 1)
    full = header + bytes(code)
    return BytecodeProgram(full, tuple(program))


# ---------------------------------------------------------------------------
# smoke battery
# ---------------------------------------------------------------------------
def run_mobile_opt_smoke() -> dict:
    import tempfile

    # 1. mobile store: WAL + NORMAL + integer IDs + round-trip
    d = tempfile.mkdtemp()
    s = MobileStore(os.path.join(d, "m.db"))
    sid1 = s.upsert_skill("power_diagnose", b"payload-A")
    sid2 = s.upsert_skill("water_diagnose", b"payload-B")
    s.upsert_skill("power_diagnose", b"payload-A2")  # upsert same name -> same id
    s1 = (
        isinstance(sid1, int) and sid1 >= 1
        and s.journal_mode() == "wal"
        and s.synchronous() == "NORMAL"
        and s.get_skill(sid1) == "power_diagnose"
        and s.get_payload(sid1) == b"payload-A2"
        and s.count() == 2
    )
    s.close()

    # 2. binary packed graph round-trip + checksum
    nodes = [("power_loss", True), ("breaker_state", "tripped"), ("motor_powered", False)]
    edges = [(0, 1), (1, 2)]
    blob = pack_graph(nodes, edges)
    ok2 = (
        blob[:4] == _MAGIC
        and unpack_graph(blob) == (nodes, edges)
    )
    # corrupt -> ValueError
    try:
        bad = bytearray(blob); bad[-1] ^= 0xFF
        unpack_graph(bytes(bad)); ok2 = False
    except ValueError:
        pass

    # 3. hot skill cache: bounded LRU, hits do not recompile. capacity=2, 3 keys:
    #    inserting c evicts a, so re-fetching a MUST recompile (proves eviction),
    #    while b/c stay cached.
    compiles = 0
    def _compile(key):
        nonlocal compiles
        compiles += 1
        return f"c-{key}"
    c = HotSkillCache(capacity=2)
    for k in ("a", "b", "c"):
        c.get_or_compile(k, _compile)      # compiles 3, a evicted
    compiles_after_first = compiles        # 3
    c.get_or_compile("b", _compile)        # hit
    c.get_or_compile("c", _compile)        # hit
    compiles_after_hits = compiles
    c.get_or_compile("a", _compile)        # miss (was evicted) -> recompile
    cache_ok = (compiles_after_first == 3
                and compiles_after_hits == 3      # b/c were cached
                and compiles == 4                  # a recompiled
                and c.size() <= 2
                and c.hits >= 2)

    # 4. incremental reasoning: same logical query (any field order) = 1 call
    reasons = 0
    def _reason(q):
        nonlocal reasons
        reasons += 1
        return "r"
    r_ = IncrementalReasoner()
    r_.ask({"goal": "g", "known": ["a", "b"], "unknown": ["u"]}, _reason)
    r_.ask({"goal": "g", "known": ["b", "a"], "unknown": ["u"]}, _reason)  # order differs, same logic
    inc_ok = reasons == 1 and r_.hits == 1
    r_.ask({"goal": "g2", "known": ["a"]}, _reason)  # different query -> reason
    inc_ok = inc_ok and reasons == 2

    # 5. cognitive bytecode: compiles P10 steps, inspectable program
    steps = [
        {"kind": "check", "key": "breaker_state", "expected": "tripped"},
        {"kind": "diagnose", "value": "power: breaker_state=tripped"},
        {"kind": "recover", "value": "reseat_breaker"},
    ]
    prog = compile_skill_bytecode(steps)
    bc_ok = (
        prog.to_bytes()[:4] == b"LBCO"
        and prog.program == (
            "CHECK breaker_state = tripped",
            "DIAGNOSE power: breaker_state=tripped",
            "RECOVER reseat_breaker",
        )
    )

    passed = all([s1, ok2, cache_ok, inc_ok, bc_ok])
    return {
        "passed": passed,
        "mode": "P12-MOBILE-OPT",
        "scenarios": {
            "sqlite_wal_integer_ids": s1,
            "binary_lcf_pack_roundtrip_checksum": ok2,
            "hot_skill_cache_lru": cache_ok,
            "incremental_reasoning": inc_ok,
            "cognitive_bytecode": bc_ok,
        },
        "cognition_proven_by": "P11 (#140) — order preserved, not reversed",
        "neural_calls": 0,
    }


if __name__ == "__main__":
    import json as _json
    print(_json.dumps(run_mobile_opt_smoke(), indent=2, sort_keys=True))
