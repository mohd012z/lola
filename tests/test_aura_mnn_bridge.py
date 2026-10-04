from pathlib import Path
import sys

from lola_aura_mnn_adapter import MNNGenerationRequest
from lola_aura_mnn_bridge import SubprocessMNNBridge


def test_shell_metacharacters_remain_prompt_data(tmp_path):
    # Python fixture accepts arbitrary argv; if a shell were used the metacharacters could alter execution.
    bridge = SubprocessMNNBridge(sys.executable, ("-c", "import sys,pathlib; pathlib.Path(sys.argv[-1]).write_bytes(b'x')"), 2)
    req = MNNGenerationRequest("cat; echo SHOULD_NOT_RUN && $(whoami)", "model")
    out = tmp_path / "out.png"
    result = bridge.generate(req, out)
    assert result.success
    assert out.read_bytes() == b"x"


def test_timeout_returns_deterministic_failure(tmp_path):
    bridge = SubprocessMNNBridge(sys.executable, ("-c", "import time; time.sleep(2)"), 0.05)
    result = bridge.generate(MNNGenerationRequest("cat", "model"), tmp_path / "out.png")
    assert not result.success
    assert result.diagnostic == "mnn_bridge_timeout"


def test_missing_executable_is_failure(tmp_path):
    bridge = SubprocessMNNBridge(str(tmp_path / "missing-exe"))
    result = bridge.generate(MNNGenerationRequest("cat", "model"), tmp_path / "out.png")
    assert not result.success
