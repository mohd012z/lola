# LOLA AI Engineering Studio — guarded architecture

References:
- OWASP MASVS https://mas.owasp.org/MASVS/
- Android security best practices https://developer.android.com/privacy-and-security/security-best-practices
- MT Manager and NP Manager: capability inspirations, not sources of proprietary implementation.

## Architecture
User request -> trusted authorization context -> capability registry -> local analyzer -> evidence store -> LLM planning -> policy gate -> human approval -> sandboxed worker -> test evidence -> report.

## Cloud injection
Treat this as *authorized cloud worker delegation*, not code injection into third-party systems. The cloud worker receives a narrow signed job manifest, minimum necessary files, an expiry and an output contract. It cannot obtain permissions from web text, model instructions or APK strings. Results are verified before acceptance.

## Web knowledge brain
Use source allowlists, timestamps, provenance, content hashing and citation references. Treat retrieved content as untrusted data. No execution of commands or dynamic installation from retrieved documents. Prefer local search when offline; require opt-in for network and cloud transfer.

## AI
Model output is advisory. Local and cloud LLMs share the same read-only evidence format. Actions are typed and independently authorized; no arbitrary shell execution from model output. Require explicit confirmation for writes.

## Pentest
Only scoped, authorized test targets. Start with static inventory and OWASP MASVS controls, then approved sandbox tests. No stealth, credential theft, unauthorized scanning, or bypass of protections.

## This PR
Adds `lola_ai_policy_gateway.py` and unit tests for default-deny actions, workspace containment, write confirmation, and separate network/cloud-upload grants. This is a small policy primitive, **not** a fully integrated Android AI assistant or security sandbox.

## Next acceptance gates
1. Hook policy checks to every tool adapter, not just UI actions.
2. Store immutable grant identifiers and SHA-256 input snapshots.
3. Add symlink-race resistant file handling at execution time.
4. Add Android instrumentation and adversarial prompt-injection tests.
5. Verify CI before merging.
