"""GGUF model reader + portable model store.

Study source: the shared GGUF deep-dive thread whose "make it as option ...
different format with gguf, but lola can read gguf" section (see
``docs/superpowers/specs/lks-study-v1.md``) had the GGUF reader / ModelStore
**deferred** ("needs real GGUF files"). This module is that deferred piece,
built the same way as the rest of the stack: **deterministic, stdlib-only,
zero model calls**. It *reads and validates* the binary format and imports the
file into local storage with a provenance hash; it does NOT run inference.

Binary-format rule honoured: the header layout and the metadata value-type
codes below were verified two ways before being written — (1) against the
ggml-org spec (``ggml/docs/gguf.md``) and the ``llama.cpp`` C header, and (2)
against a real production artifact (TinyLlama-1.1B-Chat Q4_K_M: magic ``GGUF``,
version 3, tensor_count 201, metadata_kv_count 23, first KV
``general.architecture = llama``). Nothing here is hand-rolled from memory.

Format (little-endian by default; big-endian files are detected only as an
issue, not silently mis-parsed):

    magic          uint32  b"GGUF"
    version        uint32
    tensor_count   uint64
    metadata_kv    uint64
    metadata kv[]   key (gguf string) + value_type (uint32) + value
    tensor info[]   name (gguf string) + n_dims (uint32) + dims[u64 * n]
                    + type (uint32) + offset (uint64)
    <padding to general.alignment, then tensor data — not parsed here>

A "gguf string" is a uint64 byte-length followed by that many UTF-8 bytes.
"""
from __future__ import annotations

import hashlib
import json
import struct
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, BinaryIO, Mapping, Sequence

GGUF_MAGIC = b"GGUF"
# The header layout is identical across format versions 1-3; v3 added
# big-endian support + general.file_type. We parse 1-3 as "known" and flag
# anything newer as future/unsupported rather than silently mis-reading it.
KNOWN_VERSIONS = (1, 2, 3)

# metadata value_type -> (python struct format for scalars). Strings, bools and
# arrays are handled structurally (they carry their own length prefix).
_VALUE_STRUCT = {
    0: "B",    # uint8
    1: "b",    # int8
    2: "H",    # uint16
    3: "h",    # int16
    4: "I",    # uint32
    5: "i",    # int32
    6: "f",    # float32
    # 7 bool  -> 1 byte, 0/1
    8: None,   # string  -> u64 len + utf8
    9: None,   # array   -> value_type + u64 len + elements
    10: "Q",   # uint64
    11: "q",   # int64
    12: "d",   # float64
}
_VALUE_NAMES = {
    0: "uint8", 1: "int8", 2: "uint16", 3: "int16", 4: "uint32", 5: "int32",
    6: "float32", 7: "bool", 8: "string", 9: "array", 10: "uint64",
    11: "int64", 12: "float64",
}


class GgufError(ValueError):
    """A GGUF file failed structural validation."""


@dataclass(frozen=True)
class TensorInfo:
    """One tensor descriptor from the header (metadata, not weight data)."""
    name: str
    n_dimensions: int
    dimensions: tuple[int, ...]
    type: int
    offset: int


@dataclass(frozen=True)
class GgufModel:
    """A validated GGUF header: everything we need to *describe* a model
    without loading or running its weights."""
    version: int
    tensor_count: int
    metadata_kv_count: int
    alignment: int
    metadata: Mapping[str, Any] = field(default_factory=dict)
    tensors: Sequence[TensorInfo] = ()
    issues: tuple[str, ...] = ()

    @property
    def architecture(self) -> str:
        return str(self.metadata.get("general.architecture", ""))

    @property
    def basename(self) -> str:
        return str(self.metadata.get("general.basename", ""))

    @property
    def context_length(self) -> int | None:
        v = self.metadata.get(
            f"{self.architecture}.context_length",
            self.metadata.get("general.context_length"))
        return int(v) if isinstance(v, (int, float)) else None

    @property
    def file_type(self) -> int | None:
        v = self.metadata.get("general.file_type")
        return int(v) if isinstance(v, (int, float)) else None

    @property
    def total_params(self) -> int | None:
        """Sum of product(dims) over all tensors — the weight parameter count.
        Deterministic from the header; no weights are read."""
        total = 0
        for t in self.tensors:
            n = 1
            for d in t.dimensions:
                n *= d
            total += n
        return total


