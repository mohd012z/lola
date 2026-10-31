package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderRoutingPolicyTest {
    private fun provider(id: String, enabled: Boolean) = Provider(
        id = id,
        name = id,
        baseUrl = "https://api.openai.com",
        apiKey = "test-placeholder-not-a-real-key",
        model = "gpt-4o-mini",
        enabled = enabled,
    )

    @Test
    fun `disabled bound provider never generates even with other provider enabled`() {
        val all = listOf(provider("openai", false), provider("local", true))
        assertNull(ProviderRoutingPolicy.resolve(all, "openai"))
    }

    @Test
    fun `removed bound provider never leaks prompt to another provider`() {
        assertNull(ProviderRoutingPolicy.resolve(listOf(provider("local", true)), "missing"))
    }

    @Test
    fun `enabled bound provider is selected exactly`() {
        val all = listOf(provider("other", true), provider("openai", true))
        assertEquals("openai", ProviderRoutingPolicy.resolve(all, "openai")?.id)
    }

    @Test
    fun `unbound session follows active enabled provider`() {
        val all = listOf(provider("disabled", false), provider("active", true))
        assertEquals("active", ProviderRoutingPolicy.resolve(all, null)?.id)
        assertEquals("active", ProviderRoutingPolicy.resolve(all, " ")?.id)
    }

    @Test
    fun `no providers enabled cannot cause an api request`() {
        val all = listOf(provider("openai", false), provider("github", false))
        assertNull(ProviderRoutingPolicy.resolve(all, "openai"))
        assertNull(ProviderRoutingPolicy.resolve(all, null))
    }

    @Test
    fun `empty provider list returns no provider`() {
        assertNull(ProviderRoutingPolicy.resolve(emptyList(), null))
        assertNull(ProviderRoutingPolicy.resolve(emptyList(), "openai"))
    }
}
