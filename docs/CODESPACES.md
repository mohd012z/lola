# LOLA — Codespaces from a phone

This is a lightweight GitHub Codespaces development environment for Python code and review. It does not run a Coder.com server, install an Android emulator, download large GGUF models, or configure commercial AI APIs. The existing Android APK and Python CI workflows are unchanged.

## Start on a phone

1. Sign in to [LOLA on GitHub](https://github.com/mohd012z/lola), use the browser's desktop-site view if necessary, and open **Code → Codespaces**.
2. Select the branch `feat/mobile-codespaces-ci-20261019` while this PR is unmerged (after approval and merge, select `main`).
3. Create a Codespace with the smallest available 2-core machine to preserve compute allowance.
4. Wait until the Python image has been created and `requirements-test.txt` has been installed. Keep your changes on a `feat/` or `fix/` branch, not `main`.
5. Use the terminal to check your code, push, and open a pull request.

## Smoke checks

```bash
python --version
python -m compileall -q lola_*.py tests
python -m pytest -q tests/test_conversation_runtime_contract.py tests/test_lola_tool_registry.py
```

The Python smoke tests do not prove Android runtime correctness. For APKs, use the existing **Actions → Android APK** or **Android APK build** workflows with their supported event triggers; use artifacts from a successful run. Android SDK, NDK, emulator and device checks remain on GitHub Actions, not the inexpensive Codespace.

The path-filtered **Codespaces configuration check** validates JSON, tool versions and dependencies for configuration PRs. It does not run or build a Codespace; verify boot separately by opening one.

## Save usage and protect secrets

- Stop idle Codespaces at [github.com/codespaces](https://github.com/codespaces), and monitor [billing and usage](https://github.com/settings/billing/summary). Included allowances depend on account plan and settings.
- A private repo's Actions runs may consume included CI minutes.
- Never commit API keys, `.env` files, personal data or model weights. Use GitHub secrets as appropriate.
- Do not merge this PR until the new check passes and a real Codespace boots successfully.

## Offline verification and zero-step GitHub Actions failures

Run these tests from the repository root in any Python 3.11+ terminal, including a Codespace, without downloading the Android SDK or a GGUF model:

```bash
python3 .devcontainer/verify.py
python3 -m unittest discover -s .devcontainer -p 'test_verify.py' -v
```

The tests verify configuration safety and contract consistency only. The container's actual image download, startup and extension loading must be observed in a real Codespace.

**If a GitHub Actions job fails immediately with zero recorded steps**, its Python test body has not executed. This is not a test assertion failure: open the GitHub Actions run, inspect its top-of-page failure annotations, check account Actions usage and budgets, and contact GitHub Support if the runner is still blocked. In particular, private repositories use account-provided GitHub-hosted runner allowances; repo-file changes cannot remove an account-level budget restriction. Do not make the repository public, put credentials into YAML, disable required checks, or claim CI is green to bypass the blockage.

This guide provides an alternate local verification path while the runner is blocked; it does not turn a failed GitHub status check into a passing status check.
