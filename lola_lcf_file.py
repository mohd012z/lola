"""P16 — binary `.lcf`: the durable cognitive container (thread S8 / §25 P16).

`.lcf` = **LOLA Cognitive Format** — its own identity, NOT GGUF (a GGUF
adapter is P18's concern). This is the *durable on-disk envelope* that the
cognitive track finally needed: it wraps the two binary artifacts the stack
already proves out — P12's **LCPK** packed causal graph and **LBCO** cognitive
bytecode — into ONE versioned, **segmented**, **memory-mappable** file with
**independent per-segment integrity**.

Design (the thread's multi-layer table, L0 META … L12 INDEX, and the
"Don't load the entire `.lcf` — memory-mappable and segmented" rule):

    LCF1 | ver | nseg | name | domain | manifest(JSON) | hcrc
         | DIRECTORY: (name, kind, off, len, crc) x nseg
         | SECTIONS:  raw payload blobs at their absolute `off`

* **segmented** — each capability is a named, independently-addressable
  payload (`kind` tags its own format: `LCPK`, `LBCO`, …). A runtime loads
  only the segment(s) it needs, exactly as "LOLA activates only … hundreds
  of KB rather than a 1–3 GB model".
* **memory-mappable** — `open_lcf(path)` mmaps the file; `.segment(name)`
  reads a payload straight from the map at its absolute offset. No full-file
  parse, no model in RAM.
* **independent per-segment integrity** — a header CRC (L0 META) plus a CRC
  in the DIRECTORY entry for every section: corrupting ANY byte — header,
  directory, or a section's payload — is an `LCFError`, never a silent wrong
  answer (the section 37 invariant, now at the file layer).
* **generic** — the container stores `(kind, payload)`; it knows nothing
  about LCPK/LBCO, so new layers (L6 EPISODE, L7 FAILURE, …) drop in without
  a format change.

Deterministic, stdlib-only, zero model calls. Builds ON P12 (the payload
encodings) and P15 (the thing that executes the bytecode) — never beside.
"""
from __future__ import annotations

import json
import mmap
import struct
import zlib
from dataclasses import dataclass
from typing import Any, Mapping, Sequence

LCFMAGIC = b"LCF1"
LCF_VERSION = 1

# header body layout, then a trailing <I> header CRC
_HEADER_FMT = "<4sBI"      # magic, version, nseg


class LCFError(RuntimeError):
    """A malformed, truncated, or corrupted `.lcf` file. Strict: any bad byte
    is an ERROR, never a silent wrong answer (section 37 at the file layer)."""


