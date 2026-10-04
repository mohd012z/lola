"""Deterministic, audit-friendly reporting for AURA device qualification."""
from __future__ import annotations

from dataclasses import asdict
import json

from lola_aura_device_benchmark_v2 import DeviceBenchmarkManifestV2
from lola_aura_device_qualification import DeviceQualificationPolicy, qualify_device_manifest

REPORT_SCHEMA_VERSION = 1


def build_qualification_report(
    manifest: DeviceBenchmarkManifestV2,
    policy: DeviceQualificationPolicy = DeviceQualificationPolicy(),
) -> dict:
    """Return a JSON-safe report bound to the exact manifest and resources."""
    result = qualify_device_manifest(manifest, policy)
    return {
        "schema_version": REPORT_SCHEMA_VERSION,
        "status": "QUALIFIED" if result.qualified else "REJECTED",
        "qualified": result.qualified,
        "reasons": list(result.reasons),
        "manifest_sha256": result.manifest_sha256,
        "resource_set_sha256": result.resource_set_sha256,
        "policy": asdict(policy),
        "device": asdict(manifest.device),
        "parameters": asdict(manifest.parameters),
        "measurement": asdict(manifest.measurement),
        "execution": asdict(manifest.engine.execution),
    }


def qualification_report_json(
    manifest: DeviceBenchmarkManifestV2,
    policy: DeviceQualificationPolicy = DeviceQualificationPolicy(),
) -> str:
    """Canonical JSON suitable for CI artifacts, logs, and later hashing."""
    return json.dumps(build_qualification_report(manifest, policy), sort_keys=True, separators=(",", ":"))
