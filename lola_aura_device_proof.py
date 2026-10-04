"""Device-proof orchestration for AURA MNN CPU qualification.

This module deliberately composes existing authorities rather than duplicating
JNI, validation, hashing, or Manifest V2 logic.
"""
from __future__ import annotations

from pathlib import Path

from lola_aura_android_benchmark_runner import AndroidBenchmarkRequest, AndroidMNNBenchmarkRunner
from lola_aura_validated_execution import ValidatedGenerationRequest, execute_validated_generation


def run_device_proof(
    runner: AndroidMNNBenchmarkRunner,
    benchmark_request: AndroidBenchmarkRequest,
    *,
    prompt: str,
    output_path: str | Path,
):
    """Run one CPU generation through validation and evidence capture.

    The benchmark request remains the single source of truth for dimensions,
    steps, seed and model resource root, preventing evidence/request drift.
    """
    generation = ValidatedGenerationRequest(
        prompt=prompt,
        model_path=benchmark_request.resource_root,
        width=benchmark_request.width,
        height=benchmark_request.height,
        steps=benchmark_request.steps,
        seed=benchmark_request.seed,
    )

    return runner.run(
        benchmark_request,
        execute_validated=lambda: execute_validated_generation(
            runner.bridge,
            generation,
            output_path,
        ),
    )