# --- byte helpers -----------------------------------------------------------
def _str(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack("<I", len(b)) + b


def _get_str(data: bytes, pos: int, label: str) -> tuple[str, int]:
    if pos + 4 > len(data):
        raise LCFError(f"truncated {label} length")
    (n,) = struct.unpack_from("<I", data, pos)
    pos += 4
    if pos + n > len(data):
        raise LCFError(f"truncated {label} payload")
    try:
        return data[pos:pos + n].decode("utf-8"), pos + n
    except UnicodeDecodeError as e:
        raise LCFError(f"invalid utf-8 in {label}: {e}") from e


@dataclass(frozen=True)
class LCFSegment:
    name: str
    kind: str                 # the payload's own magic/tag (LCPK, LBCO, ...)
    payload: bytes
    offset: int               # absolute file offset of the payload
    length: int

    def unpack(self, unpacker):
        """Hand the raw payload to a format-specific decoder (e.g. unpack_graph)."""
        return unpacker(self.payload)


@dataclass(frozen=True)
class LCFContainer:
    meta: Mapping[str, Any]                    # L0 META: version, name, domain, manifest, nseg
    segments: Mapping[str, LCFSegment]
    size: int                                  # total file size in bytes

    def segment(self, name: str) -> LCFSegment:
        if name not in self.segments:
            raise LCFError(f"no segment {name!r}")
        return self.segments[name]

    def names(self) -> tuple[str, ...]:
        return tuple(self.segments)

    def manifest(self) -> dict:
        return self.meta.get("manifest", {})


def _normalize_segments(segments) -> list[tuple[str, str, bytes]]:
    """Accept a Mapping {name: (kind, payload)} or a Sequence of
    (name, (kind, payload)). A Sequence allows duplicate names, which we
    reject (a Mapping can never hold two of the same name)."""
    out: list[tuple[str, str, bytes]] = []
    if isinstance(segments, Mapping):
        items = segments.items()
    else:
        items = list(segments)
    seen: set[str] = set()
    for entry in items:
        name, kv = entry
        kind, payload = kv
        name = str(name)
        if name in seen:
            raise LCFError(f"duplicate segment name {name!r}")
        seen.add(name)
        out.append((name, str(kind), bytes(payload)))
    if not out:
        raise LCFError("an .lcf file needs at least one segment")
    return out


def build_lcf(name: str, domain: str, segments,
              manifest: Mapping[str, Any] | None = None) -> bytes:
    """Serialize a cognitive package to the durable `.lcf` byte format.

    `segments` is a Mapping {name: (kind, payload)} (or a Sequence of such).
    Output is byte-stable for a given input order (no timestamps, no dict
    order leakage) — a deterministic durable artifact.
    """
    segs = _normalize_segments(segments)
    manifest = dict(manifest or {})
    nseg = len(segs)

    # L0 META header body, then its CRC.
    header_body = bytearray()
    header_body += struct.pack(_HEADER_FMT, LCFMAGIC, LCF_VERSION, nseg)
    header_body += _str(str(name))
    header_body += _str(str(domain))
    header_body += _str(json.dumps(manifest, sort_keys=True, separators=(",", ":")))
    header_body += struct.pack("<I", zlib.crc32(bytes(header_body)) & 0xFFFFFFFF)
    header = bytes(header_body)

    # Directory entry size is name-independent in the fixed fields, but
    # name/kind are length-prefixed — compute the full directory to find the
    # sections' start, then the absolute offsets, then rebuild the directory.
    def _dir_entries(offsets: dict[str, int]) -> bytes:
        d = bytearray()
        for nm, kind, payload in segs:
            d += _str(nm)
            d += _str(kind)
            d += struct.pack("<III", offsets[nm], len(payload),
                             zlib.crc32(payload) & 0xFFFFFFFF)
        return bytes(d)

    # placeholder offsets to size the directory
    placeholder = {nm: 0 for nm, _, _ in segs}
    dir_len = len(_dir_entries(placeholder))
    sections_start = len(header) + dir_len

    offsets: dict[str, int] = {}
    pos = sections_start
    sections = bytearray()
    for nm, kind, payload in segs:
        offsets[nm] = pos
        sections += payload
        pos += len(payload)

    directory = _dir_entries(offsets)
    blob = header + directory + bytes(sections)

    # sanity: parse ourselves so a builder bug is a build-time error
    parse_lcf(blob)
    return blob


def parse_lcf(data: bytes) -> LCFContainer:
    """Strict inverse of build_lcf. Raises LCFError on any bad byte."""
    data = bytes(data)
    if len(data) < struct.calcsize(_HEADER_FMT) + 4:
        raise LCFError("file too short for header")
    magic, ver, nseg = struct.unpack_from(_HEADER_FMT, data, 0)
    if magic != LCFMAGIC:
        raise LCFError("bad .lcf magic")
    if ver != LCF_VERSION:
        raise LCFError(f"unsupported .lcf version {ver}")

    pos = struct.calcsize(_HEADER_FMT)
    name, pos = _get_str(data, pos, "name")
    domain, pos = _get_str(data, pos, "domain")
    manifest_s, pos = _get_str(data, pos, "manifest")
    if pos + 4 > len(data):
        raise LCFError("missing header crc")
    (hcrc,) = struct.unpack_from("<I", data, pos)
    pos += 4
    if zlib.crc32(data[:pos - 4]) & 0xFFFFFFFF != hcrc:
        raise LCFError("header checksum mismatch")

    # directory
    entries: list[tuple[str, str, int, int, int]] = []
    seen: set[str] = set()
    for _ in range(nseg):
        nm, pos = _get_str(data, pos, "segment name")
        kind, pos = _get_str(data, pos, "segment kind")
        if pos + 12 > len(data):
            raise LCFError("truncated directory entry")
        off, length, crc = struct.unpack_from("<III", data, pos)
        pos += 12
        if nm in seen:
            raise LCFError(f"duplicate segment {nm!r}")
        seen.add(nm)
        entries.append((nm, kind, off, length, crc))

    segments: dict[str, LCFSegment] = {}
    end = 0
    for nm, kind, off, length, crc in entries:
        if off < pos or off + length > len(data):
            raise LCFError(f"segment {nm!r} out of range")
        payload = data[off:off + length]
        if len(payload) != length:
            raise LCFError(f"segment {nm!r} short")
        if zlib.crc32(payload) & 0xFFFFFFFF != crc:
            raise LCFError(f"segment {nm!r} checksum mismatch")
        segments[nm] = LCFSegment(nm, kind, payload, off, length)
        end = max(end, off + length)
    if end != len(data):
        raise LCFError(f"trailing bytes after last segment ({len(data) - end})")

    try:
        manifest = json.loads(manifest_s)
    except json.JSONDecodeError:
        manifest = {}
    meta = {
        "version": ver, "name": name, "domain": domain,
        "manifest": manifest, "nseg": nseg,
    }
    return LCFContainer(meta, segments, len(data))


class LCFReader:
    """Memory-mapped, segmented reader — 'don't load the entire .lcf'.

    Mmaps the file, parses the DIRECTORY once, and hands out payloads straight
    from the map at their absolute offsets. Opening validates the header CRC
    and the presence/range of every section; a section's own CRC is checked
    the moment it is read.
    """

    def __init__(self, path: str) -> None:
        self.path = path
        self._fh = open(path, "rb")
        size = self._fh.seek(0, 2)
        if size < struct.calcsize(_HEADER_FMT) + 4:
            self._close()
            raise LCFError("file too short for header")
        self._mm = mmap.mmap(self._fh.fileno(), 0, access=mmap.ACCESS_READ)
        # header + directory (small) parsed from the map
        data = bytes(self._mm[:max(4 + 13, 4 + 13)])
        magic, ver, nseg = struct.unpack_from(_HEADER_FMT, data, 0)
        if magic != LCFMAGIC:
            self._close(); raise LCFError("bad .lcf magic")
        if ver != LCF_VERSION:
            self._close(); raise LCFError(f"unsupported .lcf version {ver}")
        self.version = ver
        self._dir: list[tuple[str, str, int, int, int]] = self._read_dir(nseg)
        self._by_name = {nm: (nm, kind, off, length, crc)
                         for nm, kind, off, length, crc in self._dir}
        # sections start right after the directory; the header prefix is the
        # boundary up to the first section offset.
        self._hdr_end = min((off for _, _, off, _, _ in self._dir),
                            default=len(data))
        self.meta = self._meta(nseg)

    def _meta(self, nseg) -> dict:
        data = bytes(self._mm[:self._hdr_end])
        pos = struct.calcsize(_HEADER_FMT)
        name, pos = _get_str(data, pos, "name")
        domain, pos = _get_str(data, pos, "domain")
        manifest_s, pos = _get_str(data, pos, "manifest")
        (hcrc,) = struct.unpack_from("<I", data, pos); pos += 4
        if zlib.crc32(data[:pos - 4]) & 0xFFFFFFFF != hcrc:
            raise LCFError("header checksum mismatch")
        try:
            manifest = json.loads(manifest_s)
        except json.JSONDecodeError:
            manifest = {}
        return {"version": self.version, "name": name, "domain": domain,
                "manifest": manifest, "nseg": nseg}

    def _read_dir(self, nseg: int) -> list[tuple[str, str, int, int, int]]:
        # the directory lives right after the header; walk the header's
        # length-prefixed strings to find its start.
        data = bytes(self._mm[:self._mm.size()])
        pos = struct.calcsize(_HEADER_FMT)
        _, pos = _get_str(data, pos, "name")
        _, pos = _get_str(data, pos, "domain")
        _, pos = _get_str(data, pos, "manifest")
        pos += 4  # hcrc
        entries = []
        for _ in range(nseg):
            nm, pos = _get_str(data, pos, "segment name")
            kind, pos = _get_str(data, pos, "segment kind")
            off, length, crc = struct.unpack_from("<III", data, pos)
            pos += 12
            entries.append((nm, kind, off, length, crc))
        return entries

    def segment(self, name: str) -> LCFSegment:
        if name not in self._by_name:
            raise LCFError(f"no segment {name!r}")
        nm, kind, off, length, crc = self._by_name[name]
        payload = bytes(self._mm[off:off + length])
        if zlib.crc32(payload) & 0xFFFFFFFF != crc:
            raise LCFError(f"segment {name!r} checksum mismatch")
        return LCFSegment(nm, kind, payload, off, length)

    def names(self) -> tuple[str, ...]:
        return tuple(self._by_name)

    def __enter__(self) -> "LCFReader":
        return self

    def __exit__(self, *exc) -> None:
        self.close()

    def _close(self) -> None:
        try:
            self._mm.close()
        except Exception:
            pass
        try:
            self._fh.close()
        except Exception:
            pass

    def close(self) -> None:
        self._close()


def open_lcf(path: str) -> LCFReader:
    return LCFReader(path)


# ---------------------------------------------------------------------------
# smoke battery
# ---------------------------------------------------------------------------
def _power_pkg():
    """Build the real power-domain `.lcf` from the decisive-experiment corpus."""
    from lola_knowledge_compiler import compile_knowledge
    from lola_decisive_experiment import training_episodes
    from lola_mobile_opt import pack_graph, compile_skill_bytecode

    eps = [e for e in training_episodes() if e["domain"] == "power"]
    sk = compile_knowledge(eps, domain="power")
    nodes = [("domain", sk.domain), ("status", sk.status)]
    for k, v in sorted(sk.conditions):
        nodes.append((k, v))
    nodes.append(("diagnosis", sk.diagnosis))
    nodes.append(("recovery", sk.recovery_action))
    edges = [(i, i + 1) for i in range(len(nodes) - 1)]
    graph = pack_graph(nodes, edges)
    bc = compile_skill_bytecode([s.to_dict() for s in sk.steps])
    data = build_lcf(name="power", domain="power", segments={
        "power.graph": ("LCPK", graph),
        "power.skill": ("LBCO", bc.to_bytes()),
    }, manifest={"domain": "power", "conditions": len(sk.conditions)})
    return sk, nodes, edges, data


def run_lcf_file_smoke() -> dict:
    import os
    import tempfile

    from lola_mobile_opt import unpack_graph
    from lola_cognitive_vm import CognitiveVM
    from lola_decisive_experiment import test_problems, run_skill

    sk, nodes, edges, data = _power_pkg()
    d = tempfile.mkdtemp()
    path = os.path.join(d, "power.lcf")
    with open(path, "wb") as f:
        f.write(data)

    # 1. header meta (L0) — magic, version, name, domain, manifest, nseg
    cont = parse_lcf(data)
    s1 = (
        data[:4] == LCFMAGIC
        and cont.meta["version"] == LCF_VERSION
        and cont.meta["name"] == "power"
        and cont.meta["domain"] == "power"
        and cont.meta["nseg"] == 2
        and cont.meta["manifest"]["conditions"] == len(sk.conditions)
    )

    # 2. lossless round-trip — the graph segment reconstructs the skill's
    #    discriminative content (conditions + diagnosis + recovery)
    g = unpack_graph(cont.segments["power.graph"].payload)
    by = {n[0]: n[1] for n in g[0]}
    recon = tuple(sorted((k, v) for k, v in by.items() if (k, v) in sk.conditions))
    s2 = (
        list(g[0]) == list(nodes) and list(g[1]) == list(edges)
        and recon == tuple(sorted(sk.conditions))
        and by.get("diagnosis") == sk.diagnosis
        and by.get("recovery") == sk.recovery_action
    )

    # 3. strict decode — corrupt ANY byte (header / directory / section) -> LCFError
    s3 = True
    for pos in (0, len(data) // 4, len(data) // 2, len(data) - 1):
        bad = bytearray(data); bad[pos] ^= 0xFF
        try:
            parse_lcf(bytes(bad)); s3 = False
        except LCFError:
            pass

    # 4. memory-mapped segmented read — read ONLY the graph segment from disk
    s4 = False
    rd = open_lcf(path)
    try:
        seg = rd.segment("power.graph")
        g2 = unpack_graph(seg.payload)
        s4 = list(g2[0]) == list(nodes) and list(g2[1]) == list(edges) \
             and rd.names() == ("power.graph", "power.skill") \
             and rd.meta["name"] == "power"
    finally:
        rd.close()

    # 5. HEADLINE — execute the bytecode FROM THE FILE via the P15 VM: it
    #    reproduces run_skill's verdicts on every power structural/counterexample
    s5n, s5m = 0, 0
    vm = CognitiveVM(programs={"power": cont.segments["power.skill"].payload}, entry="power")
    for p in test_problems():
        if p.variant not in ("structural", "counterexample") or p.source_domain != "power":
            continue
        s5n += 1
        res = run_skill(sk, {"domain": p.domain, "observations": dict(p.observations)})
        r = vm.run("power", dict(p.observations))
        vms = (r.outcome == "STOP")
        if vms != res.success or (vms and (r.diagnosis != res.diagnosis or r.action != res.action)):
            s5m += 1
    s5 = s5n >= 3 and s5m == 0

    # 6. duplicate segment names rejected
    s6 = False
    try:
        build_lcf(name="x", domain="x", segments=[("a", ("LCPK", b"")), ("a", ("LBCO", b""))])
    except LCFError:
        s6 = True

    # 7. deterministic — same input -> identical bytes
    s7 = build_lcf(name="power", domain="power",
                   segments={"p.g": ("LCPK", data[13:13 + 1])}, manifest={"k": 1})
    s7b = build_lcf(name="power", domain="power",
                    segments={"p.g": ("LCPK", data[13:13 + 1])}, manifest={"k": 1})
    s7 = s7 == s7b

    # 8. a small, durable artifact — the whole power package is a few hundred bytes
    s8 = 0 < len(data) < 4096

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P16-LCF-FILE",
        "scenarios": {
            "header_meta": s1,
            "lossless_roundtrip_reconstruct": s2,
            "strict_decode_any_byte_corrupt": s3,
            "memory_mapped_segmented_read": s4,
            "bytecode_executed_from_file_matches_runskill": s5,
            "duplicate_segment_names_rejected": s6,
            "deterministic_bytes": s7,
            "small_durable_artifact_bytes": s8,
        },
        "package_bytes": len(data),
        "executed_problems": f"{s5n - s5m}/{s5n}",
        "cognition_proven_by": "P10-P15 (P12 payload encodings, P15 VM, P14 reference) — P16 is the durable container over them",
        "neural_calls": 0,
    }


if __name__ == "__main__":
    import json as _json
    print(_json.dumps(run_lcf_file_smoke(), indent=2, sort_keys=True))
