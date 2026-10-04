"""Runtime preferences + saved profiles — the editable-parameter layer.

This is the *display/interaction* half of the one-kernel directive. The
capability envelope (``lola_capability_envelope``) changes what the kernel can
*do* per runtime; this module changes how the same kernel *presents* itself
per user: font size, text-to-speech, the system template, the standing
instruction, and the chat-style template. Profiles are named, saveable, and
restorable so a phone, a web session and a desktop can each keep their own
look without touching the kernel.

Built the same way as the rest of the stack: **deterministic, stdlib-only,
zero model calls, defaults deny**. A missing/unknown value is never a crash —
it falls back to the documented default, and every value is range-checked at
construction so a stored profile can never carry an out-of-range font size or
an invalid TTS rate.
"""
from __future__ import annotations

import json
import time
from dataclasses import dataclass, asdict
from pathlib import Path
from typing import Any, Mapping

# -- defaults (the documented floor) -----------------------------------------
DEFAULT_FONT_SIZE = 16          # px; rem-based UI scales from this
MIN_FONT_SIZE = 10
MAX_FONT_SIZE = 40
DEFAULT_TTS_RATE = 1.0          # speech synthesis rate
MIN_TTS_RATE = 0.5
MAX_TTS_RATE = 2.0
DEFAULT_TEMPLATE = "You are LOLA, a concise, evidence-first assistant."
DEFAULT_INSTRUCTION = "Prefer verified evidence over assumption. Cite what you relied on."
DEFAULT_CHAT_STYLE = "concise"
CHAT_STYLES = ("concise", "detailed", "formal", "casual", "technical")

MAX_PROFILE_NAME = 64
MAX_TEXT_FIELD = 16 * 1024      # template/instruction/chat style cap


class ProfileError(ValueError):
    """A preference value or profile name failed validation."""


@dataclass(frozen=True)
class Preferences:
    """One runtime's display/interaction settings. All values range-checked."""
    font_size: int = DEFAULT_FONT_SIZE
    tts_enabled: bool = False
    tts_rate: float = DEFAULT_TTS_RATE
    tts_voice: str = ""
    template: str = DEFAULT_TEMPLATE
    instruction: str = DEFAULT_INSTRUCTION
    chat_style: str = DEFAULT_CHAT_STYLE

    def __post_init__(self) -> None:
        if not isinstance(self.font_size, int) or not (MIN_FONT_SIZE <= self.font_size <= MAX_FONT_SIZE):
            raise ProfileError(
                f"font_size must be an int in [{MIN_FONT_SIZE},{MAX_FONT_SIZE}], "
                f"got {self.font_size!r}")
        if not (MIN_TTS_RATE <= self.tts_rate <= MAX_TTS_RATE):
            raise ProfileError(
                f"tts_rate must be in [{MIN_TTS_RATE},{MAX_TTS_RATE}], "
                f"got {self.tts_rate!r}")
        if self.chat_style not in CHAT_STYLES:
            raise ProfileError(
                f"chat_style must be one of {CHAT_STYLES}, got {self.chat_style!r}")
        for name in ("template", "instruction"):
            v = getattr(self, name)
            if not isinstance(v, str):
                raise ProfileError(f"{name} must be a str")
            if len(v) > MAX_TEXT_FIELD:
                raise ProfileError(f"{name} exceeds {MAX_TEXT_FIELD} chars")

    def with_update(self, **changes: Any) -> "Preferences":
        """Return a copy with the given fields changed (range-checked)."""
        allowed = set(asdict(self))
        unknown = set(changes) - allowed
        if unknown:
            raise ProfileError(f"unknown preference field(s): {sorted(unknown)}")
        merged = {**asdict(self), **changes}
        return Preferences(**merged)

    def to_dict(self) -> dict:
        return asdict(self)

    @classmethod
    def from_dict(cls, d: Mapping[str, Any]) -> "Preferences":
        known = {f for f in cls.__dataclass_fields__}
        merged = {
            "font_size": int(d.get("font_size", DEFAULT_FONT_SIZE)),
            "tts_enabled": bool(d.get("tts_enabled", False)),
            "tts_rate": float(d.get("tts_rate", DEFAULT_TTS_RATE)),
            "tts_voice": str(d.get("tts_voice", "")),
            "template": str(d.get("template", DEFAULT_TEMPLATE)),
            "instruction": str(d.get("instruction", DEFAULT_INSTRUCTION)),
            "chat_style": str(d.get("chat_style", DEFAULT_CHAT_STYLE)),
        }
        # unknown keys are dropped, never stored, so a future field cannot
        # silently poison an old reader.
        _ = known  # (kept for clarity; from_dict is the strict constructor)
        return cls(**merged)