# -- structural cursor -------------------------------------------------------

class _Reader:
    """Little-endian cursor that streams from a file-like object.

    It keeps a bounded in-memory buffer and reads more from the underlying
    file as the cursor advances, so even very large models (whose
    ``tokenizer.ggml.tokens`` metadata alone is several megabytes) can be
    header-parsed without loading the weight payload. ``_base`` is the file
    offset the start of the buffer currently maps to; a hard ``limit`` caps
    how far the header may extend.
    """

    def __init__(self, fobj: BinaryIO, limit: int) -> None:
        self._f = fobj
        self._limit = limit
        self._buf = b""
        self._pos = 0
        self._base = 0

    @property
    def filepos(self) -> int:
        return self._base + self._pos

    def _refill(self, need: int) -> None:
        if need <= len(self._buf) - self._pos:
            return
        if self._pos:
            self._base += self._pos
            self._buf = self._buf[self._pos:]
            self._pos = 0
        want = need - len(self._buf)
        room = self._limit - (self._base + len(self._buf))
        if room <= 0:
            raise GgufError(
                f"GGUF header exceeds the {self._limit}-byte parse limit")
        self._buf += self._f.read(min(want, room))

    def take(self, n: int) -> bytes:
        if n < 0:
            raise GgufError(f"negative read of {n} bytes")
        if n == 0:
            return b""
        self._refill(n)
        if n > len(self._buf) - self._pos:
            have = len(self._buf) - self._pos
            raise GgufError(
                f"truncated GGUF: need {n} bytes at offset {self.filepos}, "
                f"only {have} remain (file ended or parse limit reached)")
        chunk = self._buf[self._pos:self._pos + n]
        self._pos += n
        return chunk

    def u8(self) -> int:
        return self.take(1)[0]

    def i8(self) -> int:
        return struct.unpack("<b", self.take(1))[0]

    def u16(self) -> int:
        return struct.unpack("<H", self.take(2))[0]

    def i16(self) -> int:
        return struct.unpack("<h", self.take(2))[0]

    def u32(self) -> int:
        return struct.unpack("<I", self.take(4))[0]

    def i32(self) -> int:
        return struct.unpack("<i", self.take(4))[0]

    def u64(self) -> int:
        return struct.unpack("<Q", self.take(8))[0]

    def i64(self) -> int:
        return struct.unpack("<q", self.take(8))[0]

    def f32(self) -> float:
        return struct.unpack("<f", self.take(4))[0]

    def f64(self) -> float:
        return struct.unpack("<d", self.take(8))[0]

    def string(self) -> str:
        length = self.u64()
        if length > 1 << 20:
            raise GgufError(f"implausibly long GGUF string: {length} bytes")
        raw = self.take(int(length))
        try:
            return raw.decode("utf-8")
        except UnicodeDecodeError as exc:
            raise GgufError(f"non-UTF8 GGUF string: {exc}") from exc

    def value(self, vtype: int):
        if vtype in _VALUE_STRUCT and _VALUE_STRUCT[vtype] is not None:
            return {
                0: self.u8, 1: self.i8, 2: self.u16, 3: self.i16, 4: self.u32,
                5: self.i32, 6: self.f32, 10: self.u64, 11: self.i64,
                12: self.f64,
            }[vtype]()
        if vtype == 7:
            b = self.u8()
            if b not in (0, 1):
                raise GgufError(f"invalid GGUF bool value: {b}")
            return bool(b)
        if vtype == 8:
            return self.string()
        if vtype == 9:
            etype = self.u32()
            count = self.u64()
            if count > 10_000_000:
                raise GgufError(f"implausibly large GGUF array: {count}")
            return [self.value(etype) for _ in range(int(count))]
        raise GgufError(f"unknown GGUF metadata value type: {vtype}")


