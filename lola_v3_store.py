"""Persistent state foundation for LOLA V3 Work Chat.

This store is deliberately separate from lola_code_intel.CodeIndex: code-intel
is a rebuildable cache and uses relaxed durability, while WorkSession contains
user/runtime state and therefore requires transactional durability.
"""
from __future__ import annotations

import contextlib
import json
import sqlite3
from pathlib import Path
from typing import Iterator

SCHEMA_VERSION = 1


class VersionConflict(RuntimeError):
    pass


class V3Store:
    def __init__(self, path: str | Path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.conn = sqlite3.connect(str(self.path), isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA foreign_keys=ON")
        # Durable state: unlike CodeIndex this must survive process death.
        try:
            self.conn.execute("PRAGMA journal_mode=WAL")
        except sqlite3.DatabaseError:
            pass
        self.conn.execute("PRAGMA synchronous=NORMAL")
        self.migrate()

    def close(self) -> None:
        self.conn.close()

    def migrate(self) -> None:
        with self.transaction():
            self.conn.execute(
                "CREATE TABLE IF NOT EXISTS schema_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)"
            )
            row = self.conn.execute(
                "SELECT value FROM schema_meta WHERE key='schema_version'"
            ).fetchone()
            version = int(row[0]) if row else 0
            if version > SCHEMA_VERSION:
                raise RuntimeError(f"database schema {version} is newer than runtime {SCHEMA_VERSION}")
            if version < 1:
                self.conn.executescript(
                    """
                    CREATE TABLE workspaces (
                        workspace_id TEXT PRIMARY KEY,
                        root_uri TEXT NOT NULL,
                        generation INTEGER NOT NULL DEFAULT 0,
                        created_at REAL NOT NULL
                    );
                    CREATE TABLE sessions (
                        session_id TEXT PRIMARY KEY,
                        workspace_id TEXT,
                        version INTEGER NOT NULL DEFAULT 1,
                        state_json TEXT NOT NULL,
                        updated_at REAL NOT NULL,
                        FOREIGN KEY(workspace_id) REFERENCES workspaces(workspace_id)
                    );
                    CREATE TABLE checkpoints (
                        checkpoint_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        session_id TEXT NOT NULL,
                        session_version INTEGER NOT NULL,
                        state_json TEXT NOT NULL,
                        created_at REAL NOT NULL,
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE
                    );
                    CREATE TABLE evidence (
                        evidence_id TEXT PRIMARY KEY,
                        session_id TEXT,
                        source_id TEXT NOT NULL,
                        source_version TEXT NOT NULL DEFAULT '',
                        locator TEXT NOT NULL DEFAULT '',
                        digest TEXT NOT NULL DEFAULT '',
                        payload_json TEXT NOT NULL DEFAULT '{}',
                        created_at REAL NOT NULL,
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL
                    );
                    CREATE TABLE memory_items (
                        memory_id TEXT PRIMARY KEY,
                        session_id TEXT,
                        text TEXT NOT NULL,
                        metadata_json TEXT NOT NULL DEFAULT '{}',
                        created_at REAL NOT NULL,
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE
                    );
                    CREATE TABLE tasks (
                        task_id TEXT PRIMARY KEY,
                        session_id TEXT NOT NULL,
                        state TEXT NOT NULL,
                        payload_json TEXT NOT NULL DEFAULT '{}',
                        version INTEGER NOT NULL DEFAULT 1,
                        updated_at REAL NOT NULL,
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE
                    );
                    CREATE TABLE artifacts (
                        artifact_id TEXT NOT NULL,
                        version INTEGER NOT NULL,
                        session_id TEXT,
                        content_digest TEXT NOT NULL,
                        metadata_json TEXT NOT NULL DEFAULT '{}',
                        created_at REAL NOT NULL,
                        PRIMARY KEY(artifact_id, version),
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL
                    );
                    CREATE TABLE capability_cache (
                        capability_id TEXT PRIMARY KEY,
                        provider_version TEXT NOT NULL DEFAULT '',
                        schema_json TEXT NOT NULL,
                        updated_at REAL NOT NULL
                    );
                    CREATE TABLE schedules (
                        schedule_id TEXT PRIMARY KEY,
                        session_id TEXT,
                        definition_json TEXT NOT NULL,
                        enabled INTEGER NOT NULL DEFAULT 1,
                        updated_at REAL NOT NULL,
                        FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE SET NULL
                    );
                    """
                )
                self.conn.execute(
                    "INSERT OR REPLACE INTO schema_meta(key,value) VALUES('schema_version',?)",
                    (str(SCHEMA_VERSION),),
                )
        self._ensure_fts()

    def _ensure_fts(self) -> None:
        try:
            self.conn.execute(
                "CREATE VIRTUAL TABLE IF NOT EXISTS session_fts USING fts5(session_id UNINDEXED, text)"
            )
            self.fts_available = True
        except sqlite3.OperationalError:
            self.fts_available = False

    @contextlib.contextmanager
    def transaction(self) -> Iterator[sqlite3.Connection]:
        if self.conn.in_transaction:
            # Nested users share the outer atomic unit; errors propagate to it.
            yield self.conn
            return
        self.conn.execute("BEGIN IMMEDIATE")
        try:
            yield self.conn
        except Exception:
            self.conn.execute("ROLLBACK")
            raise
        else:
            self.conn.execute("COMMIT")

    @staticmethod
    def dumps(value: object) -> str:
        return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False)

    @staticmethod
    def loads(value: str) -> object:
        return json.loads(value)
