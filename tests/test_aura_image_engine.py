from __future__ import annotations

import sys

import pytest

from lola_aura_image_engine import CliImageEngineAdapter, provider_from_engine


def test_cli_adapter_builds_engine_scoped_provider_config() -> None:
    adapter = CliImageEngineAdapter(
        engine_id="fixture",
        command=(sys.executable, "engine.py", "{prompt}", "{output}"),
        timeout_seconds=12.0,
    )

    config = adapter.build_config()

    assert config.provider_id == "local-image:fixture"
    assert config.command[0] == sys.executable
    assert config.timeout_seconds == 12.0


def test_provider_from_engine_preserves_engine_boundary() -> None:
    adapter = CliImageEngineAdapter(
        engine_id="fixture",
        command=(sys.executable, "engine.py", "{output}"),
    )

    provider = provider_from_engine(adapter)

    assert provider.provider_id == "local-image:fixture"
    assert provider.capabilities == ("media.image.generate",)


def test_adapter_rejects_invalid_output_path() -> None:
    with pytest.raises(ValueError, match="workspace-local"):
        CliImageEngineAdapter(
            engine_id="fixture",
            command=(sys.executable, "engine.py"),
            output_name="../escape.png",
        )


def test_adapter_rejects_empty_identity_or_command() -> None:
    with pytest.raises(ValueError, match="engine_id"):
        CliImageEngineAdapter(engine_id=" ", command=(sys.executable,))
    with pytest.raises(ValueError, match="command"):
        CliImageEngineAdapter(engine_id="fixture", command=())
