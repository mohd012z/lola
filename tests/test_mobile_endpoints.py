"""Tests for the lola_mobile GUI endpoint layer (the pure handler functions).

These cover the new mobile surfaces: GGUF model import/list/remove, the
per-runtime capability envelope, and the editable display/profile store.
They exercise the *same* functions the HTTP handler delegates to, so a green
here means the button functions have a working backend — without spinning up
a socket (the handler wiring is verified live on the real server).

``lola_mobile`` is imported because it is the actual module under test; its
module-level stores are monkeypatched to temp dirs so nothing touches
``.lola-mobile/`` state.
"""
from __future__ import annotations

from pathlib import Path

import pytest

import lola_mobile as M
from lola_gguf import TensorInfo, build_gguf_bytes
from lola_preferences import Preferences, Profile, ProfileStore


def _gguf_bytes(params: int = 1_100_000_000) -> bytes:
    """A valid GGUF whose single tensor implies ~`params` parameters."""
    # 2048 x N tensor: choose N so the product is near the requested count.
    n = max(1, params // 2048)
    meta = {
        "general.architecture": "llama",
        "general.basename": "TinyLlama",
        "general.organization": "TinyLlama",
        "general.version": "v1.0",
        "llama.context_length": 2048,
    }
    return build_gguf_bytes(version=3, metadata=meta,
                            tensors=[TensorInfo("w", 2, (2048, n), 2, 0)])


@pytest.fixture()
def isolated_stores(tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    """Point lola_mobile's module-level stores at a temp tree."""
    model_store = M.ModelStore(tmp_path / "models")
    profile_store = ProfileStore(tmp_path / "profiles")
    monkeypatch.setattr(M, "MODEL_STORE", model_store)
    monkeypatch.setattr(M, "PROFILE_STORE", profile_store)
    return tmp_path, model_store, profile_store


def _stage_gguf(root: Path, name: str = "tiny.gguf") -> Path:
    p = root / name
    p.write_bytes(_gguf_bytes())
    return p


# -- model import / list / remove --------------------------------------------

def test_models_import_from_upload(isolated_stores):
    root, model_store, _ = isolated_stores
    staged = _stage_gguf(root, "uploaded.gguf")
    result = M.models_import_from_upload(staged)
    assert result["ok"] is True
    assert len(result["sha256"]) == 64
    assert result["size_bytes"] == staged.stat().st_size
    listing = M.models_list()["models"]
    assert len(listing) == 1
    assert listing[0]["architecture"] == "llama"
    assert listing[0]["version"] == 3


def test_models_import_by_path_inside_allowed_dir(isolated_stores):
    root, _, _ = isolated_stores
    # UPLOAD_DIR is the module's real uploads dir — stage a copy there so the
    # path check has an allowed root independent of the temp tree.
    staged = M.UPLOAD_DIR / "test_import_by_path.gguf"
    M.UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
    try:
        staged.write_bytes(_gguf_bytes())
        result = M.models_import_by_path(str(staged))
        assert result["ok"] is True
        # cleanup the model so the test is self-contained
        M.MODEL_STORE.remove(result["model"])
    finally:
        staged.unlink(missing_ok=True)


def test_models_import_by_path_outside_allowed_dir_rejected(isolated_stores):
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        bad = Path(td) / "outside.gguf"
        bad.write_bytes(_gguf_bytes())
        with pytest.raises(Exception, match="within the Lola mobile dirs"):
            M.models_import_by_path(str(bad))


def test_models_import_rejects_non_gguf(isolated_stores):
    root, _, _ = isolated_stores
    fake = root / "notgguf.gguf"
    fake.write_bytes(b"this is not a gguf header, just text")
    with pytest.raises(Exception):
        M.models_import_from_upload(fake)


def test_models_remove(isolated_stores):
    root, _, _ = isolated_stores
    staged = _stage_gguf(root)
    result = M.models_import_from_upload(staged)
    assert M.models_remove(result["model"])["ok"] is True
    assert M.models_list()["models"] == []
    with pytest.raises(Exception, match="not found"):
        M.models_remove(result["model"])


# -- capability envelope -----------------------------------------------------

def test_envelope_android_offline_has_no_model_rungs(isolated_stores):
    env = M.envelope_for("android")
    assert env["runtime"] == "android"
    assert "L5" not in env["reachable_levels"]
    assert "L6" not in env["reachable_levels"]
    assert "L7" not in env["reachable_levels"]


def test_envelope_gains_L5_after_gguf_import(isolated_stores):
    root, _, _ = isolated_stores
    before = M.envelope_for("android")
    assert "L5" not in before["reachable_levels"]
    staged = _stage_gguf(root)
    M.models_import_from_upload(staged)
    after = M.envelope_for("android")
    assert "L5" in after["reachable_levels"]
    # same kernel across the change
    assert before["protocol"] == after["protocol"]
    assert before["evidence_classes"] == after["evidence_classes"]


def test_envelope_web_and_heavy(isolated_stores):
    root, _, _ = isolated_stores
    web = M.envelope_for("web")
    assert "L7" in web["reachable_levels"]
    staged = _stage_gguf(root)
    M.models_import_from_upload(staged)
    heavy = M.envelope_for("desktop")
    assert "L5" in heavy["reachable_levels"]
    assert "L7" in heavy["reachable_levels"]
    assert heavy["protocol"] == web["protocol"]


# -- profiles / settings -----------------------------------------------------

def test_profiles_save_and_roundtrip(isolated_stores):
    res = M.profiles_save("phone", {
        "font_size": 22, "tts_enabled": True, "tts_rate": 1.2,
        "chat_style": "detailed", "template": "T", "instruction": "I"})
    assert res["ok"] is True and res["active"] == "phone"
    payload = M.profiles_payload()
    assert payload["profiles"] == ["phone"]
    assert payload["active"]["name"] == "phone"
    assert payload["active"]["preferences"]["font_size"] == 22
    assert payload["active"]["preferences"]["tts_enabled"] is True
    assert "concise" in payload["chatStyles"]


def test_profiles_save_rejects_out_of_range_font(isolated_stores):
    with pytest.raises(Exception):
        M.profiles_save("bad", {"font_size": 999})


def test_profiles_default_when_none_saved(isolated_stores):
    payload = M.profiles_payload()
    assert payload["active"]["preferences"]["font_size"] == M.Preferences().font_size
