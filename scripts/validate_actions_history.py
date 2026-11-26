"""Fail-closed validation for a paginated Actions run census."""
import json
import sys
from pathlib import Path


def validate(pages):
    if not isinstance(pages, list) or not pages:
        raise ValueError("Missing workflow history pages")
    expected = None
    ids = set()
    for page in pages:
        if not isinstance(page, dict):
            raise ValueError("Invalid workflow history page")
        total = page.get("total_count")
        runs = page.get("workflow_runs")
        if type(total) is not int or total < 0 or not isinstance(runs, list):
            raise ValueError("Invalid count or runs")
        if expected is None:
            expected = total
        if total != expected:
            raise ValueError("History count changed during pagination")
        for run in runs:
            if not isinstance(run, dict) or type(run.get("id")) is not int or run["id"] <= 0:
                raise ValueError("Invalid run ID")
            if run["id"] in ids:
                raise ValueError("Duplicate run ID")
            ids.add(run["id"])
    if len(ids) != expected:
        raise ValueError("Incomplete workflow history")
    return len(ids)


def main():
    try:
        count = validate(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8")))
    except (OSError, ValueError, IndexError) as exc:
        print("History rejected: " + type(exc).__name__, file=sys.stderr)
        return 1
    print(f"Validated {count} unique workflow runs")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
