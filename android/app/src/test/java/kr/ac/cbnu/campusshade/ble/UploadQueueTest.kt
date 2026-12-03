package kr.ac.cbnu.campusshade.ble

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

/** Nothing here touches the network: sends and delays are fakes. */
class UploadQueueTest {
    private val sends = mutableListOf<Pair<Request, (SendOutcome) -> Unit>>()
    private val delays = mutableListOf<Pair<Long, () -> Unit>>()
    private val events = mutableListOf<UploadQueue.Event>()

    private fun queue(capacity: Int = 200) = UploadQueue(
        send = { request, done -> sends += request to done },
        schedule = { ms, task -> delays += ms to task },
        onEvent = { events += it },
        capacity = capacity,
        retryDelaysMs = listOf(10, 20),
    )

    private fun url(n: Int) = Request.Builder().url("http://example.invalid/sensing/?n=$n").build()

    private fun answer(outcome: SendOutcome) = sends.removeAt(0).second(outcome)

    @Test fun sendsOneAtATimeInOrder() {
        val q = queue()
        q.offer("a", url(1))
        q.offer("b", url(2))
        assertEquals(1, sends.size)
        answer(SendOutcome.Ok)
        assertEquals(url(2).url, sends.single().first.url)
        answer(SendOutcome.Ok)
        assertEquals(listOf(UploadQueue.Event.Sent("a"), UploadQueue.Event.Sent("b")), events)
        assertEquals(0, q.size)
    }

    @Test fun retriesNetworkErrorsThenDrops() {
        val q = queue()
        q.offer("a", url(1))
        answer(SendOutcome.Retry("timeout"))
        assertEquals(10L, delays.single().first)
        delays.removeAt(0).second()
        answer(SendOutcome.Retry("timeout"))
        assertEquals(20L, delays.single().first)
        delays.removeAt(0).second()
        answer(SendOutcome.Retry("timeout"))
        assertEquals(listOf(UploadQueue.Event.Dropped("a", "timeout")), events)
        assertEquals(0, q.size)
        assertEquals(0, sends.size)
    }

    @Test fun retrySucceeds() {
        val q = queue()
        q.offer("a", url(1))
        answer(SendOutcome.Retry("down"))
        delays.removeAt(0).second()
        answer(SendOutcome.Ok)
        assertEquals(listOf(UploadQueue.Event.Sent("a")), events)
    }

    @Test fun refusedReadingIsNotRetried() {
        val q = queue()
        q.offer("a", url(1))
        q.offer("b", url(2))
        answer(SendOutcome.Fail("HTTP 400"))
        assertEquals(0, delays.size)
        assertEquals(url(2).url, sends.single().first.url)
        assertEquals(UploadQueue.Event.Dropped("a", "HTTP 400"), events.single())
    }

    @Test fun dropsTheOldestWaitingWhenFull() {
        val q = queue(capacity = 2)
        q.offer("a", url(1)) // in flight
        q.offer("b", url(2))
        q.offer("c", url(3))
        assertEquals(listOf(UploadQueue.Event.Dropped("b", "queue full")), events)
        answer(SendOutcome.Ok)
        assertEquals(url(3).url, sends.single().first.url)
        assertEquals(1, q.size)
    }
}
