from pathlib import Path

import pytest

from lola_v3_session import WorkSessionStore
from lola_v3_store import CorruptState, SCHEMA_VERSION, V3Store, VersionConflict


def test_transaction_rollback_and_reopen(tmp_path: Path):
    db = tmp_path / "v3.sqlite"
    store = V3Store(db)
    with pytest.raises(RuntimeError):
        with store.transaction():
            store.conn.execute(
                "INSERT INTO workspaces(workspace_id,root_uri,generation,created_at) VALUES('w','x',0,0)"
            )
            raise RuntimeError("rollback")
    assert store.conn.execute("SELECT COUNT(*) FROM workspaces").fetchone()[0] == 0
    assert store.health_check()
    store.close()
    reopened = V3Store(db)
    assert int(reopened.conn.execute("SELECT value FROM schema_meta WHERE key='schema_version'").fetchone()[0]) == SCHEMA_VERSION
    assert reopened.health_check()
    reopened.close()


def test_session_persists_shared_context_and_pending_approval(tmp_path: Path):
    db = tmp_path / "v3.sqlite"
    store = V3Store(db)
    sessions = WorkSessionStore(store)
    s = sessions.create()
    s.active_destination = "work"
    s.selected_sources = ["manual.pdf:p21"]
    s.active_referent = {"source_id": "manual.pdf", "page": 21, "source_version": "abc"}
    s.pending_approval = {"id": "approval-1", "action": "write", "approved": False}
    s = sessions.save(s)
    sessions.checkpoint(s)
    sid = s.session_id
    store.close()

    reopened = V3Store(db)
    restored = WorkSessionStore(reopened).load(sid)
    assert restored is not None
    assert restored.active_destination == "work"
    assert restored.selected_sources == ["manual.pdf:p21"]
    assert restored.active_referent["page"] == 21
    assert restored.pending_approval["approved"] is False
    cp = WorkSessionStore(reopened).latest_checkpoint(sid)
    assert cp is not None and cp.pending_approval["id"] == "approval-1"
    reopened.close()


def test_optimistic_version_conflict_rejects_stale_writer(tmp_path: Path):
    store = V3Store(tmp_path / "v3.sqlite")
    sessions = WorkSessionStore(store)
    original = sessions.create()
    copy_a = sessions.load(original.session_id)
    copy_b = sessions.load(original.session_id)
    assert copy_a is not None and copy_b is not None
    copy_a.resource_mode = "cool"
    saved = sessions.save(copy_a)
    assert saved.version == 2
    copy_b.resource_mode = "performance"
    with pytest.raises(VersionConflict):
        sessions.save(copy_b)
    assert sessions.load(original.session_id).resource_mode == "cool"
    store.close()


def test_fts_session_search_when_available(tmp_path: Path):
    store = V3Store(tmp_path / "v3.sqlite")
    sessions = WorkSessionStore(store)
    s = sessions.create()
    sessions.index_message(s.session_id, "hydraulic pump relay troubleshooting")
    if store.fts_available:
        assert s.session_id in sessions.search("hydraulic")
    else:
        assert sessions.search("hydraulic") == []
    store.close()


def test_operation_journal_committed_state_survives_restart(tmp_path: Path):
    db = tmp_path / "v3.sqlite"
    store = V3Store(db)
    session = WorkSessionStore(store).create()
    store.create_operation("op-1", session.session_id, "file.write", "update source")
    assert store.transition_operation("op-1", "PLANNED", "AUTHORIZED")
    assert store.transition_operation("op-1", "AUTHORIZED", "RUNNING")
    assert store.transition_operation("op-1", "RUNNING", "COMMITTED", result_digest="sha256:abc")
    assert not store.transition_operation("op-1", "COMMITTED", "RUNNING")
    store.close()

    reopened = V3Store(db)
    row = reopened.operation("op-1")
    assert row is not None
    assert row["state"] == "COMMITTED"
    assert row["result_digest"] == "sha256:abc"
    assert row["committed_at"] is not None
    reopened.close()


def test_invalid_operation_transition_does_not_mutate(tmp_path: Path):
    store = V3Store(tmp_path / "v3.sqlite")
    session = WorkSessionStore(store).create()
    store.create_operation("op-2", session.session_id, "github.write", "publish")
    assert not store.transition_operation("op-2", "PLANNED", "COMMITTED")
    assert store.operation("op-2")["state"] == "PLANNED"
    store.close()


def test_corrupt_json_is_classified(tmp_path: Path):
    store = V3Store(tmp_path / "v3.sqlite")
    with pytest.raises(CorruptState):
        store.loads("{broken")
    store.close()
