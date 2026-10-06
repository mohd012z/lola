package com.lola.aigentic

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Auto CPU-throttling for heavy processes (pure JVM, unit-testable).
 *
 * What an Android app can honestly do about CPU load:
 *   - NOT force frequency scaling (the kernel governor owns that);
 *   - DO serialize heavy work (one CPU-heavy job at a time — import,
 *     agent run, and chat completion must not stack);
 *   - DO yield cooperatively when the OS reports pressure: device idle
 *     (PowerManager.isDeviceIdleMode) or low battery. When pressure is
 *     present, long-running loops sleep between chunks so the SoC can
 *     cool and battery drain stays flat.
 *
 * The pressure source is injected ([pressure]) so tests can simulate
 * pressure states without a device. Levels: 0=none 1=light 2=moderate
 * 3=severe 4=critical.
 */
class WorkGate(
    private val pressure: () -> Int = { 0 },
    private val sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) }
) {
    class GateFull(msg: String) : Exception(msg)

    private val lock = ReentrantLock()
    private val free = lock.newCondition()
    private var runningName: String? = null

    @Volatile var observedMax = 0; private set
    @Volatile var throttleEvents = 0; private set
    @Volatile var lastThrottleMs = 0L; private set

    /** Acquire the gate. [waitMs] = how long to wait for the current job
     *  (0 = reject immediately with [GateFull]). Returns true when we own it. */
    fun begin(name: String, waitMs: Long = 0): Boolean {
        lock.lock()
        try {
            var waited = 0L
            while (runningName != null) {
                if (waited >= waitMs) return false
                free.await(20, TimeUnit.MILLISECONDS)
                waited += 20
            }
            runningName = name
            observedMax = 0
            throttleEvents = 0
            lastThrottleMs = 0L
            return true
        } finally {
            lock.unlock()
        }
    }

    /** Release the gate and wake any waiters. */
    fun end() {
        lock.lock()
        try {
            runningName = null
            free.signalAll()
        } finally {
            lock.unlock()
        }
    }

    /** Cooperative yield between chunks of a long-running loop. Returns
     *  true when the caller slept (i.e. it was throttled). */
    fun maybeThrottle(): Boolean {
        val p = pressure().coerceIn(0, 4)
        if (p > observedMax) observedMax = p
        if (p < 2) return false
        val ms = when (p) { 2 -> 40L; 3 -> 120L; else -> 400L }
        sleeper(ms)
        throttleEvents++
        lastThrottleMs = ms
        return true
    }

    /** Human-readable current state for the UI. */
    fun state(): String {
        lock.lock()
        val name = try { runningName } finally { lock.unlock() } ?: return "idle"
        return if (throttleEvents > 0) "throttled ($name, pressure L$observedMax)"
        else "running ($name)"
    }

    /** Machine-readable status for the /api bridge. */
    fun toJson(): String =
        "{\"state\":\"${state()}\",\"observed_max\":$observedMax," +
        "\"throttle_events\":$throttleEvents,\"last_throttle_ms\":$lastThrottleMs}"
}
