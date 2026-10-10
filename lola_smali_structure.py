"""Read-only structural summary for user-authorized Smali source trees.

Does not patch, rebuild, execute, or import third-party code.
"""
from __future__ import annotations
import argparse
import json
import re
from pathlib import Path

CLASS = re.compile(r"^\s*\.class\s+.*?(L[^\s;]+;)")
SUPER = re.compile(r"^\s*\.super\s+(L[^\s;]+;)")
METHOD = re.compile(r"^\s*\.method\s+(.+)$")
END_METHOD = re.compile(r"^\s*\.end\s+method\b")
REGISTERS = re.compile(r"^\s*\.(locals|registers)\s+(\d+)\b")
INVOKE = re.compile(r"^\s*(invoke-[\w/-]+)\b")
LABEL = re.compile(r"^\s*(:[\w$-]+)")
BRANCH = re.compile(r"^\s*(if-[\w-]+|goto(?:/\d+)?)\b")

def summarize_text(source: str) -> dict:
    classes, supers, methods, invocations, branches, labels = [], [], [], {}, {}, set()
    current = None
    for line in source.splitlines():
        stripped = line.lstrip()
        if not stripped or stripped.startswith("#"):
            continue
        m = CLASS.match(line)
        if m:
            classes.append(m.group(1))
        m = SUPER.match(line)
        if m:
            supers.append(m.group(1))
        m = METHOD.match(line)
        if m:
            current = {"signature": m.group(1), "register_kind": None, "register_count": None}
            methods.append(current)
        m = REGISTERS.match(line)
        if m and current is not None:
            current["register_kind"], current["register_count"] = m.group(1), int(m.group(2))
        if END_METHOD.match(line):
            current = None
        m = INVOKE.match(line)
        if m:
            invocations[m.group(1)] = invocations.get(m.group(1), 0) + 1
        m = BRANCH.match(line)
        if m:
            branches[m.group(1)] = branches.get(m.group(1), 0) + 1
        m = LABEL.match(line)
        if m:
            labels.add(m.group(1))
    return {"classes": classes, "superclasses": supers, "methods": methods,
            "invoke_opcodes": invocations, "branch_opcodes": branches, "label_count": len(labels)}

def summarize_tree(root: Path, max_files: int = 10000, max_bytes: int = 8 * 1024 * 1024) -> dict:
    root = root.resolve(strict=True)
    if not root.is_dir():
        raise ValueError("Expected a directory")
    output = {"root": str(root), "files": [], "totals": {"files": 0, "methods": 0, "classes": 0}, "warnings": []}
    for p in sorted(root.rglob("*.smali")):
        if output["totals"]["files"] >= max_files:
            output["warnings"].append("File count limit reached")
            break
        if p.is_symlink() or not p.resolve().is_relative_to(root):
            output["warnings"].append("Skipped symlink/out-of-tree file")
            continue
        if p.stat().st_size > max_bytes:
            output["warnings"].append("Skipped oversized file: " + str(p.relative_to(root)))
            continue
        result = summarize_text(p.read_text(encoding="utf-8", errors="replace"))
        output["files"].append({"path": str(p.relative_to(root)), **result})
        output["totals"]["files"] += 1
        output["totals"]["methods"] += len(result["methods"])
        output["totals"]["classes"] += len(result["classes"])
    return output

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    result = json.dumps(summarize_tree(args.directory), indent=2)
    if args.output:
        args.output.write_text(result + "\n", encoding="utf-8")
    else:
        print(result)

if __name__ == "__main__":
    main()
