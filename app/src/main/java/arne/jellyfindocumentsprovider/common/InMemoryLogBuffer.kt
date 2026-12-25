package arne.jellyfindocumentsprovider.common

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import logcat.LogPriority
import logcat.LogcatLogger

data class LogEntry(
    val id: Long = nextId.getAndIncrement(),
    val timestamp: Long = System.currentTimeMillis(),
    val tag: String,
    val level: LogPriority,
    val message: String,
) {
    val formattedTime: String
        get() = timeFormat.format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
private val nextId = AtomicLong(0)

object InMemoryLogBuffer : LogcatLogger {

    private const val MAX_ENTRIES = 500
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    fun clear() {
        synchronized(buffer) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    override fun log(priority: LogPriority, tag: String, message: String) {
        android.util.Log.println(priority.priorityInt, tag, message)
        val entry = LogEntry(tag = tag, level = priority, message = message)
        synchronized(buffer) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }
    }
}
