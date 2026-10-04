"""Tests for lola_gguf — GGUF header reader + portable model store.

Deterministic, zero-model. The format constants were verified against the
ggml-org spec and a real TinyLlama-1.1B Q4_K_M artifact before these tests;
the writer (``build_gguf_bytes``) is the exact inverse of the parser, which
is what makes the round-trip fixtures trustworthy.
"""
from __future__ import annotations

import json
from pathlib import Path

import pytest

from lola_gguf import (
    GGUF_MAGIC,
    GgufError,
    ModelStore,
    TensorInfo,
    build_gguf_bytes,
    parse_gguf_bytes,
    read_gguf_header,
    run_gguf_smoke,
)


def _tensors(n: int = 5) -> list[TensorInfo]:
    return [
        TensorInfo(f"t{i}", 2, (4, 8), 2, 0) for i in range(n)
    ]


def _meta() -> dict:
    return {
        "general.architecture": "llama",
        "general.basename": "TinyLlama",
        "general.organization": "TinyLlama",
        "general.version": "v1.0",
        "general.alignment": 32,
        "llama.context_length": 2048,
        "llama.block_count": 22,
        "tokenizer.ggml.model": "llama",
        "tokenizer.ggml.tokens": ["", "[UNK]", "[PAD]"],
    }


# -- parser / writer round-trip ----------------------------------------------

def test_roundtrip_metadata_and_tensors():
    buf = build_gguf_bytes(version=3, metadata=_meta(), tensors=_tensors())
    m = parse_gguf_bytes(buf)
    assert m.version == 3
    assert m.tensor_count == 5
    assert m.metadata_kv_count == len(_meta())
    assert m.metadata["general.architecture"] == "llama"
    assert m.metadata["tokenizer.ggml.tokens"] == ["", "[UNK]", "[PAD]"]
    assert [t.name for t in m.tensors] == [f"t{i}" for i in range(5)]
    assert m.tensors[0].dimensions == (4, 8)
    assert m.issues == ()


def test_total_params_is_product_sum():
    buf = build_gguf_bytes(
        version=3, metadata=_meta(),
        tensors=[TensorInfo("a", 2, (2, 3), 2, 0),
                 TensorInfo("b", 1, (7,), 0, 0)])
    m = parse_gguf_bytes(buf)
    assert m.total_params == 2 * 3 + 7


def test_scalar_value_types_roundtrip():
    meta = {
        "a.u8": 255, "a.i8": -3, "a.u16": 65535, "a.i16": -12,
        "a.u32": 4294967295, "a.i32": -1, "a.f32": 0.5, "a.bool": True,
        "a.u64": 2 ** 40, "a.i64": -(2 ** 40), "a.f64": -1.25,
    }
    m = parse_gguf_bytes(build_gguf_bytes(version=3, metadata=meta, tensors=[]))
    for k, v in meta.items():
        assert m.metadata[k] == v, k


def test_nested_array_roundtrip():
    meta = {"arr": [[1, 2], [3, 4]]}
    m = parse_gguf_bytes(build_gguf_bytes(version=3, metadata=meta, tensors=[]))
    assert m.metadata["arr"] == [[1, 2], [3, 4]]


def test_bad_magic_rejected():
    with pytest.raises(GgufError, match="bad GGUF magic"):
        parse_gguf_bytes(b"XXXX" + build_gguf_bytes(version=3, tensors=[]) [4:])


def test_truncated_header_rejected():
    buf = build_gguf_bytes(version=3, metadata=_meta(), tensors=_tensors())
    with pytest.raises(GgufError, match="truncated GGUF"):
        parse_gguf_bytes(buf[:30])


def test_implausible_counts_rejected():
    # hand-assembled header claiming 2^40 tensors
    import struct
    buf = GGUF_MAGIC + struct.pack("<I", 3) + struct.pack("<Q", 2 ** 40) + struct.pack("<Q", 0)
    with pytest.raises(GgufError, match="implausible counts"):
        parse_gguf_bytes(buf)


def test_unknown_version_flagged_not_fatal():
    m = parse_gguf_bytes(build_gguf_bytes(version=99, metadata={"general.architecture": "llama"}, tensors=[]))
    assert any("unsupported version 99" in i for i in m.issues)


