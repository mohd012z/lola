"""Lifecycle-safe host contract for Android/JNI MNN contexts.

This module models ownership and fallback policy. It does not load a real .so;
that remains platform integration evidence.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from threading import Condition, Lock, RLock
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
        self._state_lock = RLock()
        self._state_condition = Condition(self._state_lock)
        self._generation_lock = Lock()
        self._handle = 0
        self._backend = ""
        self._closed = False
        self._generation_active = False
        self._cancel_inflight = 0

    def _ensure_context_locked(self) -> None:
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

    def _ensure_context(self) -> None:
        with self._state_lock:
            self._ensure_context_locked()

    def generate_image(self, *, prompt: str, model_path: str, output_path: str,
                       width: int, height: int, steps: int, seed: int) -> int:
        configured = Path(self._config.model_path).resolve()
        supplied = Path(model_path).resolve()
        if supplied != configured:
            raise ValueError("model_path_mismatch")

        with self._generation_lock:
            with self._state_lock:
                self._ensure_context_locked()
                if self._closed or not self._handle:
                    raise RuntimeError("native_host_closed")
                handle = self._handle
                self._generation_active = True
            try:
                return int(self._api.generate(handle, prompt, output_path, width, height, steps, seed))
            finally:
                with self._state_condition:
                    self._generation_active = False
                    self._state_condition.notify_all()

    def cancel(self) -> None:
        with self._state_condition:
            if self._closed or not self._generation_active or not self._handle:
                return
            handle = self._handle
            self._cancel_inflight += 1
        try:
            self._api.cancel(handle)
        finally:
            with self._state_condition:
                self._cancel_inflight -= 1
                self._state_condition.notify_all()

    def close(self) -> None:
        with self._state_condition:
            if self._closed:
                return
            self._closed = True
            active_handle = self._handle if self._generation_active else 0
            if active_handle:
                self._cancel_inflight += 1

        if active_handle:
            try:
                self._api.cancel(active_handle)
            finally:
                with self._state_condition:
                    self._cancel_inflight -= 1
                    self._state_condition.notify_all()

        with self._generation_lock:
            with self._state_condition:
                while self._cancel_inflight:
                    self._state_condition.wait()
                handle = self._handle
                self._handle = 0
                self._backend = ""
            if handle:
                self._api.destroy(handle)

    def runtime_version(self) -> str:
        return str(self._api.runtime_version())

    def backend_name(self) -> str:
        self._ensure_context()
        with self._state_lock:
            return self._backend

    def __enter__(self):
        self._ensure_context()
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False