@dataclass(frozen=True)
class Profile:
    """A named, saveable bundle of preferences (the 'profile' the user edits)."""
    name: str
    preferences: Preferences
    created_at: float = 0.0
    updated_at: float = 0.0

    def __post_init__(self) -> None:
        if not isinstance(self.name, str) or not self.name:
            raise ProfileError("profile name must be a non-empty string")
        if len(self.name) > MAX_PROFILE_NAME:
            raise ProfileError(f"profile name exceeds {MAX_PROFILE_NAME} chars")
        if "/" in self.name or "\\" in self.name or self.name in (".", ".."):
            raise ProfileError(f"invalid profile name: {self.name!r}")

    def to_dict(self) -> dict:
        return {"name": self.name, "preferences": self.preferences.to_dict(),
                "created_at": self.created_at, "updated_at": self.updated_at}

    @classmethod
    def from_dict(cls, d: Mapping[str, Any]) -> "Profile":
        return cls(
            name=str(d["name"]),
            preferences=Preferences.from_dict(d.get("preferences", {})),
            created_at=float(d.get("created_at", 0.0)),
            updated_at=float(d.get("updated_at", 0.0)),
        )


class ProfileStore:
    """A directory-backed store of named profiles + the active profile.

    Layout: ``<root>/profiles.json`` (a dict of name -> profile) +
    ``<root>/active.json`` (the active profile name, or null). Atomic writes
    (temp file + replace) so a crash mid-save cannot corrupt the store.
    """

    def __init__(self, root: Path | str) -> None:
        self.root = Path(root)
        self._profiles = self.root / "profiles.json"
        self._active = self.root / "active.json"

    # -- read ---------------------------------------------------------------

    def _load(self) -> dict:
        if not self._profiles.is_file():
            return {}
        try:
            d = json.loads(self._profiles.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            return {}
        return d if isinstance(d, dict) else {}

    def _load_active(self) -> str | None:
        if not self._active.is_file():
            return None
        try:
            d = json.loads(self._active.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            return None
        return d.get("active") if isinstance(d, dict) else None

    def list_profiles(self) -> list[str]:
        return sorted(self._load())

    def get(self, name: str) -> Profile | None:
        d = self._load()
        if name not in d:
            return None
        return Profile.from_dict(d[name])

    def active_profile(self) -> Profile:
        """The active profile, or a fresh default if none is set. Never fails."""
        name = self._load_active()
        if name and name in self._load():
            p = self.get(name)
            if p is not None:
                return p
        return Profile(name="default", preferences=Preferences())

    # -- write --------------------------------------------------------------

    def _atomic_write(self, path: Path, payload: dict) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(path.suffix + ".tmp")
        tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False, sort_keys=True),
                       encoding="utf-8")
        tmp.replace(path)

    def save(self, profile: Profile, activate: bool = True) -> Profile:
        """Persist a profile; if ``activate`` (default) it also becomes active."""
        d = self._load()
        now = time.time()
        existed = profile.name in d
        stamped = Profile(
            name=profile.name, preferences=profile.preferences,
            created_at=profile.created_at if existed else now,
            updated_at=now)
        d[stamped.name] = stamped.to_dict()
        self._atomic_write(self._profiles, d)
        if activate:
            self._atomic_write(self._active, {"active": stamped.name})
        return stamped

    def remove(self, name: str) -> bool:
        d = self._load()
        if name not in d:
            return False
        del d[name]
        self._atomic_write(self._profiles, d)
        if self._load_active() == name:
            self._atomic_write(self._active, {"active": None})
        return True

    def set_active(self, name: str) -> None:
        if name not in self._load():
            raise ProfileError(f"cannot activate unknown profile {name!r}")
        self._atomic_write(self._active, {"active": name})


