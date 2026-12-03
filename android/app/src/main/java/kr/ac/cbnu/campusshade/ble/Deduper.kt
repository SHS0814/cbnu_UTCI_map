package kr.ac.cbnu.campusshade.ble

/**
 * Remembers which (sensor, packet timestamp) pairs were already taken, so a
 * sensor that repeats the same advertisement many times a second is uploaded
 * once. Keeps only the most recent [capacity] keys.
 */
class Deduper(private val capacity: Int = 2048) {
    private val seen = object : LinkedHashMap<Pair<String, Long>, Unit>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Long>, Unit>?) =
            size > capacity
    }

    /** True the first time a (sensor, timestamp) pair is offered, false after. */
    fun firstTime(sensor: String, timestamp: Long): Boolean =
        seen.put(sensor to timestamp, Unit) == null

    /** Whether a pair was already taken, without taking it. */
    fun contains(sensor: String, timestamp: Long): Boolean = (sensor to timestamp) in seen

    /** Forget a pair, so a reading whose upload was dropped can be taken again. */
    fun forget(sensor: String, timestamp: Long) {
        seen.remove(sensor to timestamp)
    }

    fun clear() = seen.clear()

    val size: Int get() = seen.size
}