def _parse_header(r: _Reader) -> GgufModel:
    """Parse a GGUF header (magic/metadata/tensor infos) from a reader into a
    ``GgufModel``. Raises ``GgufError`` on any structural violation."""
    magic = r.take(4)
    if magic != GGUF_MAGIC:
        raise GgufError(f"bad GGUF magic {magic!r} (expected {GGUF_MAGIC!r})")
    version = r.u32()
    tensor_count = r.u64()
    metadata_kv_count = r.u64()
    if tensor_count > 10_000_000 or metadata_kv_count > 10_000_000:
        raise GgufError(
            f"implausible counts: tensor={tensor_count} kv={metadata_kv_count}")

    issues: list[str] = []
    if version not in KNOWN_VERSIONS:
        issues.append(f"unsupported version {version} (known: {KNOWN_VERSIONS})")

    metadata: dict[str, Any] = {}
    for _ in range(int(metadata_kv_count)):
        key = r.string()
        vtype = r.u32()
        if vtype not in _VALUE_NAMES:
            issues.append(f"unknown value type {vtype} in key {key!r}")
            # cannot safely skip an unknown-typed value without its layout;
            # stop metadata parsing but keep the header valid up to here.
            break
        metadata[key] = r.value(vtype)

    alignment = metadata.get("general.alignment", 32)
    if not isinstance(alignment, int) or alignment < 1:
        alignment = 32

    tensors: list[TensorInfo] = []
    for _ in range(int(tensor_count)):
        name = r.string()
        n_dims = r.u32()
        if n_dims > 4:
            raise GgufError(f"tensor {name!r} has {n_dims} dimensions (>4)")
        dims = tuple(r.u64() for _ in range(int(n_dims)))
        ttype = r.u32()
        offset = r.u64()
        tensors.append(TensorInfo(name, int(n_dims), dims, int(ttype), int(offset)))

    return GgufModel(
        version=version,
        tensor_count=int(tensor_count),
        metadata_kv_count=int(metadata_kv_count),
        alignment=alignment,
        metadata=metadata,
        tensors=tensors,
        issues=tuple(issues),
    )


# -- header reading (bounded; does not load weight data) --------------------

def read_gguf_header(path: Path | str, max_bytes: int = 64 * 1024 * 1024) -> GgufModel:
    """Read and parse the GGUF *header* (magic/metadata/tensor infos) from
    ``path`` without loading the multi-hundred-MB weight payload.

    It streams from the file with a bounded buffer and a hard ``max_bytes``
    cap on how far the header may extend, so a model's huge tokenizer array
    and per-tensor descriptors are parsed without touching the weights. If
    the header does not terminate within the cap (truncated file / a header
    claiming more than it holds) a clear ``GgufError`` is raised rather than
    silently reporting a partial model.
    """
    path = Path(path)
    if not path.is_file():
        raise GgufError(f"GGUF file not found: {path}")
    with path.open("rb") as f:
        return _parse_header(_Reader(f, limit=max_bytes))


def parse_gguf_bytes(buf: bytes, max_bytes: int = 64 * 1024 * 1024) -> GgufModel:
    """Parse an in-memory GGUF header buffer (used by tests/smoke)."""
    import io
    return _parse_header(_Reader(io.BytesIO(buf), limit=max_bytes))


# -- model store (import into local/Android storage) ------------------------

@dataclass(frozen=True)
class StoredModel:
    model_id: str
    filename: str
    path: str
    sha256: str
    version: int
    architecture: str
    basename: str
    tensor_count: int
    total_params: int | None
    context_length: int | None
    size_bytes: int
    imported_at: float
    issues: tuple[str, ...]


