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
}
