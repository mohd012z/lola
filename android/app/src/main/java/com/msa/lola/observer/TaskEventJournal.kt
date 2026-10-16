package com.msa.lola.observer

/** Privacy-safe, bounded events. Never include prompts, credentials or document content. */
data class TaskEvent(
    val taskId: String,
    val stage: String,
    val status: String,
    val timestampMs: Long,
    val component: String,
    val errorCode: String? = null,
)

class TaskEventJournal(private val capacity: Int = 512) {
    init { require(capacity > 0) }
    private val events = ArrayDeque<TaskEvent>()

    @Synchronized fun record(event: TaskEvent) {
        require(event.taskId.isNotBlank())
        require(event.stage.isNotBlank())
        require(event.status.isNotBlank())
        events.addLast(event)
        while (events.size > capacity) events.removeFirst()
    }

    @Synchronized fun snapshot(taskId: String? = null): List<TaskEvent> =
        events.filter { taskId == null || it.taskId == taskId }

    @Synchronized fun clear() = events.clear()
}
