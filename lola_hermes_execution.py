"""H2: governed execution backend. Disabled until an explicit backend and grant are supplied."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Protocol, Sequence
import time, uuid

@dataclass(frozen=True)
class ExecRequest:
    argv: tuple[str,...]
    cwd: str|None=None
    timeout_s: float=30.0
    max_output: int=200_000

@dataclass(frozen=True)
class ExecResult:
    task_id: str; exit_code: int|None; stdout: str; stderr: str; duration_s: float; cancelled: bool=False

class ExecBackend(Protocol):
    def run(self, request: ExecRequest) -> ExecResult: ...
    def cancel(self, task_id: str) -> bool: ...

class ExecutionService:
    def __init__(self, backend: ExecBackend|None=None, allow_commands: Sequence[str]=()) -> None:
        self.backend=backend; self.allow=set(allow_commands)
    def run(self, request: ExecRequest, grants: set[str]) -> ExecResult:
        if "exec.run" not in grants: raise PermissionError("exec.run required")
        if not request.argv: raise ValueError("empty command")
        if request.argv[0] not in self.allow: raise PermissionError("command not allowlisted")
        if self.backend is None: raise RuntimeError("execution backend unavailable")
        return self.backend.run(request)
    def run_code(self, language: str, source: str, grants: set[str]) -> ExecResult:
        if "exec.code" not in grants: raise PermissionError("exec.code required")
        adapters={"python":("python", "-c"), "javascript":("node","-e")}
        if language not in adapters: raise ValueError("unsupported language")
        return self.run(ExecRequest(adapters[language]+(source,)), grants|{"exec.run"})
