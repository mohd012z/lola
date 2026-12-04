"""Regression guard for the Android emulator disk-space preflight.

The hosted runner failed AVD userdata allocation with 7.1 GB free while
Gradle's disposable dependency cache occupied ~1.3 GiB. This test verifies
the cache is reclaimed only after Gradle builds and APK outputs are retained.
"""
from pathlib import Path


def test_gradle_cache_reclaimed_after_build_before_emulator():
    workflow = Path(__file__).resolve().parents[1] / ".github/workflows/android-apk.yml"
    source = workflow.read_text(encoding="utf-8")
    build = source.index("- name: Build debug androidTest APK")
    cleanup = source.index("- name: Reclaim generated build intermediates before emulator")
    cache_delete = source.index('rm -rf "$HOME/.gradle/caches"')
    stage = source.index("- name: Stage APKs for local emulator checks")
    emulator = source.index("- name: Emulator install, launch and relaunch smoke")
    assert build < cleanup < cache_delete < stage < emulator
    cleanup_block = source[cleanup:stage]
    assert "test -s app/build/outputs/apk/debug/app-debug.apk" in cleanup_block
    assert "find app/build/outputs/apk -name '*androidTest*.apk'" in cleanup_block
    assert "rm -rf app/build/outputs/apk" not in cleanup_block


def test_apk_proof_and_publication_precede_emulator():
    workflow = Path(__file__).resolve().parents[1] / ".github/workflows/android-apk.yml"
    source = workflow.read_text(encoding="utf-8")
    assert "  workflow_dispatch:" in source
    lint = source.index("- name: Android lint")
    build = source.index("- name: Build debug APK")
    verify = source.index("- name: Verify APK signature, alignment and checksum")
    upload = source.index("- id: apk_upload")
    emulator = source.index("- name: Emulator install, launch and relaunch smoke")
    assert lint < build < verify < upload < emulator
    proof = source[verify:upload]
    assert 'apksigner" verify --verbose' in proof
    assert 'zipalign" -c -v 4' in proof
    assert "sha256sum" in proof
    assert "lib/x86_64/liblola_llama.so" in proof
    assert "BUILD_VERIFIED (not INSTALL_VERIFIED or RUNTIME_VERIFIED)" in proof
    assert "app-debug.apk.sha256" in source[upload:emulator]
    assert "steps.apk_upload.outcome" in source[upload:emulator]
