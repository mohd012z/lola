import hashlib
import pytest

from lola_aura_diffusion_resources import (
    DiffusionResource, DiffusionResourceSet, MNN_SD15_REQUIRED, identify_resource_set,
)


def write_sd15(root):
    for name in MNN_SD15_REQUIRED:
        (root / name).write_bytes(("fixture:" + name).encode())


def test_resource_set_is_order_independent_and_hash_bound(tmp_path):
    write_sd15(tmp_path)
    first = identify_resource_set(str(tmp_path), "mnn-sd15", MNN_SD15_REQUIRED)
    second = identify_resource_set(str(tmp_path), "mnn-sd15", reversed(MNN_SD15_REQUIRED))
    assert first.sha256() == second.sha256()
    assert first.total_bytes() == sum((tmp_path / p).stat().st_size for p in MNN_SD15_REQUIRED)
    assert {r.relative_path for r in first.resources} == set(MNN_SD15_REQUIRED)


def test_resource_mutation_changes_aggregate_identity(tmp_path):
    write_sd15(tmp_path)
    before = identify_resource_set(str(tmp_path), "mnn-sd15", MNN_SD15_REQUIRED).sha256()
    (tmp_path / "unet.mnn").write_bytes(b"changed")
    after = identify_resource_set(str(tmp_path), "mnn-sd15", MNN_SD15_REQUIRED).sha256()
    assert before != after


def test_missing_required_resource_fails_closed(tmp_path):
    write_sd15(tmp_path)
    (tmp_path / "tokenizer.mtok").unlink()
    with pytest.raises(FileNotFoundError):
        identify_resource_set(str(tmp_path), "mnn-sd15", MNN_SD15_REQUIRED)


def test_resource_path_escape_is_rejected(tmp_path):
    write_sd15(tmp_path)
    with pytest.raises(ValueError):
        identify_resource_set(str(tmp_path), "mnn-sd15", ["../outside.mnn"])


def test_duplicate_resource_names_are_rejected():
    r = DiffusionResource("unet.mnn", hashlib.sha256(b"x").hexdigest(), 1)
    with pytest.raises(ValueError):
        DiffusionResourceSet("mnn-sd15", (r, r))
