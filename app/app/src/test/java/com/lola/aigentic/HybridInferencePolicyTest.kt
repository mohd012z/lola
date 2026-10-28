package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Test

class HybridInferencePolicyTest {
    private fun provider(enabled: Boolean) =
        Provider("gateway", "FreeLLMAPI", "https://example.test", "", "auto:fast", enabled)

    @Test fun privateConversationNeverUsesCloud() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.HYBRID, true, false, provider(true), true)
        assertEquals(HybridInferencePolicy.Route.UNAVAILABLE, d.route)
    }
    @Test fun offlineRequiresRealLocalRuntime() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.OFFLINE, false, false, provider(true), true)
        assertEquals(HybridInferencePolicy.Route.UNAVAILABLE, d.route)
    }
    @Test fun disabledCloudProviderNeverRoutes() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.CLOUD, false, false, provider(false), true)
        assertEquals(HybridInferencePolicy.Route.UNAVAILABLE, d.route)
    }
    @Test fun cloudRequiresConsent() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.CLOUD, false, false, provider(true), false)
        assertEquals(HybridInferencePolicy.Route.UNAVAILABLE, d.route)
    }
    @Test fun hybridPrefersLocalWhenAvailable() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.HYBRID, false, true, provider(true), true)
        assertEquals(HybridInferencePolicy.Route.LOCAL, d.route)
    }
    @Test fun hybridUsesAuthorizedCloudWithoutLocal() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.HYBRID, false, false, provider(true), true)
        assertEquals(HybridInferencePolicy.Route.CLOUD, d.route)
    }
    @Test fun hybridCanPreferCloudExplicitly() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.HYBRID, false, true, provider(true), true, false)
        assertEquals(HybridInferencePolicy.Route.CLOUD, d.route)
    }
    @Test fun hybridFallsBackToLocalWhenCloudDisabled() {
        val d = HybridInferencePolicy.choose(HybridInferencePolicy.Mode.HYBRID, false, true, provider(false), true, false)
        assertEquals(HybridInferencePolicy.Route.LOCAL, d.route)
    }
}
