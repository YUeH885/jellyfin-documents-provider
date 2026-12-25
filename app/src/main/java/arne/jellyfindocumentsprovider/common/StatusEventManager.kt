package arne.jellyfindocumentsprovider.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class EventCategory { SYNC, NETWORK }

data class StatusEvent(
    val id: String,
    val category: EventCategory,
    val message: String,
    val startTime: Long = System.currentTimeMillis(),
    val progress: Float = -1f,
)

object StatusEventManager {

    private val _events = MutableStateFlow<List<StatusEvent>>(emptyList())
    val events: StateFlow<List<StatusEvent>> = _events
    private val activeEvents = LinkedHashMap<Pair<EventCategory, String>, StatusEvent>()
    private val networkCounters = HashMap<String, Int>()

    fun startSync(id: String, message: String) = synchronized(this) {
        activeEvents[EventCategory.SYNC to id] = StatusEvent(id = id, category = EventCategory.SYNC, message = message)
        _events.value = activeEvents.values.toList()
    }

    fun updateSync(id: String, message: String, progress: Float) = synchronized(this) {
        val key = EventCategory.SYNC to id
        val existing = activeEvents[key] ?: return@synchronized
        activeEvents[key] = existing.copy(message = message, progress = progress)
        _events.value = activeEvents.values.toList()
    }

    fun finishSync(id: String) = synchronized(this) {
        if (activeEvents.remove(EventCategory.SYNC to id) != null) {
            _events.value = activeEvents.values.toList()
        }
    }

    fun startNetwork(id: String, message: String) = synchronized(this) {
        val count = networkCounters.getOrDefault(id, 0) + 1
        networkCounters[id] = count
        if (count == 1) {
            activeEvents[EventCategory.NETWORK to id] = StatusEvent(id = id, category = EventCategory.NETWORK, message = message)
            _events.value = activeEvents.values.toList()
        }
    }

    fun finishNetwork(id: String) = synchronized(this) {
        val count = networkCounters.getOrDefault(id, 0) - 1
        if (count <= 0) {
            networkCounters.remove(id)
            if (activeEvents.remove(EventCategory.NETWORK to id) != null) {
                _events.value = activeEvents.values.toList()
            }
        } else {
            networkCounters[id] = count
        }
    }
}
