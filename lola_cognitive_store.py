"""SQLite prototype for LCF logical knowledge. Semantics first; binary format later."""
from __future__ import annotations
import sqlite3
from dataclasses import dataclass
from typing import Iterable

@dataclass(frozen=True)
class Relation:
    source: str
    predicate: str
    target: str
    evidence_id: str
    state: str = "VALIDATED"

class CognitiveStore:
    def __init__(self, path: str = ":memory:") -> None:
        self.db=sqlite3.connect(path)
        self.db.execute("PRAGMA foreign_keys=ON")
        self.db.executescript("""
        CREATE TABLE IF NOT EXISTS entity(
          id TEXT PRIMARY KEY, kind TEXT NOT NULL, function TEXT NOT NULL DEFAULT '');
        CREATE TABLE IF NOT EXISTS relation(
          source TEXT NOT NULL, predicate TEXT NOT NULL, target TEXT NOT NULL,
          evidence_id TEXT NOT NULL, state TEXT NOT NULL,
          PRIMARY KEY(source,predicate,target,evidence_id));
        CREATE INDEX IF NOT EXISTS relation_source_idx ON relation(source,predicate);
        CREATE INDEX IF NOT EXISTS relation_target_idx ON relation(target,predicate);
        """)
    def close(self) -> None: self.db.close()
    def add_entity(self, entity_id:str, kind:str, function:str="") -> None:
        self.db.execute("INSERT OR REPLACE INTO entity(id,kind,function) VALUES(?,?,?)",(entity_id,kind,function)); self.db.commit()
    def add_relation(self, relation:Relation) -> None:
        if relation.state not in {"VALIDATED","CONDITIONAL","DISPUTED","FALSIFIED","STALE","SUPERSEDED"}:
            raise ValueError("invalid relation state")
        self.db.execute("INSERT OR IGNORE INTO relation VALUES(?,?,?,?,?)",
                        (relation.source,relation.predicate,relation.target,relation.evidence_id,relation.state)); self.db.commit()
    def outgoing(self, source:str, predicate:str|None=None) -> tuple[Relation,...]:
        sql="SELECT source,predicate,target,evidence_id,state FROM relation WHERE source=?"
        args:list[str]=[source]
        if predicate is not None: sql+=" AND predicate=?"; args.append(predicate)
        sql+=" ORDER BY predicate,target,evidence_id"
        return tuple(Relation(*row) for row in self.db.execute(sql,args))
    def incoming(self, target:str, predicate:str|None=None) -> tuple[Relation,...]:
        sql="SELECT source,predicate,target,evidence_id,state FROM relation WHERE target=?"
        args:list[str]=[target]
        if predicate is not None: sql+=" AND predicate=?"; args.append(predicate)
        sql+=" ORDER BY source,predicate,evidence_id"
        return tuple(Relation(*row) for row in self.db.execute(sql,args))
