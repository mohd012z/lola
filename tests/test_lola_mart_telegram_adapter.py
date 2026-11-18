"""Offline MART handoff tests; no Bot API calls or secrets."""
import unittest
from lola_mart_telegram_adapter import TelegramHandoff, normalize_mart_handoff


class MartHandoffTests(unittest.TestCase):
    def make(self, **changes):
        args = dict(bot_username="@mart_aigenticbot", user_id=42, chat_id=42,
                    text="Research XAUUSD", update_id=123)
        args.update(changes)
        return TelegramHandoff(**args)

    def test_disabled_by_default(self):
        with self.assertRaises(PermissionError):
            normalize_mart_handoff(self.make(), allowed_users=frozenset({42}))

    def test_authorized_advisory_only(self):
        env = normalize_mart_handoff(self.make(), allowed_users=frozenset({42}), enabled=True)
        self.assertEqual(env.provenance["transport"], "telegram")
        self.assertEqual(env.provenance["trust_class"], "TOKEN_BOUND")
        self.assertEqual(env.provenance["authority"], "ADVISORY")
        self.assertFalse(env.payload["requires_execution"])
        self.assertFalse(env.direct)

    def test_other_bot_rejected(self):
        with self.assertRaises(PermissionError):
            normalize_mart_handoff(self.make(bot_username="otherbot"), allowed_users=frozenset({42}), enabled=True)

    def test_unknown_user_rejected(self):
        with self.assertRaises(PermissionError):
            normalize_mart_handoff(self.make(user_id=43), allowed_users=frozenset({42}), enabled=True)

    def test_bad_message_rejected(self):
        for text in ("", " " * 5, "a" * 4097):
            with self.subTest(size=len(text)), self.assertRaises(ValueError):
                normalize_mart_handoff(self.make(text=text), allowed_users=frozenset({42}), enabled=True)

    def test_invalid_update_rejected(self):
        with self.assertRaises(ValueError):
            normalize_mart_handoff(self.make(update_id=-1), allowed_users=frozenset({42}), enabled=True)


if __name__ == "__main__":
    unittest.main()