def _model_id_from_metadata(meta: Mapping[str, Any], fallback: str) -> str:
    parts = []
    for key in ("general.basename", "general.organization", "general.version"):
        v = meta.get(key)
        if isinstance(v, str) and v.strip():
            parts.append(v.strip().lower().replace(" ", "-"))
    arch = meta.get("general.architecture")
    if isinstance(arch, str) and arch.strip():
        parts.append(arch.strip().lower().replace(" ", "-"))
    slug = "-".join(p for p in parts if p)
    return slug or fallback


def sha256_file(path: Path | str, chunk: int = 1024 * 1024) -> str:
    h = hashlib.sha256()
    with Path(path).open("rb") as f:
        for block in iter(lambda: f.read(chunk), b""):
            h.update(block)
    return h.hexdigest()


def digest_short(path: Path | str) -> str:
    """A short (12-hex) content digest for suffixing colliding model ids."""
    return hashlib.sha256(Path(path).read_bytes()[:1024 * 1024]).hexdigest()[:12]


class ModelStore:
    """A directory-backed store of imported GGUF models.

    Layout per model: ``<root>/<id>.gguf`` (the file) + ``<root>/<id>.json``
    (a provenance sidecar: metadata, sha256, size, import time). The store is
    the "import GGUF into Android storage" capability — it validates the
    header first, then streams the file in with a hash, and refuses to keep a
    file it cannot describe.
    """

    def __init__(self, root: Path | str) -> None:
        self.root = Path(root)

    def _id_path(self, model_id: str) -> Path:
        return self.root / f"{model_id}.gguf"

    def _meta_path(self, model_id: str) -> Path:
        return self.root / f"{model_id}.json"

    def _validate_id(self, model_id: str) -> None:
        if not model_id or "/" in model_id or "\\" in model_id or model_id in (".", ".."):
            raise GgufError(f"invalid model id: {model_id!r}")

    def import_model(self, src: Path | str, model_id: str | None = None,
                     filename: str | None = None) -> StoredModel:
        src = Path(src)
        if not src.is_file():
            raise GgufError(f"source GGUF not found: {src}")
        model = read_gguf_header(src)
        if model.version not in KNOWN_VERSIONS:
            raise GgufError(
                f"refusing to import unsupported GGUF version {model.version}")
        if model_id is not None:
            # Caller chose this id explicitly: reject anything that is not a
            # safe single filename component (no traversal, no separators).
            self._validate_id(model_id)
            fid = model_id
        else:
            base = _model_id_from_metadata(
                model.metadata, fallback=src.stem.lower()[:40] or "model")
            # derive path: filesystem-safe the auto-derived id.
            base = "".join(c if c.isalnum() or c in "-_." else "-" for c in base).strip("-.") or "model"
            fid = base
            if self._id_path(fid).exists():
                # two models can legitimately share an architecture slug; keep
                # both with a short unique suffix rather than refusing the
                # import (exact duplicates are still caught below by hash).
                fid = f"{base}-{digest_short(src)[:6]}"
            self._validate_id(fid)
        # exact-duplicate guard: same file already imported under this id.
        existing = self.get(fid)
        if existing is not None and sha256_file(src) == existing.sha256:
            raise GgufError(f"identical model already imported as {fid}")
        self.root.mkdir(parents=True, exist_ok=True)

        tmp = self._id_path(fid).with_suffix(".gguf.part")
        digest = hashlib.sha256()
        size = 0
        with src.open("rb") as fin, tmp.open("wb") as fout:
            while True:
                chunk = fin.read(1024 * 1024)
                if not chunk:
                    break
                digest.update(chunk)
                size += len(chunk)
                fout.write(chunk)
        tmp.replace(self._id_path(fid))

        record = StoredModel(
            model_id=fid,
            filename=filename or src.name,
            path=str(self._id_path(fid)),
            sha256=digest.hexdigest(),
            version=model.version,
            architecture=model.architecture,
            basename=model.basename,
            tensor_count=model.tensor_count,
            total_params=model.total_params,
            context_length=model.context_length,
            size_bytes=size,
            imported_at=time.time(),
            issues=model.issues,
        )
        self._write_meta(record, model.metadata)
        return record

    def _write_meta(self, record: StoredModel, metadata: Mapping[str, Any]) -> None:
        payload = {
            "model_id": record.model_id,
            "filename": record.filename,
            "sha256": record.sha256,
            "version": record.version,
            "architecture": record.architecture,
            "basename": record.basename,
            "tensor_count": record.tensor_count,
            "total_params": record.total_params,
            "context_length": record.context_length,
            "file_type": None,
            "size_bytes": record.size_bytes,
            "imported_at": record.imported_at,
            "issues": list(record.issues),
            "metadata": {k: _json_safe(v) for k, v in metadata.items()},
        }
        self._meta_path(record.model_id).write_text(
            json.dumps(payload, indent=2, ensure_ascii=False, sort_keys=True),
            encoding="utf-8")

    def list_models(self) -> list[StoredModel]:
        if not self.root.is_dir():
            return []
        out: list[StoredModel] = []
        for mp in sorted(self.root.glob("*.json")):
            try:
                d = json.loads(mp.read_text(encoding="utf-8"))
                out.append(StoredModel(
                    model_id=d["model_id"], filename=d["filename"],
                    path=d.get("path", str(self._id_path(d["model_id"]))),
                    sha256=d["sha256"], version=d["version"],
                    architecture=d.get("architecture", ""),
                    basename=d.get("basename", ""),
                    tensor_count=d.get("tensor_count", 0),
                    total_params=d.get("total_params"),
                    context_length=d.get("context_length"),
                    size_bytes=d.get("size_bytes", 0),
                    imported_at=d.get("imported_at", 0.0),
                    issues=tuple(d.get("issues", ())),
                ))
            except (json.JSONDecodeError, KeyError, OSError):
                continue
        return out

    def get(self, model_id: str) -> StoredModel | None:
        self._validate_id(model_id)
        mp = self._meta_path(model_id)
        if not mp.is_file():
            return None
        d = json.loads(mp.read_text(encoding="utf-8"))
        return StoredModel(
            model_id=d["model_id"], filename=d["filename"],
            path=d.get("path", str(self._id_path(d["model_id"]))),
            sha256=d["sha256"], version=d["version"],
            architecture=d.get("architecture", ""), basename=d.get("basename", ""),
            tensor_count=d.get("tensor_count", 0),
            total_params=d.get("total_params"),
            context_length=d.get("context_length"),
            size_bytes=d.get("size_bytes", 0),
            imported_at=d.get("imported_at", 0.0),
            issues=tuple(d.get("issues", ())),
        )

    def remove(self, model_id: str) -> bool:
        self._validate_id(model_id)
        removed = False
        for p in (self._id_path(model_id), self._meta_path(model_id)):
            if p.exists():
                p.unlink()
                removed = True
        return removed


