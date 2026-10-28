package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class FreeLlmApiClientTest {
    private fun provider(
        url: String = "https://gateway.example.test",
        enabled: Boolean = true,
        format: String = "openai",
        model: String = "auto:fast"
    ) = Provider("free-gateway", "FreeLLMAPI", url, "secret", model, enabled, format)

    @Test fun validGatewayUsesExistingCompletionPath() {
        val p = provider()
        FreeLlmApiClient.validate(p)
        assertEquals("/v1/chat/completions", FreeLlmApiClient().endpointPath(p))
    }

    @Test fun disabledGatewayRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(enabled = false))
        }
    }

    @Test fun httpRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(url = "http://gateway.example.test"))
        }
    }

    @Test fun embeddedCredentialsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(url = "https://user:pass@gateway.example.test"))
        }
    }

    @Test fun versionedBaseUrlRejectedToAvoidDoubleV1() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(url = "https://gateway.example.test/v1"))
        }
    }

    @Test fun queryStringRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(url = "https://gateway.example.test/?key=secret"))
        }
    }

    @Test fun incompatibleFormatRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(format = "github"))
        }
    }

    @Test fun blankModelRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            FreeLlmApiClient.validate(provider(model = ""))
        }
    }
}
