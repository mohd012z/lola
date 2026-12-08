#!/usr/bin/env python3
"""Verify the APK container and real-runtime JNI exports without shell quoting."""
import argparse
from pathlib import Path
import subprocess
import tempfile
import zipfile

SYMBOL = "Java_com_msa_lola_engine_JniGgufNativeBridge_nativeRuntimeLinked"
ABI_MACHINES = {"arm64-v8a": 183, "x86_64": 62}

def verify(apk, readelf="readelf"):
    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as tmp:
        names = set(archive.namelist())
        if "AndroidManifest.xml" not in names:
            raise ValueError("Missing AndroidManifest.xml")
        if "classes.dex" not in names:
            raise ValueError("Missing classes.dex")
        bad = archive.testzip()
        if bad:
            raise ValueError(f"APK CRC failed: {bad}")
        for abi, machine in ABI_MACHINES.items():
            member = f"lib/{abi}/liblola_llama.so"
            info = archive.getinfo(member)
            if info.file_size <= 1_000_000:
                raise ValueError(f"{abi}: native library suspiciously small: {info.file_size}")
            data = archive.read(member)
            if data[:6] != b"\x7fELF\x02\x01" or int.from_bytes(data[18:20], "little") != machine:
                raise ValueError(f"{abi}: invalid ELF64 architecture")
            target = Path(tmp) / (abi + ".so")
            target.write_bytes(data)
            result = subprocess.run([readelf, "--wide", "--dyn-syms", str(target)], check=True, capture_output=True, text=True)
            symbols = [line.split() for line in result.stdout.splitlines()]
            if not any(len(fields) >= 8 and fields[6] != "UND" and fields[7] == SYMBOL for fields in symbols):
                raise ValueError(f"{abi}: missing defined runtime JNI export {SYMBOL}")
            print(f"PASS {abi}: {len(data)} bytes; ELF and JNI export verified")
    print("PASS APK package structure (not inference proof)")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    verify(args.apk)
