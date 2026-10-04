"""Validation and canonical evidence for discovered AURA MNN tensor contracts.

This layer consumes tensor metadata discovered from the real MNN session. It
intentionally does not guess Stable Diffusion tensor names or shapes.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
from typing import Iterable


@dataclass(frozen=True)
class TensorContract:
    name: str
    dims: tuple[int, ...]
    dimension_type: int
    type_code: int
    bits: int
    lanes: int

    def validate(self) -> tuple[str, ...]:
        reasons: list[str] = []
        if not self.name.strip():
            reasons.append("tensor_name_missing")
        if not 1 <= len(self.dims) <= 8:
            reasons.append("tensor_rank_out_of_range")
        if any(d <= 0 for d in self.dims):
            reasons.append("tensor_dimension_invalid")
        if self.bits <= 0 or self.bits > 64:
            reasons.append("tensor_bits_invalid")
        if self.lanes <= 0:
            reasons.append("tensor_lanes_invalid")
        return tuple(reasons)


@dataclass(frozen=True)
class ModelTensorContract:
    inputs: tuple[TensorContract, ...]
    outputs: tuple[TensorContract, ...]

    def validate(self) -> tuple[str, ...]:
        reasons: list[str] = []
        if not self.inputs:
            reasons.append("model_inputs_missing")
        if not self.outputs:
            reasons.append("model_outputs_missing")
        names: set[str] = set()
        for side, tensors in (("input", self.inputs), ("output", self.outputs)):
            for tensor in tensors:
                for reason in tensor.validate():
                    reasons.append(f"{side}:{tensor.name or '<unnamed>'}:{reason}")
                key = f"{side}:{tensor.name}"
                if key in names:
                    reasons.append(f"{side}:{tensor.name}:duplicate_tensor_name")
                names.add(key)
        return tuple(reasons)

    def canonical_json(self) -> str:
        payload = {
            "inputs": [asdict(t) for t in sorted(self.inputs, key=lambda x: x.name)],
            "outputs": [asdict(t) for t in sorted(self.outputs, key=lambda x: x.name)],
        }
        return json.dumps(payload, sort_keys=True, separators=(",", ":"))

    def sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()


def build_model_contract(inputs: Iterable[TensorContract], outputs: Iterable[TensorContract]) -> ModelTensorContract:
    """Build immutable evidence from one discovered MNN session contract."""
    return ModelTensorContract(tuple(inputs), tuple(outputs))


def compare_contracts(expected: ModelTensorContract, observed: ModelTensorContract) -> tuple[bool, tuple[str, ...]]:
    """Require exact canonical equality before tensor binding/inference."""
    reasons = list(observed.validate())
    if expected.sha256() != observed.sha256():
        reasons.append("model_tensor_contract_mismatch")
    return not reasons, tuple(reasons)
