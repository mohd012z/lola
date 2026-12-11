package com.lola.aigentic

import java.util.ArrayDeque
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One native engine, FIFO bounded admission, ownership-aware cancellation. */
internal class InferenceQueue(private val maxWaiting: Int = 8) {
    init { require(maxWaiting > 0) }
    internal class Ticket(val owner: String) { @Volatile var cancelled = false; internal set }
    private val lock = ReentrantLock(true)
    private val changed = lock.newCondition()
    private val waiting = ArrayDeque<Ticket>()
    private var active: Ticket? = null
    fun isBusy(): Boolean = lock.withLock { active != null || waiting.isNotEmpty() }
    fun state(owner: String): String = lock.withLock {
        if (active?.owner == owner) return@withLock if(active!!.cancelled) "Cancelling" else "Generating"
        val index = waiting.indexOfFirst { it.owner == owner }
        if (index >= 0) "Queued #${index + 1}" else "Idle"
    }
    fun acquire(owner: String, timeoutMillis: Long = 300_000): Ticket {
        require(owner.isNotBlank() && timeoutMillis > 0)
        return lock.withLock {
            check(active?.owner != owner && waiting.none { it.owner == owner }) { "Duplicate inference request" }
            check(waiting.size < maxWaiting) { "Inference queue full" }
            val t = Ticket(owner)
            waiting.addLast(t)
            var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            try {
                while (true) {
                    if (t.cancelled) throw CancellationException("Request cancelled")
                    if (active == null && waiting.peekFirst() === t) {
                        waiting.removeFirst(); active = t; return@withLock t
                    }
                    if (remaining <= 0L) throw TimeoutException("Inference queue timeout")
                    remaining = changed.awaitNanos(remaining)
                }
                @Suppress("UNREACHABLE_CODE") error("unreachable")
            } finally {
                if (active !== t) { waiting.remove(t); changed.signalAll() }
            }
        }
    }
    /** Cancellation marks only the specified owner. Native cancel is called by the adapter under its control lock. */
    fun cancel(owner: String): Boolean = lock.withLock {
        val t = active?.takeIf { it.owner == owner } ?: waiting.firstOrNull { it.owner == owner } ?: return@withLock false
        t.cancelled = true; changed.signalAll(); true
    }
    fun release(ticket: Ticket) = lock.withLock {
        check(active === ticket) { "Inference slot ownership mismatch" }
        active = null; changed.signalAll()
    }
}

/** Admission for independent session jobs; bounded to prevent unlimited worker threads. */
internal class SessionJobs(private val maxActive: Int = 4, private val retained: Int = 32) {
    init { require(maxActive > 0 && retained >= maxActive) }
    class Job(val id: String, val start: Long = System.currentTimeMillis()) {
        @Volatile var phase = "Routing request"
        @Volatile var preview = ""
        @Volatile var error: String? = null
        @Volatile var running = true
        @Volatile var cancelled = false
    }
    private val jobs = LinkedHashMap<String, Job>()
    @Synchronized fun begin(id: String): Job? {
        if (jobs[id]?.running == true || jobs.values.count { it.running } >= maxActive) return null
        jobs.remove(id)
        return Job(id).also { jobs[id] = it; prune() }
    }
    @Synchronized fun get(id: String?): Job? = jobs[id]
    @Synchronized fun cancel(id: String): Boolean {
        val job = jobs[id]?.takeIf { it.running } ?: return false
        job.cancelled = true
        job.phase = "Cancelling"
        return true
    }
    @Synchronized fun any(): Boolean = jobs.values.any { it.running }
    @Synchronized fun count(): Int = jobs.values.count { it.running }
    @Synchronized fun finish(job: Job) { if(jobs[job.id] === job) { job.running = false; job.preview = ""; job.phase = "Idle"; prune() } }
    @Synchronized fun forget(id: String) { if(jobs[id]?.running != true) jobs.remove(id) }
    private fun prune() { while(jobs.size > retained) { val id = jobs.entries.firstOrNull { !it.value.running }?.key ?: break; jobs.remove(id) } }
}
