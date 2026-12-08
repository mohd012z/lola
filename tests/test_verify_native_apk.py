import importlib.util
from pathlib import Path
import subprocess
import zipfile
import pytest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("verify_native_apk", ROOT / "scripts/verify_native_apk.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

def fixture(tmp_path, small=False):
    apk = tmp_path / "app.apk"
    with zipfile.ZipFile(apk, "w") as z:
        z.writestr("AndroidManifest.xml", b"manifest")
        z.writestr("classes.dex", b"dex")
        for abi, machine in module.ABI_MACHINES.items():
            header = bytearray(64)
            header[:6] = b"\x7fELF\x02\x01"
            header[18:20] = machine.to_bytes(2, "little")
            z.writestr(f"lib/{abi}/liblola_llama.so", header + bytes(10 if small else 1_000_001))
    return apk

def test_accepts_defined_exports(tmp_path, monkeypatch):
    monkeypatch.setattr(module.subprocess, "run", lambda *a, **k: subprocess.CompletedProcess(a, 0, f"1: 0001 8 FUNC GLOBAL DEFAULT 12 {module.SYMBOL}\n", ""))
    module.verify(fixture(tmp_path))

def test_rejects_stub(tmp_path):
    with pytest.raises(ValueError, match="suspiciously small"):
        module.verify(fixture(tmp_path, small=True))

def test_rejects_missing_or_undefined_export(tmp_path, monkeypatch):
    monkeypatch.setattr(module.subprocess, "run", lambda *a, **k: subprocess.CompletedProcess(a, 0, f"1: 0000 0 FUNC GLOBAL DEFAULT UND {module.SYMBOL}\n", ""))
    with pytest.raises(ValueError, match="missing defined runtime"):
        module.verify(fixture(tmp_path))
