package com.msa.lola.engine

import java.net.SocketTimeoutException

/**
 * P43 — provider state machine (architecture §4). Replaces the boolean
 * `ProviderHealth.ready` that LIED: a provider that was merely *configured*
 * was reported `ready` before it had ever been reached or authenticated.
 *
 *   UNCONFIGURED ──config saved──► CONFIGURED ──connect ok──► REACHABLE
 *                                                        │  auth ok
 *              DISABLED ◄──user off──────────────────────┴──────► AUTHENTICATED
 *              MISCONFIGURED ◄──scheme/format invalid─────────────────► READY
 *              NETWORK_UNAVAILABLE ◄──no link────────────────────────────┤
 *              AUTH_FAILED ◄──401───────────────────────────────────────┤
 *              RATE_LIMITED ◄──429──────────────────────────────────────┘
 *              TIMEOUT / SERVER_ERROR ◄──transient── (any state)
 *
 * Invariants (architecture §4):
 *  - CONFIGURED ≠ REACHABLE ≠ AUTHENTICATED ≠ READY. "Configured" is never
 *    reported as ready.
 *  - Transient failures (TIMEOUT, SERVER_ERROR, RATE_LIMITED) DOWNGRADE from
 *    READY but keep the provider reachable; AUTH_FAILED and MISCONFIGURED
 *    clear reachability.
 *  - A provider becomes READY only after a real successful round-trip.
 */
enum class ProviderState {
    UNCONFIGURED,
    CONFIGURED,
    REACHABLE,
    AUTHENTICATED,
    READY,
    DISABLED,
    MISCONFIGURED,
    NETWORK_UNAVAILABLE,
    AUTH_FAILED,
    RATE_LIMITED,
    TIMEOUT,
    SERVER_ERROR;

    /** Only READY may serve a request. "Configured" is never ready. */
    val isReady: Boolean
        get() = this == READY

    /** A provider that has been reached at least once and not auth-failed. */
    val isReachable: Boolean
        get() = this == REACHABLE || this == AUTHENTICATED || this == READY

    /** Terminal-config states: nothing to probe until reconfigured. */
    val isTerminalConfig: Boolean
        get() = this == UNCONFIGURED || this == DISABLED || this == MISCONFIGURED

    /**
     * Attempt policy (architecture §4: "401 → no retry"). A provider is worth
     * attempting when it might succeed or recover:
     *   - excluded: UNCONFIGURED, DISABLED, MISCONFIGURED (terminal config),
     *     AUTH_FAILED (bad token — deterministic until reconfigured).
     *   - included: CONFIGURED (attempted on explicit cloud-fallback), REACHABLE,
     *     AUTHENTICATED, READY, and the TRANSIENT states (TIMEOUT, SERVER_ERROR,
     *     RATE_LIMITED, NETWORK_UNAVAILABLE) which may recover on the next call.
     */
    val isWorthAttempting: Boolean
        get() = this != UNCONFIGURED && this != DISABLED
            && this != MISCONFIGURED && this != AUTH_FAILED
}

/**
 * P43 — typed provider results (architecture §4). Replaces the router/provider
 * `check()`/`error()` crashes. Each failure has a KIND the router policy acts on:
 *   401 → no retry, state AUTH_FAILED · 429 → backoff, RATE_LIMITED ·
 *   timeout → fall back local if AUTO · offline → local · 500 → limited retry ·
 *   cancel → stop.
 */
sealed class ProviderFailure(message: String, val kind: FailureKind, cause: Throwable? = null) :
    RuntimeException("$kind: $message", cause) {
}

sealed class FailureKind {
    data object AuthenticationFailure : FailureKind()
    data object RateLimited : FailureKind()
    data object Timeout : FailureKind()
    data object NetworkUnavailable : FailureKind()
    data object ServerFailure : FailureKind()
    data object InvalidResponse : FailureKind()
    data object Cancelled : FailureKind()
    data object NoProvider : FailureKind()
}

class AuthenticationFailure(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.AuthenticationFailure, cause)
class RateLimited(msg: String, cause: Throwable? = null, val retryAfterMs: Long? = null) :
    ProviderFailure(msg, FailureKind.RateLimited, cause)
class Timeout(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.Timeout, cause)
class NetworkUnavailable(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.NetworkUnavailable, cause)
class ServerFailure(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.ServerFailure, cause)
class InvalidResponse(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.InvalidResponse, cause)
class Cancelled(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.Cancelled, cause)
class NoProviderAvailable(msg: String, cause: Throwable? = null) :
    ProviderFailure(msg, FailureKind.NoProvider, cause)

/**
 * P44 — a SENSITIVE prompt (per the §3.4 privacy classifier) whose local engines
 * are all unavailable. It is NOT a provider error — it is the controlled "all
 * local unavailable" outcome from §3.4: the prompt is kept local-preferred and,
 * with no local engine to serve it, is a clear reason (not a silent cloud upload
 * and not a raw crash). The UI can show WHY (the matched rule ids) and offer
 * [Use local once] / [Send to cloud] / [Retry].
 */
class LocalPreferred(reasons: List<String>) :
    RuntimeException("Local-preferred prompt, all local engines unavailable. Reason(s): " + reasons.joinToString(", "))

/**
 * P43 — map an arbitrary transport/parse failure to a typed [ProviderFailure].
 * HTTP codes are surfaced in the message by the provider (see
 * OpenAiCompatibleProvider); here we classify by exception shape. A 401/403 with
 * a readable code string is an auth failure; a SocketTimeout is a Timeout;
 * an UnknownHost/Connect/Interrupt is NetworkUnavailable; else ServerFailure.
 */
fun classifyProviderFailure(cause: Throwable): ProviderFailure {
    val msg = cause.message.orEmpty()
    return when {
        "401" in msg || "403" in msg -> AuthenticationFailure("provider auth failed (${cause.javaClass.simpleName})", cause)
        "429" in msg -> RateLimited("provider rate limited", cause)
        cause is SocketTimeoutException -> Timeout("provider request timed out", cause)
        cause is java.net.ConnectException || cause is java.net.UnknownHostException ->
            NetworkUnavailable("provider unreachable (${cause.javaClass.simpleName})", cause)
        else -> ServerFailure("provider error (${cause.javaClass.simpleName})", cause)
    }
}

/**
 * P43 — the state a failure transitions a provider TO. Transient failures
 * (TIMEOUT, SERVER_ERROR, RATE_LIMITED) keep reachability; AUTH_FAILED and
 * MISCONFIGURED clear it. A provider that never reached READY downgrades only
 * to the failure state; one that was READY downgrades from READY (kept
 * reachable for the transient cases).
 */
fun nextStateFor(providerId: String, from: ProviderState, kind: FailureKind): ProviderState =
    when (kind) {
        FailureKind.AuthenticationFailure -> ProviderState.AUTH_FAILED
        FailureKind.RateLimited -> ProviderState.RATE_LIMITED
        FailureKind.Timeout -> ProviderState.TIMEOUT
        FailureKind.NetworkUnavailable -> ProviderState.NETWORK_UNAVAILABLE
        FailureKind.ServerFailure -> ProviderState.SERVER_ERROR
        FailureKind.InvalidResponse -> ProviderState.MISCONFIGURED
        FailureKind.Cancelled -> from
        FailureKind.NoProvider -> ProviderState.UNCONFIGURED
    }