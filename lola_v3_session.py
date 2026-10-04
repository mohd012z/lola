"""Canonical WorkSession state for LOLA V3."""
from __future__ import annotations

import time
import uuid
from dataclasses import asdict, dataclass, field
from typing import Any

from lola_v3_store import V3Store, VersionConflict


@dataclass
class WorkSession:
    session_id: str
    workspace_id: str | None = None
    workspace_generation: int = 0
    selected_sources: list[str] = field(default_factory=list)
    active_referent: dict[str, Any] | None = None
    pending_changes: list[dict[str, Any]] = field(default_factory=list)
    tasks: list[str] = field(default_factory=list)
    permissions: dict[str, bool] = field(default_factory=lambda: {"read": True, "write": False, "online": False})
    online_policy: str = "ask"
    resource_mode: str = "auto"
    active_destination: str = "chat"
    pending_approval: dict[str, Any] | None = None
    version: int = 1


class WorkSessionStore:
    def __init__(self, store: V3Store):
        self.store = store

    def create(self, workspace_id: str | None = None) -> WorkSession:
        session = WorkSession(session_id=str(uuid.uuid4()), workspace_id=workspace_id)
        now = time.time()
        with self.store.transaction():
            self.store.conn.execute(
                "INSERT INTO sessions(session_id,workspace_id,version,state_json,updated_at) VALUES(?,?,?,?,?)",
                (session.session_id, workspace_id, session.version, self._state_json(session), now),
            )
        return session

    def load(self, session_id: str) -> WorkSession | None:
        row = self.store.conn.execute(
            "SELECT version,state_json FROM sessions WHERE session_id=?", (session_id,)
        ).fetchone()
        if not row:
            return None
        data = self.store.loads(row["state_json"])
        data["version"] = int(row["version"])
        return WorkSession(**data)

    def save(self, session: WorkSession, expected_version: int | None = None) -> WorkSession:
        expected = session.version if expected_version is None else expected_version
        next_version = expected + 1
        data = asdict(session)
        data["version"] = next_version
        persisted = WorkSession(**data)
        with self.store.transaction():
            cur = self.store.conn.execute(
                "UPDATE sessions SET workspace_id=?,version=?,state_json=?,updated_at=? "
                "WHERE session_id=? AND version=?",
                (
                    persisted.workspace_id,
                    next_version,
                    self._state_json(persisted),
                    time.time(),
                    persisted.session_id,
                    expected,
                ),
            )
            if cur.rowcount != 1:
                raise VersionConflict(f"stale WorkSession {session.session_id}: expected version {expected}")
        return persisted

    def checkpoint(self, session: WorkSession) -> int:
        with self.store.transaction():
            cur = self.store.conn.execute(
                "INSERT INTO checkpoints(session_id,session_version,state_json,created_at) VALUES(?,?,?,?)",
                (session.session_id, session.version, self._state_json(session), time.time()),
            )
            return int(cur.lastrowid)

    def latest_checkpoint(self, session_id: str) -> WorkSession | None:
        row = self.store.conn.execute(
            "SELECT session_version,state_json FROM checkpoints WHERE session_id=? "
            "ORDER BY checkpoint_id DESC LIMIT 1",
            (session_id,),
        ).fetchone()
        if not row:
            return None
        data = self.store.loads(row["state_json"])
        data["version"] = int(row["session_version"])
        return WorkSession(**data)

    def index_message(self, session_id: str, text: str) -> None:
        if not self.store.fts_available:
            return
        self.store.conn.execute(
            "INSERT INTO session_fts(session_id,text) VALUES(?,?)", (session_id, text)
        )

    def search(self, query: str, limit: int = 20) -> list[str]:
        if not self.store.fts_available:
            return []
        rows = self.store.conn.execute(
            "SELECT session_id FROM session_fts WHERE session_fts MATCH ? LIMIT ?",
            (query, max(1, min(int(limit), 100))),
        ).fetchall()
        return [str(r[0]) for r in rows]

    def _state_json(self, session: WorkSession) -> str:
        data = asdict(session)
        # SQL version column is canonical; avoid two independently mutable copies.
        data.pop("version", None)
        return self.store.dumps(data)
