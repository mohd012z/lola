package com.msa.lola.runtime

/** One owner at a time, with identity-fenced release. No work runs under this lock. */
internal class SingleRequestSlot<T : Any> {
    private var owner: T? = null
    @Synchronized fun acquire(candidate: T): Boolean {
        if (owner != null) return false
        owner = candidate
        return true
    }
    @Synchronized fun current(): T? = owner
    @Synchronized fun release(candidate: T): Boolean {
        if (owner !== candidate) return false
        owner = null
        return true
    }
}