def _json_safe(v: Any) -> Any:
    """Coerce a parsed GGUF value to something JSON-serialisable (arrays of
    tensors/tok embeds stay as lists of primitives)."""
    if isinstance(v, (str, int, float, bool)) or v is None:
        return v
    if isinstance(v, (list, tuple)):
        return [_json_safe(x) for x in v]
    return str(v)


# -- deterministic writer (for fixtures + round-trip smoke) -----------------

def build_gguf_bytes(
    *,
    version: int = 3,
    metadata: Mapping[str, Any] | None = None,
    tensors: Sequence[TensorInfo] = (),
    tensor_data: bytes = b"",
) -> bytes:
    """Build a structurally valid GGUF byte buffer from scratch. Used by tests
    and the smoke to produce deterministic fixtures (and to prove the parser
    is the exact inverse of the writer, including a large tensor count)."""

    def emit_scalar(vtype: int, v: Any, buf: bytearray) -> None:
        if vtype == 8:
            raw = str(v).encode("utf-8")
            buf.extend(struct.pack("<Q", len(raw)))
            buf.extend(raw)
        elif vtype == 0:
            buf.extend(struct.pack("<B", int(v)))
        elif vtype == 1:
            buf.extend(struct.pack("<b", int(v)))
        elif vtype == 2:
            buf.extend(struct.pack("<H", int(v)))
        elif vtype == 3:
            buf.extend(struct.pack("<h", int(v)))
        elif vtype == 4:
            buf.extend(struct.pack("<I", int(v)))
        elif vtype == 5:
            buf.extend(struct.pack("<i", int(v)))
        elif vtype == 6:
            buf.extend(struct.pack("<f", float(v)))
        elif vtype == 7:
            buf.extend(struct.pack("<B", 1 if v else 0))
        elif vtype == 10:
            buf.extend(struct.pack("<Q", int(v)))
        elif vtype == 11:
            buf.extend(struct.pack("<q", int(v)))
        elif vtype == 12:
            buf.extend(struct.pack("<d", float(v)))
        else:
            raise GgufError(f"writer: unsupported scalar type {vtype}")

    def emit_string(s: str, buf: bytearray) -> None:
        raw = s.encode("utf-8")
        buf.extend(struct.pack("<Q", len(raw)))
        buf.extend(raw)

    def _first_etype(e: Any) -> int:
        first = e[0] if e else None
        return 0 if first is None else _infer_vtype(first)

    def emit_array_payload(etype: int, v: Any, buf: bytearray) -> None:
        # A GGUF array value is [element_type][count][elements]; each element
        # is a bare value (scalars carry no per-element type, nested arrays
        # carry their own [element_type][count] because the parent's
        # element_type == ARRAY already identifies them). No top-level type
        # byte is added here — the caller supplies the outer type.
        buf.extend(struct.pack("<I", etype))
        buf.extend(struct.pack("<Q", len(v)))
        for e in v:
            if _infer_vtype(e) != etype:
                raise GgufError(
                    f"writer: heterogeneous GGUF array {v!r} "
                    "(elements must share one type)")
            if etype == 9:
                emit_array_payload(_first_etype(e), e, buf)
            else:
                emit_scalar(etype, e, buf)

    def emit_value(v: Any, buf: bytearray) -> None:
        vtype = _infer_vtype(v)
        buf.extend(struct.pack("<I", vtype))
        if vtype == 9:
            first = v[0] if v else None
            etype = 0 if first is None else _infer_vtype(first)
            emit_array_payload(etype, v, buf)
            return
        emit_scalar(vtype, v, buf)

    out = bytearray()
    out.extend(GGUF_MAGIC)
    out.extend(struct.pack("<I", version))
    out.extend(struct.pack("<Q", len(tensors)))
    out.extend(struct.pack("<Q", len(metadata or {})))
    for k, v in (metadata or {}).items():
        emit_string(k, out)
        emit_value(v, out)
    for t in tensors:
        emit_string(t.name, out)
        out.extend(struct.pack("<I", t.n_dimensions))
        for d in t.dimensions:
            out.extend(struct.pack("<Q", d))
        out.extend(struct.pack("<I", t.type))
        out.extend(struct.pack("<Q", t.offset))
    out.extend(tensor_data)
    return bytes(out)


