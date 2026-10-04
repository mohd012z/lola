package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class WorkGateTest {

    @Test
    fun `idle when nothing running`() {
        val g = WorkGate({ 0 })
        assertEquals("idle", g.state())
        assertTrue(g.begin("a"))
        assertEquals("running (a)", g.state())
        g.end()
        assertEquals("idle", g.state())
    }

    @Test
    fun `rejects second job when not waiting`() {
        val g = WorkGate({ 0 })
        assertTrue(g.begin("import"))
        assertFalse(g.begin("chat", waitMs = 0))
        g.end()
        assertTrue(g.begin("chat", waitMs = 0))
        g.end()
    }

    @Test
    fun `waits for release`() {
        val g = WorkGate({ 0 })
        assertTrue(g.begin("import"))
        val got = AtomicBoolean(false)
        val t = Thread {
            if (g.begin("chat", waitMs = 5000)) got.set(true)
            g.end()
        }
        t.start()
        Thread.sleep(150)
        assertFalse(got.get())
        g.end()
        t.join(3000)
        assertTrue(got.get())
    }

    @Test
    fun `no throttle below moderate pressure`() {
        val slept = mutableListOf<Long>()
        val g = WorkGate({ 1 }, { slept.add(it) })
        g.begin("x")
        assertFalse(g.maybeThrottle())
        g.end()
        assertTrue(slept.isEmpty())
    }

    @Test
    fun `throttles at moderate and up with rising sleeps`() {
        val slept = mutableListOf<Long>()
        for (lv in intArrayOf(2, 3, 4)) {
            val g = WorkGate({ lv }, { slept.add(it) })
            g.begin("x")
            assertTrue(g.maybeThrottle())
            g.end()
        }
        assertEquals(listOf(40L, 120L, 400L), slept)
    }

    @Test
    fun `records observed max pressure and json`() {
        var level = 0
        val g = WorkGate({ level }, { })
        g.begin("import")
        level = 3
        g.maybeThrottle()
        level = 1
        g.maybeThrottle()
        g.end()
        val j = g.toJson()
        assertTrue(j.contains("\"observed_max\":3"))
        assertTrue(j.contains("\"throttle_events\":1"))
    }

    @Test
    fun `pressure clamped above 4`() {
        val slept = mutableListOf<Long>()
        val g = WorkGate({ 9 }, { slept.add(it) })
        g.begin("x")
        assertTrue(g.maybeThrottle())
        g.end()
        assertEquals(listOf(400L), slept)
    }

    @Test
    fun `throttle state label appears`() {
        val g = WorkGate({ 4 }, { Thread.sleep(1) })
        g.begin("import")
        g.maybeThrottle()
        assertTrue(g.state().startsWith("throttled (import"))
        g.end()
    }
}
