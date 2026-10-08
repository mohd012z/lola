"""LOLA Data Science Engine: bounded, dependency-free CSV summary provider.

Deterministic numerical work only; no model inference or remote access.
"""
from __future__ import annotations

import csv
import io
import json
import math
from dataclasses import dataclass
from hashlib import sha256
from statistics import mean
from typing import Mapping

from lola_aura_provider import ProviderRequest, ProviderResult


@dataclass(frozen=True)
class DataSummary:
    rows: int
    columns: tuple[str, ...]
    missing: Mapping[str, int]
    numeric: Mapping[str, Mapping[str, float | int]]
    source_sha256: str

    def as_dict(self) -> dict:
        return {
            "rows": self.rows,
            "columns": list(self.columns),
            "missing": dict(self.missing),
            "numeric": {k: dict(v) for k, v in self.numeric.items()},
            "source_sha256": self.source_sha256,
        }


def summarize_csv(payload: bytes, *, max_bytes: int = 2_000_000, max_rows: int = 50_000) -> DataSummary:
    if not isinstance(payload, bytes) or len(payload) > max_bytes:
        raise ValueError("invalid or oversized CSV payload")
    text = payload.decode("utf-8-sig", errors="strict")
    reader = csv.DictReader(io.StringIO(text, newline=""), strict=True)
    columns = reader.fieldnames
    if not columns or len(set(columns)) != len(columns) or any(not c for c in columns):
        raise ValueError("CSV requires unique nonempty headers")
    missing = {c: 0 for c in columns}
    numeric_values: dict[str, list[float]] = {c: [] for c in columns}
    numeric_only = {c: True for c in columns}
    rows = 0
    for row in reader:
        rows += 1
        if rows > max_rows:
            raise ValueError("CSV row limit exceeded")
        if None in row or any(value is None for value in row.values()):
            raise ValueError("inconsistent CSV row width")
        for column in columns:
            value = row[column].strip()
            if not value:
                missing[column] += 1
                continue
            try:
                number = float(value)
                if not math.isfinite(number):
                    raise ValueError("non-finite number")
                numeric_values[column].append(number)
            except ValueError:
                numeric_only[column] = False
    numeric = {
        column: {"count": len(values), "mean": mean(values), "min": min(values), "max": max(values)}
        for column, values in numeric_values.items()
        if numeric_only[column] and values
    }
    return DataSummary(rows, tuple(columns), missing, numeric, sha256(payload).hexdigest())


class CsvSummaryProvider:
    provider_id = "lola.data.csv-summary"
    capabilities = ("data.csv.summarize",)

    def __init__(self, sources: Mapping[str, bytes]) -> None:
        self._sources = dict(sources)

    def execute(self, request: ProviderRequest) -> ProviderResult:
        if request.capability not in self.capabilities:
            raise ValueError("unsupported capability")
        if len(request.references) != 1 or request.references[0] not in self._sources:
            raise ValueError("one registered source reference is required")
        summary = summarize_csv(self._sources[request.references[0]])
        result = json.dumps(summary.as_dict(), sort_keys=True, allow_nan=False).encode("utf-8")
        return ProviderResult(
            provider_id=self.provider_id,
            capability=request.capability,
            media_type="application/json",
            payload=result,
            metadata={"source_sha256": summary.source_sha256, "deterministic": True},
            diagnostics={"mock": False, "validated_rows": summary.rows},
        )