def default_preferences() -> Preferences:
    return Preferences()


# -- smoke -------------------------------------------------------------------

def run_preferences_smoke() -> dict:
    """Deterministic, zero-model smoke for the editable-parameter layer."""
    import tempfile

    checks: list[str] = []
    failures: list[str] = []

    def check(name: str, cond: bool, detail: str = "") -> None:
        (checks if cond else failures).append(name if cond else f"{name}: {detail}")

    p = Preferences()
    check("defaults", p.font_size == DEFAULT_FONT_SIZE and not p.tts_enabled
          and p.chat_style == DEFAULT_CHAT_STYLE)
    check("with_update font", p.with_update(font_size=22).font_size == 22)
    check("with_update rejects unknown", _raises(
        p.with_update, bogus=1))
    check("font range low rejected", _raises(Preferences, font_size=MIN_FONT_SIZE - 1))
    check("font range high rejected", _raises(Preferences, font_size=MAX_FONT_SIZE + 1))
    check("tts rate rejected", _raises(Preferences, tts_rate=99.0))
    check("chat style rejected", _raises(Preferences, chat_style="nonsense"))
    check("template cap rejected", _raises(
        Preferences, template="x" * (MAX_TEXT_FIELD + 1)))

    check("from_dict drops unknown keys",
          Preferences.from_dict({"font_size": 20, "junk": 1}).font_size == 20)

    with tempfile.TemporaryDirectory() as td:
        store = ProfileStore(td)
        check("empty store -> default active",
              store.active_profile().name == "default")
        saved = store.save(Profile(
            name="phone",
            preferences=Preferences(font_size=20, tts_enabled=True,
                                    chat_style="detailed")))
        check("save + list", store.list_profiles() == ["phone"])
        check("save sets updated_at", saved.updated_at > 0)
        check("active follows save", store.active_profile().name == "phone")
        got = store.get("phone")
        check("get round-trip", got is not None and got.preferences.tts_enabled
              and got.preferences.font_size == 20)
        assert got is not None
        # created_at stable across re-save, updated_at advances
        first_created = got.created_at
        time.sleep(0.01)
        store.save(got)
        again = store.get("phone")
        check("created_at stable on re-save",
              again is not None and again.created_at == first_created)
        check("remove deactivates",
              store.remove("phone") and store.active_profile().name == "default")
        check("remove missing -> False", store.remove("phone") is False)
        check("activate unknown rejected", _raises(store.set_active, "nope"))
        check("profile name traversal rejected", _raises(
            Profile, name="../../evil", preferences=Preferences()))

    check("zero model calls", _no_model_runtime())
    return {"passed": not failures, "checks": checks, "failures": failures,
            "check_count": len(checks)}


def _raises(fn, *a, **k) -> bool:
    try:
        fn(*a, **k)
        return False
    except ProfileError:
        return True


import sys as _sys

_NO_MODEL_RUNTIME = ("torch", "llama_cpp", "ggml", "ctransformers", "transformers")


def _no_model_runtime() -> bool:
    return not any(m in _sys.modules for m in _NO_MODEL_RUNTIME)


if __name__ == "__main__":
    import json
    print(json.dumps(run_preferences_smoke(), indent=2, sort_keys=True))
