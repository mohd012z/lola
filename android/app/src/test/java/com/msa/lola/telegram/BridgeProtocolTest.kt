package com.msa.lola.telegram

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class BridgeProtocolTest {
    @Test fun acceptsSecureEndpointOnly() {
        assertEquals("wss://example.com/device", BridgeProtocol.validateEndpoint("wss://example.com/device"))
        for (url in listOf("ws://example.com/device", "https://example.com/device",
            "wss://user:secret@example.com/device", "wss://example.com/device?token=secret")) {
            assertTrue(runCatching { BridgeProtocol.validateEndpoint(url) }.isFailure)
        }
    }

    @Test fun parsesOnlyVersionedInferenceRequests() {
        val valid = JSONObject().put("v", 1).put("type", "inference.request")
            .put("job_id", "job-1").put("prompt", " Hello ")
        assertEquals(RemoteJob("job-1", "Hello"), BridgeProtocol.parse(valid.toString()))
        assertTrue(runCatching { BridgeProtocol.parse(valid.put("type", "execute.shell").toString()) }.isFailure)
        assertTrue(runCatching { BridgeProtocol.parse(valid.put("type", "inference.request").put("job_id", "../file").toString()) }.isFailure)
        assertTrue(runCatching { BridgeProtocol.parse(valid.put("job_id", "job-1").put("prompt", " ").toString()) }.isFailure)
        assertTrue(runCatching { BridgeProtocol.parse(valid.put("prompt", "x".repeat(8001)).toString()) }.isFailure)
    }

    @Test fun resultIsLocalAndBounded() {
        val result = JSONObject(BridgeProtocol.result("job-1", "ok", "x".repeat(17000)))
        assertEquals("local-gguf", result.getString("provider"))
        assertEquals("job-1", result.getString("job_id"))
        assertEquals(16000, result.getString("text").length)
    }
}
