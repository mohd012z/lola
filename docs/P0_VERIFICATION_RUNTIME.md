# LOLA P0 Verification Runtime

## Purpose

This document defines the evidence gate for P0 development. A code change is not GREEN because an agent says it is complete. GREEN requires a GitHub Actions run for the exact commit that executes the repository tests successfully.

## Runtime

The workflow `.github/workflows/p0-verification.yml` runs on pushes to `p0/**` branches and on pull requests targeting `main` when Python/test/workflow files change.

The runner:

1. checks out the exact commit SHA;
2. installs Python 3.12;
3. installs `requirements-test.txt`;
4. compiles every Python source file;
5. runs the complete pytest suite;
6. runs `tests/p0/test_*.py` when P0 tests exist;
7. records the tested SHA/ref in the workflow summary.

## Mandatory RED -> GREEN protocol

For every P0 behavior change:

1. Create the smallest test that specifies the new behavior.
2. Push the test before production implementation.
3. Inspect the Actions run for that exact SHA.
4. Confirm that the new test fails for the intended reason (RED).
5. Implement the minimum production change.
6. Push the implementation.
7. Inspect the Actions run for the new exact SHA.
8. Require compile + full pytest + P0 tests to pass (GREEN).
9. If RED, classify the failure, revise the hypothesis, repair, and rerun. Do not repeat an unchanged failed approach.
10. Only after fresh GREEN evidence may the P0 item be marked verified.

## Status vocabulary

- `RED`: required test/build gate failed.
- `YELLOW`: workflow did not execute, was cancelled, infrastructure failed, or evidence is incomplete.
- `GREEN`: exact commit completed all required gates successfully.
- `UNKNOWN`: no fresh execution evidence exists.

## P0 test location

New P0 tests belong under `tests/p0/` and use `test_*.py` filenames. The full repository pytest suite remains mandatory; P0 tests are not a substitute for regression testing.

## Safety and isolation

The verification workflow has `contents: read` only. It does not push fixes, merge branches, mutate repository content, or require provider/API secrets. External-AI integration tests must use fakes/mocks by default; live-provider tests belong in a separately gated workflow so ordinary P0 verification stays deterministic.

## P0 implementation order

1. Context Governor
2. Durable Task State
3. Task Graph Engine
4. Hybrid Intelligence Bus
5. Delegation Supervisor
6. Loop Governor
7. Checkpoint/Rollback
8. Verification Engine
9. External Intelligence Fabric
10. Contradiction/Falsification
11. Experience Compiler
12. Evidence Lab
13. Event/Hook Fabric
14. Hybrid Memory
15. Capability Evidence Store
16. Resource/Thermal Governor

Every item follows the same RED -> GREEN -> regression evidence loop.
