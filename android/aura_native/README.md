# AURA Native Compatibility / Introspection Tree

`android/aura_native` is **compatibility/introspection-only** during AURA runtime convergence. It is not the production generation implementation and must not be linked as a second AURA MNN generator.

## Why this tree is not production authority

This tree exposes an ABI that is incompatible with the canonical `android/aura_mnn_native` boundary:

- this compatibility tree uses raw `AuraMnnContext*` pointers;
- the canonical generator uses opaque `int64_t` handles;
- status/error families and exported metadata differ;
- this tree's current `aura_mnn_generate` does not implement real diffusion generation and returns an inference failure.

The production generation source of truth is `android/aura_mnn_native`.

## Introspection migration warning

This tree contains useful tensor-introspection concepts, but the existing tensor-name implementation assigns borrowed `entry.first.c_str()` pointers while the public contract suggests the names remain context-owned. That pointer lifetime is not proven and must not be copied into the canonical ABI.

Any future migration of tensor introspection must copy names into caller-owned or explicitly context-owned storage, define lifetime rules, add ABI tests, and land in the canonical tree before consumers may rely on it.

## Removal policy

Do not delete this tree until all references have been inventoried and any required introspection functionality has been migrated and verified. Until then, treat it as compatibility evidence only—not as production generation code.
