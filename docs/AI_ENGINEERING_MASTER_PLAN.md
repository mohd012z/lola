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

## Hybrid Engineering + Data Science extension (v2, proposed)
### Existing integration candidates (source search, not execution proof)
- lola_agent_roles.py, lola_agent_routing.py, lola_agent_episode.py and lola_agent_consolidation.py indicate agent scaffolding.
- lola_delta_memory.py, lola_agent_memory_refresh.py and lola_stale_memory_detector.py indicate memory-related modules.
- Default-branch code search returned no pandas or duckdb matches; absence from search is not proof of missing dependencies.

### Hybrid execution strategy
- Deterministic: SQL, statistics, parsing, schema checks and numeric computation must run in bounded deterministic tools.
- Statistical/ML: use classical algorithms for prediction, classification, anomaly detection and calibration when justified by data.
- LLM: interpret intent, plan bounded operations, generate explanations and cite validated results; never be the source of numeric truth.
- Multimodal: OCR/audio/image/video adapters must expose typed outputs, provenance and confidence/quality metadata.
- Execution locations: local Android first when qualified; LAN only when available and authorized; remote cloud only after explicit network/data permission.
- Routing objective: satisfy privacy, permission, compatibility, quality and resource constraints before minimizing latency, cost and energy. No route may bypass authority checks.

### LDSE: LOLA Data Science Engine (logical subsystem)
Keep Kernel_AI semantic authority and AURA execution authority. LDSE is a capability provider, not a second orchestrator.
1. Ingestion: CSV/JSON/Excel/SQL/Parquet; enforce source identity, byte size, file type and schema.
2. Quality: nulls, duplicates, impossible values, outliers, drift, leakage, unit/timezone errors.
3. Transform: versioned SQL/dataframes, joins with cardinality checks, deterministic features.
4. Analyze: descriptive stats, uncertainty, confidence intervals, hypothesis testing with assumptions recorded.
5. Learn: sklearn-compatible baselines, train/validation/test splits, temporal/group leakage safeguards, calibrated metrics.
6. Explain: charts and narratives generated from immutable computed outputs; include data lineage and calculation provenance.
7. Persist: versioned artifacts, hashes, experiment metadata, TTL, access control and privacy rules.

### Data Science acceptance tests
- Known fixture with exact expected aggregations and missing-value handling.
- Join-cardinality mismatch must fail with diagnostic evidence.
- Training must never see held-out target data; time-series split respects chronology.
- Every prediction records model version, dataset version, input schema and confidence/calibration status.
- Chart numbers must match underlying query results.
- Re-run on identical inputs/seed yields equivalent results within documented tolerances.
- Poisoned source text cannot override tool permissions or write into trusted memory.

### Failure modes and mitigations
- Hallucinated computations -> deterministic calculation and independent validation.
- Data leakage -> split-first pipeline and feature lineage.
- Statistical overconfidence -> uncertainty intervals and assumption checks.
- Context contamination -> source trust levels, provenance, expiry and contradiction handling.
- Agent loops -> bounded budgets, idempotency, cancellation and checkpointing.
- Mobile heat/RAM spikes -> admission control, device probes, throttling and cancellation.
- Silent remote upload -> explicit opt-in, sensitive-data policy and audit record.
- Benchmark gaming -> distinguish mock CI from device proof; retain failed runs.

### Delivery slices
H0: inventory existing agent/memory/data modules, dependency versions and test coverage.
H1: introduce typed DataTask/DataArtifact contracts and deterministic CSV/JSON statistical fixture.
H2: add schema validation, lineage, SQL/dataframe adapters and isolated execution.
H3: implement reproducible ML evaluation with leakage tests.
H4: wire LDSE through existing ExecutionCapsule and AURA provider contracts.
H5: add source-backed RAG/memory retrieval and prompt-injection regression tests.
H6: qualify hybrid routing on real Android/LAN/cloud hardware with privacy and thermal evidence.
H7: expose benchmark dashboard and gated CI release.
Do not merge or claim performance improvement until required tests and checks pass.
