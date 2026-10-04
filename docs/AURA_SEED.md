# AURA-SEED execution kernel

AURA-SEED is LOLA's bounded execution-orchestration layer. It does not replace
Kernel_AI and does not grant itself action authority.

## Authority split

- **Kernel_AI:** WHAT / WHY / semantic judgment.
- **AURA-SEED:** HOW / WHERE / bounded operational selection.
- **Episode engine:** durable current-work state.
- **KSB:** meaningful state deltas between authority domains.
- **LKS:** validated reusable knowledge only.

## Execution flow

`Kernel_AI -> ExecutionCapsule -> Episode -> KSB -> AURA-SEED -> provider -> artifact -> evidence -> final gate`

The first implementation deliberately stops before provider execution. It
establishes the contracts required to add image/video adapters safely.

## Core invariants

1. ExecutionCapsule is immutable and preserves hard constraints.
2. Provider compatibility and authority/location are hard gates.
3. Quality floor is checked before cost optimization.
4. Provider availability never grants execution authority.
5. Expensive jobs use idempotent JobTickets.
6. KSB-facing orchestration emits meaningful StateDelta transitions rather
   than high-frequency progress chatter.
7. Artifact consumers use the minimum sufficient representation (R0-R5).
8. Remote providers require both an allowed REMOTE location and explicit
   network permission.

## Representation ladder

- R0: content hash
- R1: metadata
- R2: summary
- R3: structural features
- R4: keyframes/thumbnail references
- R5: full artifact storage reference

## Next integration slices

1. Image capability adapters: `media.image.generate`, `media.image.edit`.
2. Video adapters: `media.video.generate`, `media.video.from_image`.
3. Evidence ladder and hard quality gates.
4. CAS-backed artifact manifests and reproducibility classes.
5. Episode/KSB bridge and crash-resume persistence.
6. Local/LAN/remote runtime profiling and measured route cost.

No external provider is a source of verification authority. Generated output
must pass LOLA evidence gates before it can be treated as solved or promoted
into reusable knowledge.
