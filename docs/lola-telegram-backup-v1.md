# LOLA local chat database and Telegram backup (experimental)

- Android's native SQLiteOpenHelper automatically creates lola_chats_v1.db.
- The separate Chats / Database panel is local-only and does not alter legacy chat, Hermes, or file-library behavior.
- Up to 100 chats, 2,000 messages total, 12,000 characters per saved message; chat context is bounded to recent turns.
- Snapshot v1 contains chat IDs, titles, roles and text, not imported file contents, provider settings, credentials from SecretStore, or GGUF models. Chat text itself may contain sensitive information.
- Envelope LOLABK01: 8-byte magic + 16-byte random salt + 12-byte random IV + AES-256-GCM ciphertext and 16-byte tag; header authenticated; PBKDF2-HMAC-SHA256, 600,000 iterations. Password is required again after restart; use a strong unique recovery password. There is no password reset.
- Max plaintext 8 MiB; no split backups yet. Restore adds absent conversations, skips identical conversations, rejects conflicts atomically. No automatic upload, retry, deletion, topic creation, or webhook registration.
- Revoke any previously disclosed token. Enter replacement token only on device; this prototype keeps it in memory, not in source or disk.
- Dedicated target: @Loladbbot and non-public group titled Myloladb. Send /lola_pair@Loladbbot yourself, then Discover. It checks unconfirmed updates without advancing offset; if no update or a webhook exists, enter known negative chat ID manually. Verify group and permissions.
- Explicit Back up to Myloladb and Confirm upload encrypt chat snapshot locally then submit one document. Unknown outcomes must be reconciled manually in Telegram before retry. Acknowledgment is not restore verification.
- Save a separate encrypted backup locally. On a new phone manually download the .lolabk document using Telegram, then select Restore downloaded backup and enter recovery password. Telegram bot API cannot fetch arbitrary group history. No upload is needed for restore.
- Official references: https://core.telegram.org/bots/api ; https://core.telegram.org/bots/faq ; https://developer.android.com/reference/android/database/sqlite/SQLiteOpenHelper ; https://developer.android.com/privacy-and-security/cryptography
- Current verification boundary: standalone JVM encryption checks; Robolectric database tests added but Android Gradle, runtime, live API, and combined APK must pass before release.
