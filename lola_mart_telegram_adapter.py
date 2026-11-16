"""Offline-first, mockable inbound adapter for @mart_aigenticbot.

Does not register a webhook, send Telegram messages or execute agent tools.
The MART service owns the Telegram bot token and validates webhook secrets.
LOLA receives only an authenticated, explicitly enabled handoff.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Mapping

from lola_interaction_gateway import (
    ActorIdentity, SessionTable, TrustClass, normalize_user_input,
    interaction_gate,
)
from lola_sovereign_runtime import CapabilityEnvelope

BOT_USERNAME = "mart_aigenticbot"
MAX_TEXT = 4096


@dataclass(frozen=True)
class TelegramHandoff:
    bot_username: str
    user_id: int
    chat_id: int
    text: str
    update_id: int


def normalize_mart_handoff(
    handoff: TelegramHandoff,
    *,
    allowed_users: frozenset[int],
    enabled: bool = False,
):
    """Return a provenance-bearing, advisory-only envelope or reject.

    Authentication of MART-to-LOLA transport is REQUIRED upstream. Never call
    this with unverified HTTP input; allowlist is an additional defense.
    """
    if not enabled:
        raise PermissionError("MART integration disabled")
    if handoff.bot_username.lstrip("@").casefold() != BOT_USERNAME:
        raise PermissionError("Unexpected Telegram bot")
    if type(handoff.user_id) is not int or handoff.user_id <= 0 or handoff.user_id not in allowed_users:
        raise PermissionError("Telegram user not allowlisted")
    if type(handoff.chat_id) is not int or handoff.chat_id == 0:
        raise ValueError("Invalid chat id")
    if type(handoff.update_id) is not int or handoff.update_id < 0:
        raise ValueError("Invalid update id")
    if not isinstance(handoff.text, str) or not 0 < len(handoff.text.strip()) <= MAX_TEXT:
        raise ValueError("Invalid message length")
    actor = ActorIdentity(f"tg:{handoff.user_id}", TrustClass.TOKEN_BOUND, frozenset())
    session_id = SessionTable().open_session(actor.actor_id, "telegram")
    envelope = normalize_user_input(
        "telegram", handoff.text, actor, session_id=session_id,
        kind="query", capability="chat", requires_execution=False,
    )
    verdict = interaction_gate(
        envelope,
        actors={actor.actor_id: actor},
        availability=CapabilityEnvelope(local=("chat",), remote=(), network_available=False),
    )
    if verdict.denied_reasons or verdict.execution_authority:
        raise PermissionError("Telegram handoff denied")
    return envelope
