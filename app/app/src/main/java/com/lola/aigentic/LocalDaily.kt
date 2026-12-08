package com.lola.aigentic

import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.Properties

data class DailyTask(val id: String, val title: String, val due: Long, val done: Boolean)

/** Private local task registry; no network. Serialized across activity/service instances. */
class LocalDaily(private val file: File) {
    companion object {
        private val lock = Any()
        fun dueTime(value: String): Long? = runCatching {
            if (!value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}"))) return null
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply { isLenient = false }.parse(value)?.time
        }.getOrNull()
        fun label(time: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(time)
        fun candidate(text: String): Boolean = Regex("(?i)\\b(pending|unresolved|not fixed|belum selesai|belum siap|tak berfungsi|tertunggak|masih gagal)\\b").containsMatchIn(text)
    }
    private fun read(): List<DailyTask> {
        val p = Properties()
        if (file.isFile) file.inputStream().use { p.load(it) }
        return p.stringPropertyNames().filter { it.endsWith(".title") }.mapNotNull { key ->
            val id = key.removeSuffix(".title")
            val due = p.getProperty("$id.due")?.toLongOrNull() ?: return@mapNotNull null
            DailyTask(id, p.getProperty(key), due, p.getProperty("$id.done") == "true")
        }.sortedBy { it.due }
    }
    private fun write(tasks: List<DailyTask>) {
        val p = Properties()
        tasks.forEach { t -> p.setProperty(t.id+".title",t.title);p.setProperty(t.id+".due",t.due.toString());p.setProperty(t.id+".done",t.done.toString()) }
        file.parentFile?.mkdirs()
        val tmp = File(file.path+".tmp")
        tmp.outputStream().use { p.store(it,null);it.fd.sync() }
        check(tmp.renameTo(file)) { "Task store replacement failed" }
    }
    fun all(): List<DailyTask> = synchronized(lock) { read() }
    fun add(title: String, due: Long, now: Long = System.currentTimeMillis()): DailyTask = synchronized(lock) {
        val clean = title.trim();require(clean.isNotEmpty() && clean.length <= 400);require(due > now)
        val rows = read();rows.firstOrNull { !it.done && it.title == clean && it.due == due }?.let { return it }
        val task = DailyTask(UUID.randomUUID().toString(),clean,due,false);write(rows+task);task
    }
    fun finish(id: String): Boolean = synchronized(lock) {
        val rows=read();val t=rows.firstOrNull{it.id==id} ?: return false
        if (!t.done) write(rows.map{if(it.id==id) it.copy(done=true) else it});true
    }
    fun brief(now: Long = System.currentTimeMillis()): String = buildString {
        val rows=all().filter{!it.done};append("Daily brief (local) — "+rows.size+" open, "+rows.count{it.due<=now}+" due/overdue\n")
        rows.take(20).forEach { append((if(it.due<=now) "DUE" else "Upcoming")+" | "+label(it.due)+" | "+it.title+" | "+it.id+"\n") }
        if(rows.size>20)append((rows.size-20).toString()+" more open tasks.\n")
        append("Idea: prioritise the earliest outstanding task; collect evidence and verify closure.\nLearning: record a cause, corrective action and verification result after each job.\nUse /remind yyyy-MM-dd HH:mm | task or /done task-id.")
    }
}
