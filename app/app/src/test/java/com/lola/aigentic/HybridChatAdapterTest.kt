package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class HybridChatAdapterTest {
    private class FakeClient(private val response: String) : ChatClient() {
        var calls = 0
        override fun complete(p: Provider, messages: List<ChatMessage>): String {
            calls++
            return response
        }
    }
    private fun p(id: String, enabled: Boolean = true) =
        Provider(id, id, "https://example.test", "key", "auto:fast", enabled)

    @Test fun gatewayDispatchUsesGatewayClient() {
        val standard = FakeClient("standard")
        val gateway = FakeClient("gateway")
        val adapter = HybridChatAdapter(standard, gateway)
        assertEquals("gateway", adapter.complete(p("freellmapi-primary"), listOf(ChatMessage("user", "hi"))))
        assertEquals(1, gateway.calls)
        assertEquals(0, standard.calls)
    }
    @Test fun standardProviderUsesExistingClient() {
        val standard = FakeClient("standard")
        val gateway = FakeClient("gateway")
        val adapter = HybridChatAdapter(standard, gateway)
        assertEquals("standard", adapter.complete(p("regular"), emptyList()))
        assertEquals(0, gateway.calls)
    }
    @Test fun disabledGatewayCannotDispatch() {
        val gateway = FakeClient("gateway")
        val adapter = HybridChatAdapter(FakeClient("standard"), gateway)
        assertThrows(IllegalStateException::class.java) {
            adapter.complete(p("freellmapi-primary", false), emptyList())
        }
        assertEquals(0, gateway.calls)
    }
    @Test fun localOnlyNeverCallsCloud() {
        val gateway = FakeClient("gateway")
        val adapter = HybridChatAdapter(FakeClient("standard"), gateway, { "local" })
        adapter.localOnly = true
        assertEquals("local", adapter.complete(p("freellmapi-primary"), emptyList()))
        assertEquals(0, gateway.calls)
    }
    @Test fun offlineWithoutEngineFailsClosed() {
        val adapter = HybridChatAdapter(FakeClient("standard"))
        adapter.mode = HybridInferencePolicy.Mode.OFFLINE
        assertThrows(IllegalStateException::class.java) {
            adapter.complete(p("regular"), emptyList())
        }
    }
    @Test fun noCloudConsentBlocksGateway() {
        val gateway = FakeClient("gateway")
        val adapter = HybridChatAdapter(FakeClient("standard"), gateway)
        adapter.cloudConsent = false
        assertThrows(IllegalStateException::class.java) {
            adapter.complete(p("freellmapi-primary"), emptyList())
        }
        assertEquals(0, gateway.calls)
    }
}