def test_large_tensor_count_stress():
    # 201 tensors — matches the production artifact used for validation.
    buf = build_gguf_bytes(version=3, metadata=_meta(), tensors=_tensors(201))
    m = parse_gguf_bytes(buf)
    assert m.tensor_count == 201
    assert len(m.tensors) == 201


# -- file reader (bounded streaming) -----------------------------------------

def test_read_gguf_header_from_file(tmp_path: Path):
    src = tmp_path / "model.gguf"
    src.write_bytes(build_gguf_bytes(version=3, metadata=_meta(), tensors=_tensors()))
    m = read_gguf_header(src)
    assert m.architecture == "llama"
    assert m.tensor_count == 5
    assert m.context_length == 2048


def test_read_gguf_header_missing_file(tmp_path: Path):
    with pytest.raises(GgufError, match="not found"):
        read_gguf_header(tmp_path / "nope.gguf")


def test_read_gguf_header_parse_limit(tmp_path: Path):
    # A huge tokenizer array; a tiny parse limit must fail cleanly.
    src = tmp_path / "big.gguf"
    src.write_bytes(build_gguf_bytes(
        version=3,
        metadata={"general.architecture": "llama", "tok": [str(i) for i in range(5000)]},
        tensors=_tensors(10)))
    with pytest.raises(GgufError, match="parse limit"):
        read_gguf_header(src, max_bytes=512)


# -- model store --------------------------------------------------------------

def _store_src(tmp_path: Path) -> Path:
    src = tmp_path / "tinyllama-test.gguf"
    src.write_bytes(build_gguf_bytes(version=3, metadata=_meta(), tensors=_tensors(10)))
    return src


def test_store_import_and_list(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    rec = store.import_model(_store_src(tmp_path))
    assert rec.filename.endswith("tinyllama-test.gguf")
    assert rec.model_id.startswith("tinyllama")
    assert len(rec.sha256) == 64
    assert rec.version == 3
    assert rec.architecture == "llama"
    listed = store.list_models()
    assert [m.model_id for m in listed] == [rec.model_id]
    got = store.get(rec.model_id)
    assert got is not None and got.tensor_count == 10
    assert Path(rec.path).is_file()


def test_store_import_rejects_bad_version(tmp_path: Path):
    bad = tmp_path / "bad.gguf"
    bad.write_bytes(build_gguf_bytes(version=99, metadata={"general.architecture": "llama"}, tensors=[]))
    with pytest.raises(GgufError, match="unsupported GGUF version"):
        ModelStore(tmp_path / "store").import_model(bad)


def test_store_import_rejects_non_gguf(tmp_path: Path):
    fake = tmp_path / "fake.gguf"
    fake.write_bytes(b"not a gguf file at all, just text")
    with pytest.raises(GgufError):
        ModelStore(tmp_path / "store").import_model(fake)


def test_store_exact_duplicate_refused(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    rec = store.import_model(_store_src(tmp_path), model_id="dup")
    with pytest.raises(GgufError, match="identical model already imported"):
        store.import_model(_store_src(tmp_path), model_id="dup")
    assert rec is not None


def test_store_collision_gets_suffix(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    first = store.import_model(_store_src(tmp_path))
    second = store.import_model(_store_src(tmp_path))
    assert first.model_id != second.model_id
    assert len(store.list_models()) == 2


def test_store_remove(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    rec = store.import_model(_store_src(tmp_path))
    assert store.remove(rec.model_id) is True
    assert store.get(rec.model_id) is None
    assert store.remove(rec.model_id) is False


def test_store_meta_sidecar_is_valid_json(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    rec = store.import_model(_store_src(tmp_path))
    d = json.loads((tmp_path / "store" / f"{rec.model_id}.json").read_text())
    assert d["sha256"] == rec.sha256
    assert d["metadata"]["general.architecture"] == "llama"
    assert d["tensor_count"] == 10


def test_store_id_traversal_refused(tmp_path: Path):
    store = ModelStore(tmp_path / "store")
    with pytest.raises(GgufError):
        store.import_model(_store_src(tmp_path), model_id="../escape")
    with pytest.raises(GgufError):
        store.get("../../etc/passwd")


# -- smoke --------------------------------------------------------------------

def test_smoke_passes():
    s = run_gguf_smoke()
    assert s["passed"], s["failures"]
    assert s["check_count"] >= 15
