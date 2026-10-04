"""Tests for lola_preferences — the editable display/interaction layer."""
from __future__ import annotations

from pathlib import Path

import pytest

from lola_preferences import (
    CHAT_STYLES,
    MAX_FONT_SIZE,
    MAX_PROFILE_NAME,
    MAX_TEXT_FIELD,
    MIN_FONT_SIZE,
    DEFAULT_FONT_SIZE,
    Preferences,
    Profile,
    ProfileError,
    ProfileStore,
    run_preferences_smoke,
)


def test_defaults_are_the_documented_floor():
    p = Preferences()
    assert p.font_size == DEFAULT_FONT_SIZE
    assert p.tts_enabled is False
    assert p.chat_style in CHAT_STYLES


def test_with_update_returns_checked_copy():
    p = Preferences()
    q = p.with_update(font_size=24, tts_enabled=True)
    assert q.font_size == 24 and q.tts_enabled
    assert p.font_size == DEFAULT_FONT_SIZE  # original unchanged (frozen)


def test_with_update_rejects_unknown_field():
    with pytest.raises(ProfileError, match="unknown preference"):
        Preferences().with_update(bogus=1)


@pytest.mark.parametrize("fs", [MIN_FONT_SIZE - 1, MAX_FONT_SIZE + 1, 0, -5])
def test_font_size_range(fs):
    with pytest.raises(ProfileError, match="font_size"):
        Preferences(font_size=fs)


def test_font_size_must_be_int():
    with pytest.raises(ProfileError, match="font_size"):
        Preferences(font_size=18.5)  # type: ignore[arg-type]


def test_tts_rate_range():
    with pytest.raises(ProfileError, match="tts_rate"):
        Preferences(tts_rate=99.0)
    with pytest.raises(ProfileError, match="tts_rate"):
        Preferences(tts_rate=0.1)


def test_chat_style_must_be_known():
    with pytest.raises(ProfileError, match="chat_style"):
        Preferences(chat_style="nonsense")


def test_text_field_cap():
    with pytest.raises(ProfileError, match="template"):
        Preferences(template="x" * (MAX_TEXT_FIELD + 1))
    with pytest.raises(ProfileError, match="instruction"):
        Preferences(instruction="x" * (MAX_TEXT_FIELD + 1))


def test_from_dict_is_strict_and_drops_unknown():
    p = Preferences.from_dict({"font_size": 20, "junk": 123, "tts_enabled": True})
    assert p.font_size == 20 and p.tts_enabled
    assert not hasattr(p, "junk")


def test_profile_name_validation():
    with pytest.raises(ProfileError, match="non-empty"):
        Profile(name="", preferences=Preferences())
    with pytest.raises(ProfileError, match="exceeds"):
        Profile(name="x" * (MAX_PROFILE_NAME + 1), preferences=Preferences())
    with pytest.raises(ProfileError, match="invalid profile name"):
        Profile(name="../../evil", preferences=Preferences())


# -- store round-trip ---------------------------------------------------------

def test_store_save_list_get(tmp_path: Path):
    store = ProfileStore(tmp_path)
    saved = store.save(Profile(name="phone",
                               preferences=Preferences(font_size=20, tts_enabled=True)))
    assert store.list_profiles() == ["phone"]
    got = store.get("phone")
    assert got is not None
    assert got.preferences.font_size == 20 and got.preferences.tts_enabled
    assert saved.updated_at > 0


def test_store_active_follows_save_and_removal(tmp_path: Path):
    store = ProfileStore(tmp_path)
    assert store.active_profile().name == "default"
    store.save(Profile(name="a", preferences=Preferences()))
    assert store.active_profile().name == "a"
    store.remove("a")
    assert store.active_profile().name == "default"
    assert store.remove("a") is False


def test_store_created_at_stable_updated_at_advances(tmp_path: Path):
    import time
    store = ProfileStore(tmp_path)
    store.save(Profile(name="a", preferences=Preferences()))
    first = store.get("a")
    assert first is not None
    time.sleep(0.01)
    store.save(first)
    again = store.get("a")
    assert first is not None and again is not None
    assert again.created_at == first.created_at
    assert again.updated_at >= first.updated_at


def test_store_set_active_rejects_unknown(tmp_path: Path):
    store = ProfileStore(tmp_path)
    with pytest.raises(ProfileError, match="unknown profile"):
        store.set_active("nope")


def test_store_corrupt_file_is_not_a_crash(tmp_path: Path):
    (tmp_path / "profiles.json").write_text("{not json", encoding="utf-8")
    store = ProfileStore(tmp_path)
    assert store.list_profiles() == []
    assert store.active_profile().name == "default"


def test_store_is_atomic(tmp_path: Path):
    # a save must not leave a half-written profiles.json
    store = ProfileStore(tmp_path)
    for i in range(5):
        store.save(Profile(name=f"p{i}", preferences=Preferences(font_size=12 + i)))
    import json
    d = json.loads((tmp_path / "profiles.json").read_text())
    assert set(d) == {f"p{i}" for i in range(5)}


# -- smoke --------------------------------------------------------------------

def test_smoke_passes():
    s = run_preferences_smoke()
    assert s["passed"], s["failures"]
    assert s["check_count"] >= 15
