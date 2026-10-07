"""Durable state foundation for LOLA V3 Work Chat.

Durable user/runtime state is intentionally separate from rebuildable workspace
and code indexes. Transactions are short and never wrap inference/network work.
"""
from __future__ import annotations

import contextlib
import json
import sqlite3
import time
from pathlib import Path
from typing import Iterator

SCHEMA_VERSION = 2


class VersionConflict(RuntimeError):
    pass


class StoreBusy(RuntimeError):
    pass


class CorruptState(RuntimeError):
    pass


class V3Store:
    def __init__(self, path: str | Path, *, busy_timeout_ms: int = 1500):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.conn = sqlite3.connect(str(self.path), isolation_level=None, timeout=max(0.1, busy_timeout_ms / 1000))
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys=ON")
        self.conn.execute(f"PRAGMA busy_timeout={max(0, int(busy_timeout_ms))}")
        try:
            self.conn.execute("PRAGMA journal_mode=WAL")
        except sqlite3.DatabaseError:
            pass
        self.conn.execute("PRAGMA synchronous=NORMAL")
        self.migrate()

    def close(self) -> None:
        self.conn.close()

    def migrate(self) -> None:
        self.conn.execute("CREATE TABLE IF NOT EXISTS schema_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        row = self.conn.execute("SELECT value FROM schema_meta WHERE key='schema_version'").fetchone()
        version = int(row[0]) if row else 0
        if version > SCHEMA_VERSION:
            raise RuntimeError(f"database schema {version} is newer than runtime {SCHEMA_VERSION}")
        migrations = {1: self._migration_1, 2: self._migration_2}
        while version < SCHEMA_VERSION:
            target = version + 1
            with self.transaction():
                migrations[target]()
                self.conn.execute(
                    "INSERT OR REPLACE INTO schema_meta(key,value) VALUES('schema_version',?)", (str(target),)
                )
            version = target
        self._ensure_fts()

    def _migration_1(self) -> None:
        statements = [
            "CREATE TABLE IF NOT EXISTS workspaces (workspace_id TEXT PRIMARY KEY, root_uri TEXT NOT NULL, generation INTEGER NOT NULL DEFAULT 0, created_at REAL NOT NULL)",
            "CREATE TABLE IF NOT EXISTS sessions (session_id TEXT PRIMARY KEY, workspace_id TEXT, version INTEGER NOT NULL DEFAULT 1, state_json TEXT NOT NULL, updated_at REAL NOT NULL, FOREIGN KEY(workspace_id) REFERENCES workspaces(workspace_id))",
            "CREATE TABLE IF NOT EXISTS checkpoints (checkpoint_id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, session_version INTEGER NOT NULL, state_json TEXT NOT NULL, created_at REAL NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE)",
            "CREATE TABLE IF NOT EXISTS evidence (evidence_id TEXT PRIMARY KEY, session_id TEXT, source_id TEXT NOT NULL, source_version TEXT NOT NULL DEFAULT '', locator TEXT NOT NULL DEFAULT '', digest TEXT NOT NULL DEFAULT '', payload_json TEXT NOT NULL DEFAULT '{}', created_at REAL NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL)",
            "CREATE TABLE IF NOT EXISTS memory_items (memory_id TEXT PRIMARY KEY, session_id TEXT, text TEXT NOT NULL, metadata_json TEXT NOT NULL DEFAULT '{}', created_at REAL NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE)",
            "CREATE TABLE IF NOT EXISTS tasks (task_id TEXT PRIMARY KEY, session_id TEXT NOT NULL, state TEXT NOT NULL, payload_json TEXT NOT NULL DEFAULT '{}', version INTEGER NOT NULL DEFAULT 1, updated_at REAL NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE)",
            "CREATE TABLE IF NOT EXISTS artifacts (artifact_id TEXT NOT NULL, version INTEGER NOT NULL, session_id TEXT, content_digest TEXT NOT NULL, metadata_json TEXT NOT NULL DEFAULT '{}', created_at REAL NOT NULL, PRIMARY KEY(artifact_id,version), FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL)",
            "CREATE TABLE IF NOT EXISTS capability_cache (capability_id TEXT PRIMARY KEY, provider_version TEXT NOT NULL DEFAULT '', schema_json TEXT NOT NULL, updated_at REAL NOT NULL)",
            "CREATE TABLE IF NOT EXISTS schedules (schedule_id TEXT PRIMARY KEY, session_id TEXT, definition_json TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, updated_at REAL NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL)",
        ]
        for statement in statements:
            self.conn.execute(statement)

    def _migration_2(self) -> None:
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS operations (operation_id TEXT PRIMARY KEY, session_id TEXT NOT NULL, capability_id TEXT NOT NULL, intent TEXT NOT NULL, state TEXT NOT NULL, result_digest TEXT NOT NULL DEFAULT '', error TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL, updated_at REAL NOT NULL, committed_at REAL, FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE)"
        )
        self.conn.execute("CREATE INDEX IF NOT EXISTS idx_operations_session_state ON operations(session_id,state)")

    def _ensure_fts(self) -> None:
        try:
            self.conn.execute("CREATE VIRTUAL TABLE IF NOT EXISTS session_fts USING fts5(session_id UNINDEXED, text)")
            self.fts_available = True
        except sqlite3.OperationalError:
            self.fts_available = False

    @contextlib.contextmanager
    def transaction(self) -> Iterator[sqlite3.Connection]:
        if self.conn.in_transaction:
            yield self.conn
            return
        try:
            self.conn.execute("BEGIN IMMEDIATE")
        except sqlite3.OperationalError as exc:
            if "locked" in str(exc).lower() or "busy" in str(exc).lower():
                raise StoreBusy(str(exc)) from exc
            raise
        try:
            yield self.conn
        except Exception:
            self.conn.execute("ROLLBACK")
            raise
        else:
            self.conn.execute("COMMIT")

    def health_check(self) -> bool:
        row = self.conn.execute("PRAGMA quick_check").fetchone()
        return bool(row and str(row[0]).lower() == "ok")

    def create_operation(self, operation_id: str, session_id: str, capability_id: str, intent: str) -> None:
        now = time.time()
        with self.transaction():
            self.conn.execute(
                "INSERT INTO operations(operation_id,session_id,capability_id,intent,state,created_at,updated_at) VALUES(?,?,?,?,?,?,?)",
                (operation_id, session_id, capability_id, intent, "PLANNED", now, now),
            )

    def transition_operation(self, operation_id: str, expected: str, target: str, *, result_digest: str = "", error: str = "") -> bool:
        allowed = {
            "PLANNED": {"AUTHORIZED", "CANCELLED"},
            "AUTHORIZED": {"RUNNING", "CANCELLED"},
            "RUNNING": {"COMMITTED", "FAILED", "CANCELLED"},
        }
        if target not in allowed.get(expected, set()):
            return False
        now = time.time()
        committed_at = now if target == "COMMITTED" else None
        with self.transaction():
            cur = self.conn.execute(
                "UPDATE operations SET state=?,result_digest=?,error=?,updated_at=?,committed_at=? WHERE operation_id=? AND state=?",
                (target, result_digest, error, now, committed_at, operation_id, expected),
            )
        return cur.rowcount == 1

    def operation(self, operation_id: str):
        return self.conn.execute("SELECT * FROM operations WHERE operation_id=?", (operation_id,)).fetchone()

    @staticmethod
    def dumps(value: object) -> str:
        return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False)

    @staticmethod
    def loads(value: str) -> object:
        try:
            return json.loads(value)
        except (TypeError, ValueError) as exc:
            raise CorruptState("invalid persisted JSON state") from exc
