package kr.ac.cbnu.campusshade.ble

import okhttp3.Request

/** What one send attempt came to. */
sealed interface SendOutcome {
    data object Ok : SendOutcome

    /** Network error or a server that is momentarily unwell (5xx, 429): try again later. */
    data class Retry(val message: String) : SendOutcome

    /** The server refused this reading (4xx): sending it again will not help. */
    data class Fail(val message: String) : SendOutcome
}

/**
 * A bounded upload queue, one request at a time. A reading is retried after
 * [retryDelaysMs] on retryable errors and dropped once those run out; when more
 * than [capacity] readings wait, the oldest is dropped.
 *
 * Pure logic: [send] performs the request and [schedule] runs a delayed task.
 * Every call, and every callback they make, must happen on one thread.
 */
class UploadQueue(
    private val send: (Request, (SendOutcome) -> Unit) -> Unit,
    private val schedule: (Long, () -> Unit) -> Unit,
    private val onEvent: (Event) -> Unit,
    private val capacity: Int = 200,
    private val retryDelaysMs: List<Long> = listOf(2_000, 5_000, 15_000),
) {
    sealed interface Event {
        val key: Any
        data class Sent(override val key: Any) : Event
        data class Dropped(override val key: Any, val reason: String) : Event
    }

    private class Item(val key: Any, val request: Request) {
        var failures = 0
    }

    private val items = ArrayDeque<Item>()
    private var busy = false

    val size: Int get() = items.size

    fun offer(key: Any, request: Request) {
        items.addLast(Item(key, request))
        while (items.size > capacity) {
            // Never pull the head out from under a request in flight.
            val victim = if (busy && items.size > 1) items.removeAt(1) else items.removeFirst()
            onEvent(Event.Dropped(victim.key, "queue full"))
        }
        pump()
    }

    private fun pump() {
        if (busy) return
        val item = items.firstOrNull() ?: return
        busy = true
        send(item.request) { outcome -> finished(item, outcome) }
    }

    private fun finished(item: Item, outcome: SendOutcome) {
        when (outcome) {
            SendOutcome.Ok -> {
                items.remove(item)
                busy = false
                onEvent(Event.Sent(item.key))
                pump()
            }
            is SendOutcome.Fail -> {
                items.remove(item)
                busy = false
                onEvent(Event.Dropped(item.key, outcome.message))
                pump()
            }
            is SendOutcome.Retry -> {
                val delay = retryDelaysMs.getOrNull(item.failures++)
                if (delay == null) {
                    items.remove(item)
                    busy = false
                    onEvent(Event.Dropped(item.key, outcome.message))
                    pump()
                } else {
                    // Stay busy while waiting: a network error is usually everyone's error.
                    schedule(delay) {
                        busy = false
                        pump()
                    }
                }
            }
        }
    }
}
