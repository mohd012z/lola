# Smali structural analysis — external research integration

Reference: https://github.com/yo-yo-yo-jbo/android_smali

The linked repository is an educational guide with a toy APK, not a reusable Smali engine. Its README explains class descriptors, method signatures, `.locals`/`.registers`, parameter registers, invoke instructions, branch labels, multidex Smali directories, APKTool decode/build and APK signing.

## New original LOLA implementation

`lola_smali_structure.py` is a read-only, bounded structural indexer for an already decoded Smali directory. It identifies class/superclass descriptors, method declarations, register counts, invocation opcodes, branch opcodes and labels. It supports multiple `smali_classesN` directories.

Usage:

```bash
python lola_smali_structure.py /path/to/authorized/decoded-project --output smali-report.json
python -m unittest discover -s tests -p 'test_smali_structure.py'
```

This is **not** a verifier or complete parser. Its output is a heuristic index; instruction-level correctness, data-flow and control-flow require a proper parser/CFG engine and fixtures.

## Future acceptance gates

1. Test multiple DEX layouts and malformed inputs.
2. Integrate with the existing `lola_android_converter.py` and managed APKTool.
3. Add opcode semantics and register type tracking with real parser support.
4. Require explicit user authorization before source modification.
5. Validate build and signing on original, non-proprietary test APKs.
6. Record tool availability and actual test results separately.

No external toy APK or third-party executable is copied into LOLA. Never disable app security checks, licensing, or certificate verification to force a build or installation.
