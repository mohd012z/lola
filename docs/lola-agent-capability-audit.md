# Agent capability audit and execution guard

Baseline: 19026fbd9e94ebee9f5d012b0dae0e430fccee08. Source audit of native Android (com.msa.lola); Python research modules are not assumed to execute in the APK.

| Capability | Native evidence / limitation |
|---|---|
| LLM and prompts | GGUF/JNI engine, provider router, role prompts; no model training claim |
| Planning | BrainPlanner/BrainOrchestrator exist; actual live tool loop uses BrainToolAgent |
| Tools | ToolCallAgent, ToolRegistry, local_answer, recall, optional learning/skill tools; no arbitrary shell or business connectors |
| APIs | Configured AI provider adapters and manual Telegram backup; live credentials/restore not verified |
| RAG | OfflineFileLibrary keyword evidence, OCR import; no native vector retrieval proven |
| Memory | ConversationMemory, SQLite history, skill store; not one unified durable agent memory |
| Workflow | Bounded rounds, tool result feedback; no durable task resume or approval ledger |
| Multi-agent | Twelve local advisory roles, no autonomous collaboration proven |
| Framework/programming | Custom Kotlin/C++ runtime, Python research modules |
| Databases | SQLite; no verified native NoSQL/vector database |
| Security | Keystore, encryption, local routing; cloud opt-in, per-tool approval and prompt-injection controls need further work |
| Evaluation | Source and host tests; full Gradle/device/CI blocked |
| Human review | Explicit request and backup confirmation; no general per-tool approval gate |
| Applications | Coding/document/research assistance, not automatic external business actions |

Root cause: existing ToolCallAgent checks cancellation at round boundaries but not after provider return, after a progress callback, or between tool executions. Round count alone did not bound tool calls. Model-supplied call IDs were not checked for repeats. The local_answer handler used Cancellation.NONE instead of the parent token.

Changes: per-run admission guard caps accepted tool calls at 16, IDs at 128 characters and arguments at 8192 characters; reject duplicate/blank IDs or invalid/oversize batches before handlers. Duplicate ID protection is scoped to one run, not durable idempotency or duplicate actions with fresh IDs. Cancellation checks before and after provider generation and between tool invocations; actual attempted call trace only. Propagate request cancellation to local_answer. Already-running handlers may still finish; cancellation cannot undo side effects. Existing optional skill write tools still require a separate explicit authorization design.

Executed: standalone JVM guard 10/10; exact tested source hashes verified. Four Android JUnit integration cases added but not executed via Gradle. No paid usage, no live provider calls, no merge or deployment. The uploaded Hermes script is an independent metadata editor and was syntax parsed without execution/modification.

Next priority: explicit per-request cloud consent and per-tool permission/approval policy, durable task journal, verified FTS/RAG, deterministic multi-role workflow with independent evidence checks, evaluation corpus, then APK/device verification.
