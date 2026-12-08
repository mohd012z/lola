# Marketplace registration checkpoint

Offline, mock-first checkpoint, not an Exchange integration or live registration client.
Run `cd marketplace && python -m unittest -v test_registration_journal`.
The existing manifest validator must be applied before prepare. This journal deduplicates the same canonical JSON batch, not semantically equivalent agent sets. A crash or uncertain POST remains locked for manual reconciliation; no automatic reset, retry, token storage, or network transport. The trusted transport must enforce TLS and disable redirects and retries. Signed destination binding remains an upstream blocker. Do not enable paid execution. Local regression: 13 tests passed. Android and live Exchange are unverified.