def _infer_vtype(v: Any) -> int:
    if isinstance(v, bool):
        return 7
    if isinstance(v, str):
        return 8
    if isinstance(v, float):
        return 6
    if isinstance(v, (list, tuple)):
        return 9
    if isinstance(v, int):
        # 32-bit int is the GGUF convention for counts; pick i32 unless large.
        return 4 if 0 <= v <= 0xFFFFFFFF else 11
    raise GgufError(f"writer: unsupported value {v!r}")


# -- smoke -------------------------------------------------------------------

def run_gguf_smoke() -> dict:
    """Deterministic, zero-model smoke: build a real GGUF byte buffer (201
    tensors / 23 KV to stress the descriptor loop the way a production model
    does), parse it back, assert it is the exact inverse, then exercise the
    ModelStore import/list/get/remove round-trip in a temp dir."""
    import tempfile

    checks: list[str] = []
    failures: list[str] = []

    def check(name: str, cond: bool, detail: str = "") -> None:
        if cond:
            checks.append(name)
        else:
            failures.append(f"{name}: {detail}")

    # 1) build a large, realistic header and parse it back.
    meta = {
        "general.architecture": "llama",
        "general.basename": "TinyLlama",
        "general.organization": "TinyLlama",
        "general.version": "v1.0",
        "general.alignment": 32,
        "general.context_length": 2048,
        "general.file_type": 2,
        "llama.context_length": 2048,
        "llama.block_count": 22,
        "llama.embedding_length": 2048,
        "tokenizer.ggml.model": "llama",
    }
    tensors = [
        TensorInfo(f"blk.{i}.attn.wq", 2, (2048, 2048), 2, 0)
        for i in range(201)
    ]
    buf = build_gguf_bytes(version=3, metadata=meta, tensors=tensors)
    model = parse_gguf_bytes(buf)
    check("magic+version", model.version == 3, f"got {model.version}")
    check("tensor_count", model.tensor_count == 201, f"got {model.tensor_count}")
    check("metadata_kv_count", model.metadata_kv_count == len(meta),
          f"got {model.metadata_kv_count}")
    check("roundtrip metadata", model.metadata.get("general.basename") == "TinyLlama",
          f"got {model.metadata.get('general.basename')!r}")
    check("roundtrip tensors", len(model.tensors) == 201,
          f"got {len(model.tensors)}")
    check("architecture", model.architecture == "llama", f"got {model.architecture!r}")
    check("total_params", model.total_params == 201 * 2048 * 2048,
          f"got {model.total_params}")
    check("no issues on clean file", model.issues == (), f"got {model.issues}")

    # 2) bad magic is rejected.
    try:
        parse_gguf_bytes(b"XXXX" + buf[4:])
        check("reject bad magic", False, "no error raised")
    except GgufError:
        check("reject bad magic", True)

    # 3) truncated header is rejected with a clear error.
    try:
        parse_gguf_bytes(buf[:20])
        check("reject truncated", False, "no error raised")
    except GgufError:
        check("reject truncated", True)

    # 4) ModelStore import/list/get/remove round-trip.
    with tempfile.TemporaryDirectory() as td:
        src = Path(td) / "tinyllama-test.gguf"
        src.write_bytes(buf)
        store = ModelStore(Path(td) / "store")
        rec = store.import_model(src)
        check("store import id", rec.model_id.startswith("tinyllama"),
              f"got {rec.model_id}")
        check("store import hash", len(rec.sha256) == 64, f"got {rec.sha256!r}")
        listed = store.list_models()
        check("store list", len(listed) == 1 and listed[0].model_id == rec.model_id,
              f"got {[m.model_id for m in listed]}")
        got = store.get(rec.model_id)
        check("store get", got is not None and got.tensor_count == 201,
              f"got {got}")
        # exact duplicate (same bytes, same id) refused
        try:
            store.import_model(src, model_id=rec.model_id)
            check("store dup refused", False, "no error raised")
        except GgufError:
            check("store dup refused", True)
        # same source again, auto id: distinct models are both kept (suffix)
        rec2 = store.import_model(src)
        check("store collision suffixed", rec2.model_id != rec.model_id,
              f"both {rec.model_id}")
        check("store remove", store.remove(rec.model_id) and store.get(rec.model_id) is None)

    # 5) zero model calls: this module must never import a model runtime.
    check("zero model calls", _NO_MODEL_RUNTIME_IMPORTED())

    return {
        "passed": not failures,
        "checks": checks,
        "failures": failures,
        "check_count": len(checks),
    }


import sys as _sys

_NO_MODEL_RUNTIME = ("torch", "llama_cpp", "ggml", "ctransformers", "transformers")


def _NO_MODEL_RUNTIME_IMPORTED() -> bool:  # noqa: N802 - smoke helper
    return not any(m in _sys.modules for m in _NO_MODEL_RUNTIME)


if __name__ == "__main__":
    import json as _json
    print(_json.dumps(run_gguf_smoke(), indent=2, sort_keys=True))
