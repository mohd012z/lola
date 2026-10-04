from __future__ import annotations

import json
import sqlite3
from contextlib import contextmanager
from pathlib import Path
from threading import RLock
from typing import Any, Iterable, Optional


class VersionConflict(RuntimeError):
    pass


class V2Store:
    """Transactional SQLite/FTS cold store for LOLA V2."""

    SCHEMA_VERSION = 1

    def __init__(self, path: str):
        Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self._lock = RLock()
        self.db = sqlite3.connect(path, timeout=5.0, isolation_level=None, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA foreign_keys=ON")
        try:
            self.db.execute("PRAGMA journal_mode=WAL")
        except sqlite3.DatabaseError:
            pass
        self.fts_enabled = False
        self.migrate()

    @property
    def schema_version(self) -> int:
        row = self.query_one("PRAGMA user_version")
        return int(row[0]) if row is not None else 0

    def migrate(self) -> None:
        # sqlite3.executescript owns transaction boundaries in autocommit mode;
        # keep migration serialization under the lock rather than nesting it in
        # transaction(), which would be implicitly committed by executescript.
        with self._lock:
            self.db.executescript("""
            CREATE TABLE IF NOT EXISTS workspaces(
              id TEXT PRIMARY KEY, root TEXT NOT NULL, generation INTEGER NOT NULL DEFAULT 0,
              version INTEGER NOT NULL DEFAULT 0, updated_at TEXT DEFAULT CURRENT_TIMESTAMP);
            CREATE TABLE IF NOT EXISTS files(
              workspace_id TEXT NOT NULL, path TEXT NOT NULL, size INTEGER NOT NULL,
              mtime_ns INTEGER NOT NULL, digest TEXT, generation INTEGER NOT NULL,
              PRIMARY KEY(workspace_id,path),
              FOREIGN KEY(workspace_id) REFERENCES workspaces(id) ON DELETE CASCADE);
            CREATE TABLE IF NOT EXISTS chunks(
              workspace_id TEXT NOT NULL, file_id TEXT NOT NULL, ordinal INTEGER NOT NULL,
              content TEXT NOT NULL, digest TEXT NOT NULL, generation INTEGER NOT NULL DEFAULT 0,
              PRIMARY KEY(workspace_id,file_id,ordinal));
            CREATE TABLE IF NOT EXISTS sessions(
              id TEXT PRIMARY KEY, workspace_id TEXT, payload TEXT NOT NULL,
              version INTEGER NOT NULL DEFAULT 0, updated_at TEXT DEFAULT CURRENT_TIMESTAMP);
            CREATE TABLE IF NOT EXISTS evidence(
              id TEXT PRIMARY KEY, session_id TEXT, source_id TEXT NOT NULL, payload TEXT NOT NULL,
              digest TEXT, created_at TEXT DEFAULT CURRENT_TIMESTAMP);
            CREATE TABLE IF NOT EXISTS memory_items(
              id TEXT PRIMARY KEY, session_id TEXT, content TEXT NOT NULL, metadata TEXT NOT NULL DEFAULT '{}',
              created_at TEXT DEFAULT CURRENT_TIMESTAMP);
            CREATE TABLE IF NOT EXISTS tasks(
              id TEXT PRIMARY KEY, session_id TEXT, state TEXT NOT NULL, payload TEXT NOT NULL,
              version INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS artifacts(
              id TEXT PRIMARY KEY, session_id TEXT, content BLOB, metadata TEXT NOT NULL DEFAULT '{}',
              version INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS capability_cache(
              id TEXT PRIMARY KEY, provider_version TEXT, payload TEXT NOT NULL, updated_at TEXT DEFAULT CURRENT_TIMESTAMP);
            CREATE TABLE IF NOT EXISTS schedules(
              id TEXT PRIMARY KEY, payload TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
              version INTEGER NOT NULL DEFAULT 0);
            """)
            try:
                self.db.execute("CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts USING fts5(workspace_id UNINDEXED,file_id UNINDEXED,ordinal UNINDEXED,content)")
                self.fts_enabled = True
            except sqlite3.OperationalError:
                self.fts_enabled = False
            self.db.execute(f"PRAGMA user_version={self.SCHEMA_VERSION}")

    @contextmanager
    def transaction(self):
        with self._lock:
            nested = self.db.in_transaction
            if not nested:
                self.db.execute("BEGIN IMMEDIATE")
            try:
                yield self.db
                if not nested and self.db.in_transaction:
                    self.db.execute("COMMIT")
            except Exception:
                if not nested and self.db.in_transaction:
                    self.db.execute("ROLLBACK")
                raise

    def execute(self, sql: str, params: Iterable[Any] = ()):
        with self._lock:
            return self.db.execute(sql, tuple(params))

    def query_one(self, sql: str, params: Iterable[Any] = ()):
        return self.execute(sql, params).fetchone()

    def query_all(self, sql: str, params: Iterable[Any] = ()):
        return self.execute(sql, params).fetchall()

    def put_session(self, session_id: str, payload: dict[str, Any], expected_version: int) -> int:
        encoded = json.dumps(payload, separators=(",", ":"), sort_keys=True)
        with self.transaction():
            row = self.query_one("SELECT version FROM sessions WHERE id=?", (session_id,))
            current = int(row["version"]) if row else 0
            if current != expected_version:
                raise VersionConflict(f"session {session_id}: expected {expected_version}, current {current}")
            new_version = current + 1
            if row:
                self.execute("UPDATE sessions SET payload=?,version=?,updated_at=CURRENT_TIMESTAMP WHERE id=?", (encoded,new_version,session_id))
            else:
                self.execute("INSERT INTO sessions(id,payload,version) VALUES(?,?,?)", (session_id,encoded,new_version))
            return new_version

    def get_session(self, session_id: str) -> Optional[dict[str, Any]]:
        row = self.query_one("SELECT payload,version FROM sessions WHERE id=?", (session_id,))
        if not row:
            return None
        return {"payload": json.loads(row["payload"]), "version": int(row["version"])}

    def index_chunk(self, workspace_id: str, file_id: str, ordinal: int, content: str, digest: str, generation: int = 0) -> None:
        with self.transaction():
            self.execute("INSERT OR REPLACE INTO chunks(workspace_id,file_id,ordinal,content,digest,generation) VALUES(?,?,?,?,?,?)", (workspace_id,file_id,ordinal,content,digest,generation))
            if self.fts_enabled:
                self.execute("DELETE FROM chunks_fts WHERE workspace_id=? AND file_id=? AND ordinal=?", (workspace_id,file_id,ordinal))
                self.execute("INSERT INTO chunks_fts(workspace_id,file_id,ordinal,content) VALUES(?,?,?,?)", (workspace_id,file_id,ordinal,content))

    def search_chunks(self, workspace_id: str, query: str, limit: int = 10):
        limit = max(1, min(int(limit), 100))
        if self.fts_enabled:
            try:
                return self.query_all("SELECT workspace_id,file_id,ordinal,content FROM chunks_fts WHERE chunks_fts MATCH ? AND workspace_id=? LIMIT ?", (query,workspace_id,limit))
            except sqlite3.OperationalError:
                pass
        terms = [t.lower() for t in query.split() if t.strip()]
        rows = self.query_all("SELECT workspace_id,file_id,ordinal,content FROM chunks WHERE workspace_id=?", (workspace_id,))
        return [r for r in rows if all(t in r["content"].lower() for t in terms)][:limit]

    def close(self) -> None:
        self.db.close()
