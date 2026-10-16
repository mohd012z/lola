package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ToolRegistry dispatch (pure JVM, no network). Deterministic built-ins: the
 * clock is injected for `now`.
 */
class ToolRegistryTest {

    @Test fun `dispatches a known tool to its handler with parsed args`() {
        val reg = ToolRegistry.builtIns(epochSeconds = 1_700_000_000L)
        val r = reg.execute("multiply", """{"a":27,"b":43}""")
        assertTrue(r.ok)
        assertEquals("multiply", r.name)
        assertEquals("1161", r.output)
    }

    @Test fun `add and echo builtins work`() {
        val reg = ToolRegistry.builtIns()
        assertEquals("7", reg.execute("add", """{"a":3,"b":4}""").output)
        assertEquals("hi", reg.execute("echo", """{"text":"hi"}""").output)
    }

    @Test fun `now uses the injected clock`() {
        val reg = ToolRegistry.builtIns(epochSeconds = 42L)
        assertEquals("42", reg.execute("now", "{}").output)
    }

    @Test fun `unknown tool is an error result not a throw`() {
        val reg = ToolRegistry.builtIns()
        val r = reg.execute("nope", "{}")
        assertFalse(r.ok)
        assertEquals("unknown tool", r.error)
        assertTrue(r.output.contains("nope"))
    }

    @Test fun `malformed arguments surface as a handler exception error`() {
        val reg = ToolRegistry.builtIns()
        val r = reg.execute("add", """{"a":3}""") // missing b
        assertFalse(r.ok)
        assertEquals("handler exception", r.error)
    }

    @Test fun `register adds a custom tool and it dispatches`() {
        val reg = ToolRegistry()
        reg.register(ToolSpec("shout", "Uppercase text.", """{"type":"object","properties":{"t":{"type":"string"}}}"""),
            ToolHandler { args -> JSONObject(args).optString("t", "").uppercase() })
        assertTrue(reg.has("shout"))
        assertEquals("YO", reg.execute("shout", """{"t":"yo"}""").output)
        assertEquals(1, reg.specs().size)
    }

    @Test fun `cancellable handler receives the active task token`() {
        val token = Cancellation()
        var received: Cancellation? = null
        val registry = ToolRegistry().registerCancellable(
            ToolSpec("check", "Track cancellation.", """{"type":"object","properties":{}}"""),
            CancellableToolHandler { _, cancellation ->
                received = cancellation
                "done"
            },
        )
        assertEquals("done", registry.execute("check", "{}", token).output)
        assertTrue(received === token)
    }

    @Test fun `cancellation cannot become an ordinary tool result`() {
        val token = Cancellation()
        val registry = ToolRegistry().registerCancellable(
            ToolSpec("stop", "Stop.", """{"type":"object","properties":{}}"""),
            CancellableToolHandler { _, cancellation ->
                cancellation.cancel()
                "should not escape"
            },
        )
        try {
            registry.execute("stop", "{}", token)
            org.junit.Assert.fail("Stop must propagate")
        } catch (e: Cancelled) {
            assertTrue(token.cancelled)
        }
    }
    @Test fun `oversized arguments never reach handler`() {
        var invoked = false
        val reg = ToolRegistry(maxArgumentChars = 8).register(
            ToolSpec("sample", "sample", """{"type":"object"}"""),
            ToolHandler { invoked = true; "ok" },
        )
        val result = reg.execute("sample", """{"data":"long"}""")
        assertEquals("arguments too large", result.error)
        assertFalse(invoked)
    }

    @Test fun `oversized outputs are not returned to model`() {
        val reg = ToolRegistry(maxOutputChars = 4).register(
            ToolSpec("sample", "sample", """{"type":"object"}"""),
            ToolHandler { "sensitive long output" },
        )
        val result = reg.execute("sample", "{}")
        assertEquals("output too large", result.error)
        assertFalse(result.output.contains("sensitive"))
    }

    @Test fun `malformed JSON is rejected before handler`() {
        var invoked = false
        val reg = ToolRegistry().register(
            ToolSpec("sample", "sample", """{"type":"object"}"""),
            ToolHandler { invoked = true; "ok" },
        )
        val result = reg.execute("sample", "not-json")
        assertEquals("invalid arguments", result.error)
        assertFalse(invoked)
    }
}
