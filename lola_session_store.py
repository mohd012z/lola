"""Transactional SQLite conversation store with explicit provenance.

No model-generated statement is promoted to verified knowledge here.
"""
from __future__ import annotations

import json
import sqlite3
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Mapping


@dataclass(frozen=True)
class StoredEvent:
    session_id: str
    sequence: int
    role: str
    content: str
    provenance: str
    metadata: dict[str, Any]


class SessionStore:
    def __init__(self, database: str | Path = ":memory:") -> None:
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(str(database), check_same_thread=False)
        self._conn.execute("PRAGMA foreign_keys=ON")
        self._conn.execute(
            "CREATE TABLE IF NOT EXISTS sessions ("
            "session_id TEXT PRIMARY KEY NOT NULL, created_at TEXT NOT NULL "
            "DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')))"
        )
        self._conn.execute(
            "CREATE TABLE IF NOT EXISTS events ("
            "session_id TEXT NOT NULL REFERENCES sessions(session_id), "
            "sequence INTEGER NOT NULL CHECK(sequence > 0), "
            "role TEXT NOT NULL, content TEXT NOT NULL, provenance TEXT NOT NULL, "
            "metadata_json TEXT NOT NULL, "
            "PRIMARY KEY(session_id,sequence))"
        )
        self._conn.commit()

    def __enter__(self) -> "SessionStore":
        return self

    def __exit__(self, exc_type: object, exc: object, tb: object) -> None:
        self.close()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def append(
        self,
        session_id: str,
        role: str,
        content: str,
        *,
        provenance: str,
        metadata: Mapping[str, Any] | None = None,
    ) -> StoredEvent:
        if not all(isinstance(v, str) and v.strip() for v in (session_id, role, provenance)):
            raise ValueError("session_id, role and provenance must be nonempty strings")
        if not isinstance(content, str):
            raise TypeError("content must be a string")
        payload = json.dumps(dict(metadata or {}), sort_keys=True, allow_nan=False)
        with self._lock, self._conn:
            self._conn.execute(
                "INSERT OR IGNORE INTO sessions(session_id) VALUES (?)", (session_id,)
            )
            row = self._conn.execute(
                "SELECT COALESCE(MAX(sequence),0)+1 FROM events WHERE session_id=?",
                (session_id,),
            ).fetchone()
            sequence = int(row[0])
            self._conn.execute(
                "INSERT INTO events(session_id,sequence,role,content,provenance,metadata_json) "
                "VALUES (?,?,?,?,?,?)",
                (session_id, sequence, role, content, provenance, payload),
            )
        return StoredEvent(session_id, sequence, role, content, provenance, json.loads(payload))

    def history(self, session_id: str) -> tuple[StoredEvent, ...]:
        if not isinstance(session_id, str) or not session_id.strip():
            raise ValueError("session_id must be a nonempty string")
        with self._lock:
            rows = self._conn.execute(
                "SELECT sequence,role,content,provenance,metadata_json "
                "FROM events WHERE session_id=? ORDER BY sequence", (session_id,)
            ).fetchall()
        return tuple(
            StoredEvent(session_id, seq, role, content, provenance, json.loads(meta))
            for seq, role, content, provenance, meta in rows
        )
