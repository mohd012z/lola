"""Lifecycle-safe host contract for Android/JNI MNN contexts.

This module models ownership and fallback policy. It does not load a real .so;
that remains platform integration evidence.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from threading import RLock
from typing import Protocol


class NativeBackend(str, Enum):
    OPENCL = "OpenCL"
    CPU = "CPU"


class NativeContextApi(Protocol):
    def create(self, model_path: str, backend: str) -> int: ...
    def generate(self, handle: int, prompt: str, output_path: str,
                 width: int, height: int, steps: int, seed: int) -> int: ...
    def cancel(self, handle: int) -> None: ...
    def destroy(self, handle: int) -> None: ...
    def runtime_version(self) -> str: ...


@dataclass(frozen=True)
class NativeHostConfig:
    model_path: str
    prefer_opencl: bool = True
    allow_cpu_fallback: bool = True


class AndroidMNNNativeHost:
    """Own exactly one native model context and release it deterministically."""

    def __init__(self, api: NativeContextApi, config: NativeHostConfig) -> None:
        self._api = api
        self._config = config
        self._lock = RLock()
        self._handle = 0
        self._backend = ""
        self._closed = False

    def _ensure_context(self) -> None:
        with self._lock:
            if self._closed:
                raise RuntimeError("native_host_closed")
            if self._handle:
                return
            model = str(Path(self._config.model_path).resolve())
            attempts = [NativeBackend.OPENCL.value] if self._config.prefer_opencl else [NativeBackend.CPU.value]
            if self._config.prefer_opencl and self._config.allow_cpu_fallback:
                attempts.append(NativeBackend.CPU.value)
            last_code = 0
            for backend in attempts:
                handle = int(self._api.create(model, backend))
                if handle > 0:
                    self._handle = handle
                    self._backend = backend
                    return
                last_code = handle
            raise RuntimeError(f"native_context_create_failed_{last_code}")

    def generate_image(self, *, prompt: str, model_path: str, output_path: str,
                       width: int, height: int, steps: int, seed: int) -> int:
        configured = Path(self._config.model_path).resolve()
        supplied = Path(model_path).resolve()
        if supplied != configured:
            raise ValueError("model_path_mismatch")
        self._ensure_context()
        with self._lock:
            if self._closed or not self._handle:
                raise RuntimeError("native_host_closed")
            return int(self._api.generate(self._handle, prompt, output_path, width, height, steps, seed))

    def cancel(self) -> None:
        with self._lock:
            if self._handle and not self._closed:
                self._api.cancel(self._handle)

    def close(self) -> None:
        with self._lock:
            if self._closed:
                return
            handle = self._handle
            self._handle = 0
            self._closed = True
            if handle:
                self._api.destroy(handle)

    def runtime_version(self) -> str:
        return str(self._api.runtime_version())

    def backend_name(self) -> str:
        self._ensure_context()
        return self._backend

    def __enter__(self):
        self._ensure_context()
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False
