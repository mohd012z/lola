from pathlib import Path
import shutil
import pytest
from lola_code_doctor import inspect

@pytest.mark.skipif(not shutil.which("bash"), reason="bash unavailable")
def test_nested_relative_shell_path(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    path = Path("android/device-diagnostics.sh")
    path.parent.mkdir()
    path.write_text("#!/bin/sh\necho ready\n", encoding="utf-8")
    assert inspect(path)["failed_checks"] == 0
    path.write_text("if then\n", encoding="utf-8")
    assert inspect(path)["failed_checks"] == 1
