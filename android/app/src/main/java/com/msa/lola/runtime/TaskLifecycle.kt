package com.msa.lola.runtime

enum class TaskPhase {
    CREATED, ADMITTED, PLANNING, RUNNING, VERIFYING,
    WAITING_NETWORK, WAITING_APPROVAL, PAUSED,
    COMPLETED, FAILED, CANCELLED, REJECTED
}

/** Explicit transition rules prevent late completions after cancellation. */
class TaskLifecycle(initial: TaskPhase = TaskPhase.CREATED) {
    @Volatile var phase: TaskPhase = initial
        private set

    @Synchronized fun transition(next: TaskPhase): Boolean {
        val allowed = when (phase) {
            TaskPhase.CREATED -> setOf(TaskPhase.ADMITTED, TaskPhase.REJECTED, TaskPhase.CANCELLED)
            TaskPhase.ADMITTED -> setOf(TaskPhase.PLANNING, TaskPhase.RUNNING, TaskPhase.CANCELLED, TaskPhase.FAILED, TaskPhase.REJECTED)
            TaskPhase.PLANNING -> setOf(TaskPhase.RUNNING, TaskPhase.WAITING_APPROVAL, TaskPhase.CANCELLED, TaskPhase.FAILED)
            TaskPhase.RUNNING -> setOf(TaskPhase.VERIFYING, TaskPhase.WAITING_NETWORK, TaskPhase.WAITING_APPROVAL, TaskPhase.PAUSED, TaskPhase.CANCELLED, TaskPhase.FAILED, TaskPhase.REJECTED)
            TaskPhase.VERIFYING -> setOf(TaskPhase.COMPLETED, TaskPhase.RUNNING, TaskPhase.CANCELLED, TaskPhase.FAILED, TaskPhase.REJECTED)
            TaskPhase.WAITING_NETWORK, TaskPhase.WAITING_APPROVAL, TaskPhase.PAUSED -> setOf(TaskPhase.RUNNING, TaskPhase.CANCELLED, TaskPhase.FAILED)
            TaskPhase.COMPLETED, TaskPhase.FAILED, TaskPhase.CANCELLED, TaskPhase.REJECTED -> emptySet()
        }
        if (next !in allowed) return false
        phase = next
        return true
    }
}
