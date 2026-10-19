"""Read-only media provider diagnostic tool for Pulse Player integration.

Accepts a local JSON manifest. No endpoint requests, scraping, token extraction,
DRM circumvention, or reverse engineering of third-party services.
"""
from __future__ import annotations
import argparse
import ipaddress
import json
from pathlib import Path
from urllib.parse import urlsplit

BLOCKED_CATEGORIES = {"nollywood", "adult", "18+", "xxx"}
APPROVED_KINDS = {"public_domain", "creative_commons", "licensed", "user_owned"}
ALLOWED_FORMATS = {"mp4", "hls", "dash", "webm", "youtube_embed"}

def assess(entry: dict) -> dict:
    name = str(entry.get("name", ""))[:160]
    category = str(entry.get("category", "")).strip().lower()
    kind = str(entry.get("rights", "")).strip().lower()
    fmt = str(entry.get("format", "")).strip().lower()
    url = str(entry.get("url", ""))
    reasons = []
    if category in BLOCKED_CATEGORIES or entry.get("adult") is True:
        reasons.append("content_excluded")
    if kind not in APPROVED_KINDS:
        reasons.append("rights_not_verified")
    if fmt not in ALLOWED_FORMATS:
        reasons.append("unsupported_format")
    try:
        p = urlsplit(url)
        host = p.hostname or ""
        if p.scheme != "https" or not host or p.username or p.password:
            reasons.append("invalid_https_url")
        else:
            try:
                ip = ipaddress.ip_address(host)
                if not ip.is_global:
                    reasons.append("non_public_destination")
            except ValueError:
                if host.lower() in {"localhost", "localhost.localdomain"} or host.endswith(".local"):
                    reasons.append("non_public_destination")
    except ValueError:
        reasons.append("invalid_url")
    return {"name": name, "category": category, "approved": not reasons,
            "reasons": reasons, "format": fmt}

def audit(items: list[dict]) -> dict:
    results = [assess(item) for item in items]
    return {"total": len(results), "approved": sum(x["approved"] for x in results),
            "rejected": sum(not x["approved"] for x in results), "items": results}

def main() -> None:
    parser = argparse.ArgumentParser(description="Offline provider metadata audit")
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    data = json.loads(args.manifest.read_text(encoding="utf-8"))
    if not isinstance(data, list) or not all(isinstance(x, dict) for x in data):
        parser.error("manifest must be a JSON array of objects")
    report = audit(data)
    encoded = json.dumps(report, indent=2)
    if args.output:
        args.output.write_text(encoded + "\n", encoding="utf-8")
    else:
        print(encoded)

if __name__ == "__main__":
    main()
