# LOLA AI Engineering Master Plan (v1)

Status: PROPOSED architecture and audit baseline. Source existence is not runtime proof.

## Evidence baseline (2026-10-08)
- README currently leads with security-scanner functionality; preserve it while clarifying LOLA's AI scope.
- docs/AURA_SEED.md defines Kernel_AI as semantic authority, AURA-SEED as bounded provider orchestration, Episode as durable state, KSB as state deltas, and LKS as validated reusable knowledge.
- lola_aura_seed.py implements ExecutionCapsule, CapabilityProvider, JobTicket, StateDelta and state transitions.
- docs/AURA_MNN_DEVICE_BENCHMARK.md explicitly distinguishes CI mocks from actual device inference.
- Not verified: end-to-end cognition, durable memory, actual mobile model execution, complete agent workflow, production reliability.

## Architecture invariants
1. Kernel_AI owns WHAT/WHY; AURA owns HOW/WHERE. Providers never confer authority.
2. ExecutionCapsule carries immutable constraints, permissions, quality floors and budgets.
3. Episode is resumable; KSB transports meaningful state deltas; LKS accepts validated, provenance-bearing knowledge only.
4. All remote execution requires explicit permission; offline mode must fail closed rather than silently upload data.
5. Outputs require evidence validation before promotion; CI mocks must be labeled and never counted as hardware proof.
6. Keep scanner/security features intact. Add capabilities through existing contracts, not competing orchestrators.

## Engineering tracks and acceptance gates
| Track | Deliverable | Evidence required |
|---|---|---|
| E0 Baseline | component inventory, dependency map, ownership matrix | source links, commit SHA, tests |
| E1 Programming/data | typed Python, packaging, SQL, NumPy/Pandas interfaces | unit tests, schema checks |
| E2 Math/ML | reproducible model evaluation and feature pipeline | held-out metrics, leakage checks |
| E3 Deep learning/LLM | tokenizer/model adapter and deterministic test harness | model hashes, latency, output validation |
| E4 Embeddings/RAG | ingestion, chunking, retrieval, citations | retrieval recall, grounding tests |
| E5 Memory | working/episodic/semantic memory with provenance | persistence, conflict, expiry tests |
| E6 Cognition | bounded planning, tool policy, delegation | scenario success and adversarial tests |
| E7 Multimodal | OCR, speech, image/video adapters | quality tests per modality |
| E8 Hybrid runtime | LOCAL/LAN/REMOTE router with device budgets | real device telemetry, privacy gates |
| E9 Compression | quantization, KV-cache, batching, adaptive scheduling | before/after RAM, tokens/s, energy, quality |
| E10 Security | prompt-injection, sandbox, secrets, supply-chain controls | negative tests and threat model |
| E11 MLOps | GitHub CI, release, rollback, observability | green checks, signed artifacts, smoke tests |

## Phase sequencing
P0: inventory existing code and tests, collect real baseline, identify overlapping implementations.
P1: single verified text request through Kernel_AI -> Episode -> KSB -> AURA -> provider -> evidence gate.
P2: add provenance-aware retrieval and durable memory, including recovery and contradiction handling.
P3: add bounded subagents with explicit permission and tool-result validation.
P4: integrate OCR/audio/image adapters, each behind capability gates.
P5: optimize Android with device detection, thermal-aware throttling, model selection, and opt-in remote fallback.
P6: expand to production observability, security hardening and release qualification.

## Audit classification
IMPLEMENTED: demonstrated in source and unit tests.
PARTIAL: some integration present, end-to-end proof missing.
MISSING: no relevant implementation found after full tree review.
FAILING: reproduced failure with logs.
UNVERIFIED: insufficient evidence; never equate with missing.

## Definition of done per track
- Explicit requirement and ownership boundary.
- Unit, integration, regression, and negative tests.
- Recorded source commit and reproducible command.
- Measured performance on declared hardware, when applicable.
- Security/privacy and rollback review.
- CI green; real-device qualification separate from mocked CI.

## Next audit checklist
- Enumerate repository tree, workflows, active PRs and branch divergence.
- Inspect Kernel_AI, Episode, KSB, LKS, MINIMA, AURA and Android modules and their tests.
- Produce evidence-backed capability matrix and dependency graph.
- Run smoke tests on exact commit; collect failures before changing runtime code.
- Implement smallest vertical slice, then benchmark and recheck.

## Learning curriculum mapping
Original phases 1-11: Python, data, SQL, mathematics, ML, deep learning, NLP, LLMs, prompting, APIs and embeddings.
Extensions 12-20: RAG, memory, agents, multimodal, compression, hybrid runtime, safety/evaluation, MLOps and autonomous improvement.
Learning modules are engineering competencies, not proof of implemented LOLA features.
