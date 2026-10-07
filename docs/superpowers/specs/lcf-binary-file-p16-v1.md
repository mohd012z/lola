# P16 — Binary `.lcf`: the durable cognitive container

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P16 — binary
`.lcf`"; S8; ".lcf = LOLA Cognitive Format" (its own identity, NOT GGUF); the
multi-layer table `L0 META … L12 INDEX`; and the governing rule:

```text
### Don't load the entire `.lcf`
Make it memory-mappable and segmented.
    LOLA.lcf
    ├── HEADER
    ├── DIRECTORY
    ├── GENERAL.lcfseg
    ├── CODING.lcfseg
    └── ...
Question → "Why is this motor overheating?"
    → activates only motor + electrical + thermal
    → hundreds of KB, rather than a 1–3 GB model.
```

## What P16 is (and is not)

The **durable on-disk envelope** the cognitive track finally needed. It does
not invent a payload format — it **wraps the two binary artifacts the stack
already proves out**: P12's **LCPK** packed causal graph and **LBCO** cognitive
bytecode, into ONE **versioned, segmented, memory-mappable** file with
**independent per-segment integrity**. Cognition is the payload (P10–P15); P16
is the durability + access layer over them. It builds on P12 (encodings) and
P15 (the thing that executes the bytecode) — never beside them.

```text
lola_knowledge_compiler (P10) -> CandidateSkill
   -> P12 pack_graph (LCPK)   -> graph payload
   -> P12 compile_skill_bytecode (LBCO) -> bytecode payload
        \--> P16 build_lcf(name, domain, segments)  ->  on-disk .lcf bytes
   open_lcf(path)  ->  LCFReader (mmap)  ->  segment(name)  ->  payload
        \--> P15 CognitiveVM executes the bytecode  ->  verdict
```

## The container format (`LCF1`, v1)

```text
LCF1 | ver | nseg | name | domain | manifest(JSON) | hcrc      ← L0 META
     | DIRECTORY: (name, kind, off, len, crc) x nseg            ← L12 INDEX
     | SECTIONS:  raw payload blobs at their absolute `off`      ← the layers
```

* **segmented** — each capability is a named, independently-addressable
  payload; `kind` tags its own format (`LCPK`, `LBCO`, or any future layer —
  the container is format-agnostic, so L6 EPISODE / L7 FAILURE drop in with no
  format change).
* **memory-mappable** — `open_lcf(path)` mmaps the file; `.segment(name)` reads
  a payload straight from the map at its absolute offset. No full-file parse,
  no model in RAM — the exact "activate only the segment you need" property.
* **independent per-segment integrity** — a header CRC (L0) **plus** a CRC in
  each DIRECTORY entry for its section. Corrupting **any** byte — header,
  directory, or a section's payload — is an `LCFError`, never a silent wrong
  answer (the §37 invariant, now at the file layer).
* **deterministic** — byte-stable for a given input order (no timestamps, no
  dict-order leakage): a durable artifact that hashes the same every build.

## `lola_lcf_file.py`

* `build_lcf(name, domain, segments, manifest) -> bytes` — the serializer
  (accepts a `{name: (kind, payload)}` Mapping or a list of such; rejects
  duplicate names; parses its own output so a builder bug is a build error).
* `parse_lcf(bytes) -> LCFContainer` — strict inverse; `LCFError` on any
  bad byte (magic, version, header CRC, directory CRC, out-of-range section,
  trailing bytes, truncation).
* `open_lcf(path) -> LCFReader` — the mmap reader: `segment(name)`,
  `names()`, `meta`, context-manager; validates the header on open, checks a
  section's CRC the moment it is read.
* `run_lcf_file_smoke()` — 8 checks.

## The headline proof (cognition survives the container)

`bytecode_executed_from_file_matches_runskill`: compile the **real power
domain** from the decisive-experiment corpus → `build_lcf` → write to disk →
read the **graph segment** back (reconstructs the skill's conditions +
diagnosis + recovery losslessly) **and** feed the **bytecode segment** to the
**P15 VM** → the VM reproduces `run_skill`'s verdicts on **every** power
structural + counterexample problem. The competence proven in P10–P14 is the
payload; the container preserves and serves it. `test_all_three_domains…`
extends the same round-trip + execute proof to **power / network / cooling**.

## Verification

- RED probe `probe_p16_red.py`: module absent → **0 gaps** after (magic,
  lossless reconstruct, any-byte corruption → LCFError, header meta,
  mmap segmented read, file-executed bytecode == run_skill, duplicate names).
- `tests/test_lola_lcf_file.py`: **17 passed** (adds: context manager,
  3-domain proof, trailing/truncation, determinism, generic coexisting kinds,
  missing-segment, small-artifact).
- `python lola.py --lcf-file-smoke` → `passed: true` (8/8), the whole power
  package is **396 bytes** (vs a 1–3 GB model it stands in for), 0 model calls.
- `--stack-verify` green (`lcf_file` stage). Triple-registered: `lola.py`
  flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only, zero model calls, deterministic.

## Where it lands

Branch `feat/lcf-binary-file-p16` off **main** (P12–P15 already merged,
`b922124`). This completes the §25 storage rung — P16 was "largely built via
P12" (§25 note); P16 makes it a real **on-disk `.lcf` file format + versioning**.
Next rung after this: **P17 — Android native runtime** (the session's own
track), then **P18 — GGUF controlled competition** (the `.lcf`/CEE vs
tiny-GGUF benchmark this format is the payload for).
