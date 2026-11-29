package com.msa.lola.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    var n = 0
    fun test(name: String, body: () -> Unit) { body(); println("PASS $name"); n++ }
    data class Request(val id: Int)
    test("empty slot") { check(SingleRequestSlot<Request>().current() == null) }
    test("second request cannot overwrite owner") {
        val slot = SingleRequestSlot<Request>(); val first = Request(1)
        check(slot.acquire(first)); check(!slot.acquire(Request(2))); check(slot.current() === first)
    }
    test("equal but distinct request cannot release owner") {
        val slot = SingleRequestSlot<Request>(); val first = Request(1)
        check(slot.acquire(first)); check(!slot.release(Request(1))); check(slot.current() === first)
    }
    test("release allows next request") {
        val slot = SingleRequestSlot<Request>(); val first = Request(1); val next = Request(2)
        check(slot.acquire(first)); check(slot.release(first)); check(slot.acquire(next)); check(slot.current() === next)
    }
    test("stale completion cannot release new owner") {
        val slot = SingleRequestSlot<Request>(); val first = Request(1); val next = Request(2)
        check(slot.acquire(first)); check(slot.release(first)); check(slot.acquire(next)); check(!slot.release(first)); check(slot.current() === next)
    }
    test("concurrent admission exactly one winner") {
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(50) {
                val slot = SingleRequestSlot<Request>(); val start = CountDownLatch(1); val winners = AtomicInteger()
                val futures = (1..8).map { id -> pool.submit { check(start.await(5, TimeUnit.SECONDS)); if (slot.acquire(Request(id))) winners.incrementAndGet() } }
                start.countDown(); futures.forEach { it.get(5, TimeUnit.SECONDS) }
                check(winners.get() == 1); check(slot.current() != null)
            }
        } finally { pool.shutdownNow() }
    }
    println("$n/6 slot checks passed (50 concurrent rounds)")
}
