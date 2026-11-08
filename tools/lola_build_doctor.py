#!/usr/bin/env python3
"""Read-only LOLA Android CI failure classifier. No credentials, deployments or code edits."""
import argparse
import json
import re
from pathlib import Path

RULES = (
    ("gradle_distribution_http_504", r"(?:Gradle distribution|gradle-8\\.7-bin\\.zip|Provision Gradle 8\\.7)[\\s\\S]{0,1500}(?:HTTP response(?: code)?:? 504|Unexpected HTTP response: 504)", "Gradle distribution endpoint unavailable; inspect cached or runner-installed Gradle before rerunning."),
    ("gradle_distribution_http_504", r"(?:HTTP response(?: code)?:? 504|Unexpected HTTP response: 504)[\\s\\S]{0,1500}gradle", "Gradle distribution endpoint unavailable; inspect cached or runner-installed Gradle before rerunning."),
    ("kotlin_compile", r"(?:^|\\n)(?:e: |.*\\berror: .*\\.kt:)", "Inspect Kotlin compiler diagnostics and fix the cited source line."),
    ("android_sdk", r"(?:SDK location not found|Failed to find Platform SDK|Failed to install.*android)", "Verify Android SDK and build-tools provisioning."),
    ("tests", r"(?:[1-9][0-9]* failed,|There were failing tests|Execution failed for task .*testDebugUnitTest)", "Inspect individual failing assertions; do not retry deterministic failures."),
    ("apk_verification", r"(?:apksigner.*(?:ERROR|failed)|zipalign.*(?:FAILED|failed)|badging.*(?:failed|not found))", "Inspect APK packaging/signing output."),
)
def diagnose(log):
    found = []
    for code, pattern, remedy in RULES:
        if re.search(pattern, log, re.IGNORECASE | re.MULTILINE) and code not in [x["code"] for x in found]:
            found.append({"code": code, "remedy": remedy})
    return {"schema": "lola-build-doctor-v1", "findings": found, "classification": found[0]["code"] if found else "unknown", "autofix": False}

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("log", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = diagnose(args.log.read_text(encoding="utf-8", errors="replace"))
    output = json.dumps(report, indent=2) + "\n"
    if args.output:
        args.output.write_text(output, encoding="utf-8")
    print(output, end="")

if __name__ == "__main__":
    main()
