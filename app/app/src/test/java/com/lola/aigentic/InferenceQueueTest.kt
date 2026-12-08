package com.lola.aigentic

import org.junit.Test
import org.junit.Assert.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

class InferenceQueueTest {
    private fun until(check: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!check()) { assertTrue("condition timeout",System.nanoTime()<end); Thread.sleep(2) }
    }
    @Test fun fifoAndCancellation() {
        val q=InferenceQueue()
        val first=q.acquire("work")
        val pool=Executors.newFixedThreadPool(3)
        val order=CopyOnWriteArrayList<String>()
        try {
            val futures=listOf("chat","assistant","bubble").map { owner ->
                pool.submit {
                    try { val t=q.acquire(owner,5000); try { order.add(owner) } finally { q.release(t) } }
                    catch (_:CancellationException) {}
                }.also { until { q.state(owner).startsWith("Queued") } }
            }
            assertTrue(q.cancel("assistant"))
            assertFalse(first.cancelled)
            q.release(first)
            futures.forEach { it.get(5,TimeUnit.SECONDS) }
            assertEquals(listOf("chat","bubble"),order)
            assertFalse(q.isBusy())
        } finally { pool.shutdownNow() }
    }
    @Test fun boundedSessionAdmission() {
        val jobs=SessionJobs(4)
        val a=jobs.begin("chat")!!
        val b=jobs.begin("work")!!
        assertNotNull(jobs.begin("daily"))
        assertNotNull(jobs.begin("bubble"))
        assertNull(jobs.begin("assistant"))
        assertNull(jobs.begin("work"))
        a.preview="private"
        assertEquals("",b.preview)
        jobs.finish(a)
        assertNotNull(jobs.begin("assistant"))
        assertTrue(b.running)
    }
    @Test fun eightyRequestsRemainExclusive() {
        val q=InferenceQueue(8)
        val pool=Executors.newFixedThreadPool(8)
        val live=AtomicInteger()
        val peak=AtomicInteger()
        try {
            val fs=(0..79).map { i -> pool.submit {
                val t=q.acquire("req"+i,10000)
                try { val n=live.incrementAndGet();peak.updateAndGet{maxOf(it,n)};Thread.sleep(1);live.decrementAndGet() }
                finally { q.release(t) }
            }}
            fs.forEach { it.get(10,TimeUnit.SECONDS) }
            assertEquals(1,peak.get())
            assertFalse(q.isBusy())
        } finally {pool.shutdownNow()}
    }
}
