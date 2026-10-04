"""Concrete host-side harness for one challenge-bound Android AURA run.

The caller supplies the real Android/JNI native API and device telemetry probes.
This module composes the existing production authorities; it does not emulate
MNN inference or manufacture device evidence.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest, AndroidMNNBenchmarkRunner
from lola_aura_android_jni_bridge import AndroidJniMNNBridge, AndroidMNNNativeApi
from lola_aura_device_challenge import DeviceQualificationChallenge, verify_device_challenge
from lola_aura_device_proof import run_device_proof
from lola_aura_device_proof_session import DeviceProofSessionResult, finalize_device_proof_session
from lola_aura_qualification_report import build_qualification_report


@dataclass(frozen=True)
class AndroidDeviceHarnessResult:
    session: DeviceProofSessionResult
    manifest_sha256: str
    artifact_sha256: str


def run_android_device_qualification(
    *,
    native: AndroidMNNNativeApi,
    benchmark_request: AndroidBenchmarkRequest,
    challenge: DeviceQualificationChallenge,
    prompt: str,
    output_path: str | Path,
    available_ram_mb: Callable[[], int | None],
    available_storage_mb: Callable[[], int | None],
    expected_build_revision: str,
    now: int,
) -> AndroidDeviceHarnessResult:
    """Execute real JNI/MNN generation and finalize its challenge-bound proof."""
    challenge_ok, reasons = verify_device_challenge(
        challenge,
        expected_build_revision=expected_build_revision,
        now=now,
    )
    if not challenge_ok:
        return AndroidDeviceHarnessResult(
            session=DeviceProofSessionResult(False, reasons, challenge.sha256(), None),
            manifest_sha256="",
            artifact_sha256="",
        )
    if benchmark_request.runtime_revision != challenge.build_revision:
        reason = ("benchmark_build_revision_mismatch",)
        return AndroidDeviceHarnessResult(
            session=DeviceProofSessionResult(False, reason, challenge.sha256(), None),
            manifest_sha256="",
            artifact_sha256="",
        )

    bridge = AndroidJniMNNBridge(native)
    runner = AndroidMNNBenchmarkRunner(bridge, available_ram_mb, available_storage_mb)
    manifest = run_device_proof(
        runner,
        benchmark_request,
        prompt=prompt,
        output_path=output_path,
    )
    report = build_qualification_report(manifest)
    session = finalize_device_proof_session(
        report,
        challenge,
        expected_build_revision=expected_build_revision,
        now=now,
    )
    return AndroidDeviceHarnessResult(
        session=session,
        manifest_sha256=manifest.manifest_sha256(),
        artifact_sha256=manifest.measurement.artifact_sha256,
    )
