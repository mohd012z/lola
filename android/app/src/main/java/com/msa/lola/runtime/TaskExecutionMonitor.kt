package com.msa.lola.runtime

import com.msa.lola.inspector.InspectionDecision
import com.msa.lola.inspector.InspectionResult
import com.msa.lola.inspector.ResultInspector
import com.msa.lola.observer.TaskEvent
import com.msa.lola.observer.TaskEventJournal

/**
 * A privacy-safe runtime seam: observe lifecycle transitions and inspect final output.
 * No prompt, tool arguments, API tokens, or document text enter the journal.
 *
 * A HOLD decision is a completed task with unverified evidence, not a verified fact.
 */
class TaskExecutionMonitor(
    private val now: () -> Long = System::currentTimeMillis,
    private val inspector: ResultInspector = ResultInspector(),
    private val journal: TaskEventJournal = TaskEventJournal(),
) {
    private val tasks = LinkedHashMap<String, TaskLifecycle>()
    private val maxHistoryTasks = 128
    private val decisions = mutableMapOf<String, InspectionResult>()

    @Synchronized fun begin(id: String, component: String) {
        require(id.isNotBlank())
        require(id !in tasks) { "duplicate task id" }
        if (tasks.size >= maxHistoryTasks) {
            val old = tasks.entries.firstOrNull { (_, item) ->
                item.phase in setOf(TaskPhase.COMPLETED, TaskPhase.FAILED, TaskPhase.CANCELLED, TaskPhase.REJECTED)
            }?.key
            if (old != null) { tasks.remove(old); decisions.remove(old) }
        }
        val task = TaskLifecycle()
        tasks[id] = task
        record(id, "CREATED", component)
        move(id, TaskPhase.ADMITTED, component)
        move(id, TaskPhase.RUNNING, component)
    }

    @Synchronized fun inspect(id: String, output: String, needsEvidence: Boolean): InspectionResult {
        check(tasks[id]?.phase == TaskPhase.RUNNING) { "task not running" }
        move(id, TaskPhase.VERIFYING, "inspector")
        // Model-reported provenance is not considered verified evidence.
        val decision = inspector.inspect(output, requiresEvidence = needsEvidence)
        decisions[id] = decision
        record(id, "INSPECTION", "inspector", decision.decision.name)
        return decision
    }

    @Synchronized fun finish(id: String, outcome: String) {
        val current = tasks[id]?.phase ?: return
        if (current in setOf(TaskPhase.COMPLETED, TaskPhase.FAILED, TaskPhase.CANCELLED, TaskPhase.REJECTED)) return
        val next = when {
            outcome == "CANCELLED" -> TaskPhase.CANCELLED
            outcome == "REJECTED" || decisions[id]?.decision == InspectionDecision.REJECT -> TaskPhase.REJECTED
            outcome == "DONE" && current == TaskPhase.VERIFYING -> TaskPhase.COMPLETED
            else -> TaskPhase.FAILED
        }
        move(id, next, "runtime")
    }

    @Synchronized fun stopRequested(id: String) {
        if (tasks[id]?.phase in setOf(TaskPhase.RUNNING, TaskPhase.VERIFYING))
            record(id, "STOP_REQUESTED", "runtime", "REQUESTED")
    }

    @Synchronized fun phase(id: String): TaskPhase? = tasks[id]?.phase

    fun events(id: String? = null): List<TaskEvent> = journal.snapshot(id)

    private fun move(id: String, phase: TaskPhase, component: String) {
        check(tasks[id]?.transition(phase) == true) { "invalid lifecycle transition to $phase" }
        record(id, phase.name, component)
    }

    private fun record(id: String, stage: String, component: String, status: String = "OK") {
        journal.record(TaskEvent(id, stage, status, now(), component))
    }
}
