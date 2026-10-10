"""Read-only APK archive comparison for authorized app development."""
from __future__ import annotations
import argparse
import hashlib
import json
import zipfile
from pathlib import Path

MAX_ENTRIES = 200000
MAX_UNCOMPRESSED = 2 * 1024 ** 3

def inventory(path):
    path = Path(path)
    entries = {}
    total = 0
    with zipfile.ZipFile(path) as archive:
        infos = archive.infolist()
        if len(infos) > MAX_ENTRIES:
            raise ValueError("Archive entry limit exceeded")
        for item in infos:
            name = item.filename
            if item.is_dir():
                continue
            parts = name.replace("\\", "/").split("/")
            if name.startswith("/") or ".." in parts or "\x00" in name or "\\" in name:
                raise ValueError("Unsafe archive path")
            if name in entries:
                raise ValueError("Duplicate archive path")
            total += item.file_size
            if total > MAX_UNCOMPRESSED:
                raise ValueError("Archive uncompressed size limit exceeded")
            h = hashlib.sha256()
            with archive.open(item) as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    h.update(block)
            entries[name] = {"sha256": h.hexdigest(), "size": item.file_size}
    return entries

def compare(left, right):
    a, b = inventory(left), inventory(right)
    old, new = set(a), set(b)
    return {
        "left": str(left), "right": str(right),
        "added": sorted(new - old),
        "removed": sorted(old - new),
        "modified": sorted(k for k in old & new if a[k]["sha256"] != b[k]["sha256"]),
        "unchanged_count": sum(a[k]["sha256"] == b[k]["sha256"] for k in old & new),
        "scope": "ZIP entries only; no semantic manifest/DEX interpretation",
    }

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("old_apk", type=Path)
    p.add_argument("new_apk", type=Path)
    args = p.parse_args()
    print(json.dumps(compare(args.old_apk, args.new_apk), indent=2))

if __name__ == "__main__":
    main()
