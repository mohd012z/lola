"""Bounded in-memory SQL analytics for LOLA H2.

No filesystem/network access, no arbitrary SQL, no schema inference.
"""
from __future__ import annotations

import csv
import io
import math
import re
import sqlite3
from dataclasses import dataclass
from hashlib import sha256
from typing import Mapping

IDENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,63}$")
TYPES = {"TEXT": "TEXT", "INTEGER": "INTEGER", "REAL": "REAL"}


@dataclass(frozen=True)
class ColumnSpec:
    name: str
    kind: str
    nullable: bool = True

    def __post_init__(self):
        if not IDENT.fullmatch(self.name) or self.kind not in TYPES:
            raise ValueError("invalid column schema")


def analyze_csv_sql(
    payload: bytes,
    schema: tuple[ColumnSpec, ...],
    *,
    group_by: str,
    measure: str,
    max_bytes: int = 2_000_000,
    max_rows: int = 50_000,
) -> dict:
    if not isinstance(payload, bytes) or len(payload) > max_bytes:
        raise ValueError("invalid or oversized input")
    if not schema or len(schema) > 100 or len({c.name for c in schema}) != len(schema):
        raise ValueError("invalid schema")
    by_name = {c.name: c for c in schema}
    if group_by not in by_name or measure not in by_name or by_name[measure].kind not in ("INTEGER", "REAL"):
        raise ValueError("invalid aggregation columns")
    reader = csv.DictReader(io.StringIO(payload.decode("utf-8-sig"), newline=""), strict=True)
    if reader.fieldnames != [c.name for c in schema]:
        raise ValueError("header does not match declared schema")
    db = sqlite3.connect(":memory:")
    try:
        defs = ", ".join(f'"{c.name}" {c.kind}' for c in schema)
        db.execute(f"CREATE TABLE data ({defs})")
        placeholders = ",".join("?" for _ in schema)
        rows = 0
        for record in reader:
            rows += 1
            if rows > max_rows:
                raise ValueError("row limit exceeded")
            if None in record or any(v is None for v in record.values()):
                raise ValueError("inconsistent row width")
            values = []
            for col in schema:
                raw = record[col.name].strip()
                if raw == "":
                    if not col.nullable:
                        raise ValueError(f"missing required value: {col.name}")
                    values.append(None)
                elif col.kind == "INTEGER":
                    if not re.fullmatch(r"[+-]?[0-9]+", raw):
                        raise ValueError(f"invalid integer: {col.name}")
                    values.append(int(raw))
                elif col.kind == "REAL":
                    num = float(raw)
                    if not math.isfinite(num):
                        raise ValueError(f"nonfinite real: {col.name}")
                    values.append(num)
                else:
                    values.append(raw)
            db.execute(f"INSERT INTO data VALUES ({placeholders})", values)
        # Identifiers are safe because they must match declared, validated schema names.
        query = (f'SELECT "{group_by}", COUNT(*), COUNT("{measure}"), '
                 f'AVG("{measure}"), MIN("{measure}"), MAX("{measure}") '
                 f'FROM data GROUP BY "{group_by}" ORDER BY "{group_by}"')
        groups = [
            {"group": key, "rows": count, "numeric_count": n,
             "mean": avg, "min": low, "max": high}
            for key, count, n, avg, low, high in db.execute(query)
        ]
        return {"source_sha256": sha256(payload).hexdigest(),
                "rows": rows, "group_by": group_by, "measure": measure,
                "groups": groups, "engine": "sqlite-memory"}
    finally:
        db.close()
