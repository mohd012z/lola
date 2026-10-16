package com.msa.lola.engine

import org.junit.Assert.*
import org.junit.Test

class ProviderRecoveryPolicyTest {
    @Test fun rateLimitedProviderWaitsUntilCooldownExpires() {
        var now = 1_000L
        val p = ProviderRecoveryPolicy(nowMs = { now }, rateLimitMs = 60_000L)
        p.failure("cloud", FailureKind.RateLimited)
        assertFalse(p.canAttempt("cloud"))
        assertEquals(60_000L, p.cooldownRemainingMs("cloud"))
        now += 59_999L
        assertFalse(p.canAttempt("cloud"))
        now += 1L
        assertTrue(p.canAttempt("cloud"))
    }

    @Test fun transientErrorsBackOffAndSuccessResets() {
        var now = 0L
        val p = ProviderRecoveryPolicy(nowMs = { now }, transientBaseMs = 1_000L)
        p.failure("cloud", FailureKind.Timeout)
        assertEquals(1_000L, p.cooldownRemainingMs("cloud"))
        now = 1_000L
        p.failure("cloud", FailureKind.ServerFailure)
        assertEquals(2_000L, p.cooldownRemainingMs("cloud"))
        p.success("cloud")
        assertTrue(p.canAttempt("cloud"))
        assertEquals(0L, p.cooldownRemainingMs("cloud"))
    }

    @Test fun authenticationDoesNotAutoRetryUntilReconfigured() {
        val p = ProviderRecoveryPolicy()
        p.failure("cloud", FailureKind.AuthenticationFailure)
        assertFalse(p.canAttempt("cloud"))
        assertEquals(Long.MAX_VALUE, p.cooldownRemainingMs("cloud"))
        p.reset()
        assertTrue(p.canAttempt("cloud"))
    }

    @Test fun cancellingDoesNotTriggerCooldown() {
        val p = ProviderRecoveryPolicy()
        p.failure("cloud", FailureKind.Cancelled)
        assertTrue(p.canAttempt("cloud"))
    }

    @Test fun serverRetryAfterOverridesDefaultButIsBounded() {
        var now = 1_000L
        val p = ProviderRecoveryPolicy(nowMs = { now }, rateLimitMs = 60_000L)
        p.failure("cloud", FailureKind.RateLimited, retryAfterMs = 3_000L)
        assertEquals(3_000L, p.cooldownRemainingMs("cloud"))
        now += 3_000L
        assertTrue(p.canAttempt("cloud"))
    }
}
