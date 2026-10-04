"""Cheap, fail-closed capability probing for AURA local engines."""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from pathlib import Path
import hashlib
import json
import platform
import subprocess
from typing import Dict, Optional, Tuple

SCHEMA_VERSION = 1


class ProbeStatus(str, Enum):
    UNPROBED = "UNPROBED"
    READY_FOR_BENCHMARK = "READY_FOR_BENCHMARK"
    PROBE_BLOCKED = "PROBE_BLOCKED"


class AcceleratorState(str, Enum):
    AVAILABLE = "AVAILABLE"
    UNAVAILABLE = "UNAVAILABLE"
    UNKNOWN = "UNKNOWN"


@dataclass(frozen=True)
class EngineProbeConfig:
    engine_id: str
    runtime_path: str
    model_path: str
    require_runtime: bool = True
    require_model: bool = True
    require_accelerator: bool = False
    backend_probe_command: Tuple[str, ...] = ()
    timeout_seconds: float = 3.0
    max_diagnostic_chars: int = 2048

    def __post_init__(self) -> None:
        if not self.engine_id.strip():
            raise ValueError("engine_id is required")
        if self.timeout_seconds <= 0 or self.max_diagnostic_chars <= 0:
            raise ValueError("probe bounds must be positive")
        object.__setattr__(self, "backend_probe_command", tuple(str(x) for x in self.backend_probe_command))


@dataclass(frozen=True)
class ProbeResult:
    engine_id: str
    status: ProbeStatus
    architecture: str
    runtime_present: bool
    model_present: bool
    model_bytes: Optional[int]
    accelerator: AcceleratorState = AcceleratorState.UNKNOWN
    backend: str = ""
    version: str = ""
    diagnostic: str = ""
    fingerprint: str = ""
    schema_version: int = SCHEMA_VERSION


_CACHE: Dict[str, ProbeResult] = {}


def _file_meta(path_text: str) -> tuple:
    p = Path(path_text)
    try:
        st = p.stat()
        return (str(p), True, int(st.st_size), int(st.st_mtime_ns))
    except OSError:
        return (str(p), False, None, None)


def probe_fingerprint(config: EngineProbeConfig) -> str:
    payload = {
        "schema": SCHEMA_VERSION,
        "engine_id": config.engine_id,
        "runtime": _file_meta(config.runtime_path),
        "model": _file_meta(config.model_path),
        "require_runtime": config.require_runtime,
        "require_model": config.require_model,
        "require_accelerator": config.require_accelerator,
        "command": config.backend_probe_command,
    }
    raw = json.dumps(payload, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return hashlib.sha256(raw).hexdigest()


def _parse_backend_output(text: str) -> tuple[AcceleratorState, str, str]:
    """Accept a tiny JSON object; malformed/unknown evidence remains UNKNOWN."""
    try:
        data = json.loads(text)
        raw = str(data.get("accelerator", "UNKNOWN")).upper()
        accel = AcceleratorState(raw) if raw in AcceleratorState._value2member_map_ else AcceleratorState.UNKNOWN
        return accel, str(data.get("backend", ""))[:128], str(data.get("version", ""))[:128]
    except Exception:
        return AcceleratorState.UNKNOWN, "", ""


def probe_engine(config: EngineProbeConfig, *, use_cache: bool = True) -> ProbeResult:
    fp = probe_fingerprint(config)
    if use_cache and fp in _CACHE:
        return _CACHE[fp]
    runtime = Path(config.runtime_path)
    model = Path(config.model_path)
    runtime_present = runtime.exists()
    model_present = model.exists()
    model_bytes = None
    if model_present:
        try:
            model_bytes = int(model.stat().st_size) if model.is_file() else 0
        except OSError:
            model_present = False
    reasons = []
    if config.require_runtime and not runtime_present:
        reasons.append("runtime_missing")
    if config.require_model and not model_present:
        reasons.append("model_missing")
    accelerator = AcceleratorState.UNKNOWN
    backend = version = ""
    diagnostic = ""
    if not reasons and config.backend_probe_command:
        try:
            proc = subprocess.run(
                config.backend_probe_command,
                shell=False,
                capture_output=True,
                text=True,
                timeout=config.timeout_seconds,
                check=False,
            )
            diagnostic = ((proc.stdout or "") + (proc.stderr or ""))[: config.max_diagnostic_chars]
            if proc.returncode == 0:
                accelerator, backend, version = _parse_backend_output(proc.stdout or "")
            else:
                reasons.append("backend_probe_failed")
        except subprocess.TimeoutExpired:
            diagnostic = "backend_probe_timeout"
            reasons.append("backend_probe_timeout")
        except OSError:
            diagnostic = "backend_probe_unavailable"
            reasons.append("backend_probe_unavailable")
    if config.require_accelerator and accelerator != AcceleratorState.AVAILABLE:
        reasons.append("required_accelerator_unavailable")
    status = ProbeStatus.PROBE_BLOCKED if reasons else ProbeStatus.READY_FOR_BENCHMARK
    result = ProbeResult(
        engine_id=config.engine_id,
        status=status,
        architecture=platform.machine() or "unknown",
        runtime_present=runtime_present,
        model_present=model_present,
        model_bytes=model_bytes,
        accelerator=accelerator,
        backend=backend,
        version=version,
        diagnostic=(";".join(reasons) + (":" + diagnostic if diagnostic else ""))[: config.max_diagnostic_chars],
        fingerprint=fp,
    )
    _CACHE[fp] = result
    return result


def benchmark_admitted(result: ProbeResult) -> bool:
    return result.status == ProbeStatus.READY_FOR_BENCHMARK
