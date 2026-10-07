"""H1: mobile-first workspace/project/file/preview services for LOLA."""
from __future__ import annotations
from dataclasses import dataclass, field
from pathlib import Path
from difflib import unified_diff
from hashlib import sha256
from typing import Iterable

@dataclass(frozen=True)
class FileRef:
    path: str
    digest: str
    size: int

@dataclass
class WorkProject:
    project_id: str
    name: str
    roots: list[str] = field(default_factory=list)
    active: bool = False

class WorkspaceService:
    def __init__(self) -> None:
        self.projects: dict[str, WorkProject] = {}
        self.active_id: str | None = None

    def create_project(self, project_id: str, name: str, roots: Iterable[str] = ()) -> WorkProject:
        if project_id in self.projects:
            raise ValueError("project exists")
        p = WorkProject(project_id, name, list(dict.fromkeys(roots)))
        self.projects[project_id] = p
        if self.active_id is None:
            self.switch(project_id)
        return p

    def switch(self, project_id: str) -> WorkProject:
        if project_id not in self.projects:
            raise KeyError(project_id)
        for p in self.projects.values(): p.active = False
        self.projects[project_id].active = True
        self.active_id = project_id
        return self.projects[project_id]

    def active(self) -> WorkProject:
        if not self.active_id: raise RuntimeError("no active project")
        return self.projects[self.active_id]

    @staticmethod
    def _safe(root: str, relative: str) -> Path:
        base = Path(root).resolve()
        target = (base / relative).resolve()
        if base != target and base not in target.parents:
            raise PermissionError("path escapes workspace")
        return target

    def tree(self, root: str, limit: int = 2000) -> list[FileRef]:
        out: list[FileRef] = []
        base = Path(root).resolve()
        for p in base.rglob("*"):
            if p.is_file():
                data = p.read_bytes()
                out.append(FileRef(str(p.relative_to(base)), sha256(data).hexdigest(), len(data)))
                if len(out) >= limit: break
        return out

    def read_text(self, root: str, relative: str, max_bytes: int = 2_000_000) -> str:
        p = self._safe(root, relative)
        if p.stat().st_size > max_bytes: raise ValueError("file too large")
        return p.read_text(encoding="utf-8", errors="replace")

    def search(self, root: str, query: str, limit: int = 50) -> list[tuple[str,int,str]]:
        q=query.casefold(); hits=[]
        for f in self.tree(root):
            if len(hits)>=limit: break
            try: text=self.read_text(root,f.path,512_000)
            except Exception: continue
            for n,line in enumerate(text.splitlines(),1):
                if q in line.casefold(): hits.append((f.path,n,line[:500]))
                if len(hits)>=limit: break
        return hits

    def diff(self, before: str, after: str, name: str="artifact") -> str:
        return "".join(unified_diff(before.splitlines(True), after.splitlines(True), f"a/{name}", f"b/{name}"))

    def staged_write(self, root: str, relative: str, content: str) -> Path:
        target=self._safe(root,relative); target.parent.mkdir(parents=True,exist_ok=True)
        stage=target.with_suffix(target.suffix+".lola-stage")
        stage.write_text(content,encoding="utf-8")
        return stage

    def commit_stage(self, root: str, relative: str) -> None:
        target=self._safe(root,relative); stage=target.with_suffix(target.suffix+".lola-stage")
        if not stage.exists(): raise FileNotFoundError(stage)
        stage.replace(target)
