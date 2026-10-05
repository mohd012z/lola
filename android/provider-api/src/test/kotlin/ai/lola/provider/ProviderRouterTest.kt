package ai.lola.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderRouterTest {
    private val local = ProviderDescriptor("local.gguf", ProviderKind.LOCAL, healthy = true, capable = true)
    private val external = ProviderDescriptor("openai", ProviderKind.EXTERNAL, healthy = true, capable = true)

    @Test
    fun autoPrefersHealthyCapableLocalProvider() {
        val decision = ProviderRouter().route(
            RoutingRequest(RoutingMode.AUTO, networkAvailable = true, externalEnabled = true),
            listOf(external, local),
        )
        assertEquals("local.gguf", decision.providerId)
        assertFalse(decision.external)
    }

    @Test
    fun localOnlyNeverRoutesExternally() {
        val decision = ProviderRouter().route(
            RoutingRequest(RoutingMode.LOCAL_ONLY, networkAvailable = true, externalEnabled = true),
            listOf(external, local.copy(healthy = false)),
        )
        assertEquals(RouteOutcome.UNAVAILABLE, decision.outcome)
        assertFalse(decision.external)
    }

    @Test
    fun offlineNeverRoutesExternally() {
        val decision = ProviderRouter().route(
            RoutingRequest(RoutingMode.AUTO, networkAvailable = false, externalEnabled = true),
            listOf(external, local.copy(healthy = false)),
        )
        assertEquals(RouteOutcome.UNAVAILABLE, decision.outcome)
        assertFalse(decision.external)
    }

    @Test
    fun autoEscalatesOnlyWhenExternalUseIsEnabled() {
        val disabled = ProviderRouter().route(
            RoutingRequest(RoutingMode.AUTO, networkAvailable = true, externalEnabled = false),
            listOf(external, local.copy(capable = false)),
        )
        assertEquals(RouteOutcome.UNAVAILABLE, disabled.outcome)

        val enabled = ProviderRouter().route(
            RoutingRequest(RoutingMode.AUTO, networkAvailable = true, externalEnabled = true),
            listOf(external, local.copy(capable = false)),
        )
        assertEquals("openai", enabled.providerId)
        assertEquals(RouteOutcome.SELECTED, enabled.outcome)
    }

    @Test
    fun metadataContainsNoCredentialField() {
        val names = ProviderDescriptor::class.java.declaredFields.map { it.name.lowercase() }
        assertFalse(names.any { it.contains("key") || it.contains("token") || it.contains("secret") || it.contains("credential") })
    }
}
