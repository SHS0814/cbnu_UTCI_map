package kr.ac.cbnu.campusshade

/**
 * When the felt-temperature edge flashes: once per press of '내 위치', right
 * away if the value is known, else when it arrives within [WAIT_MS]. It never
 * stays on. Pure Kotlin so it can be unit tested; times are elapsed ms.
 */
class FeltFlash {
    private var waitingSince: Long? = null

    /** '내 위치' pressed at [now]; true to flash now. */
    fun onRequest(now: Long, hasValue: Boolean): Boolean {
        if (hasValue) { waitingSince = null; return true }
        waitingSince = now
        return false
    }

    /** A new value (or none) at [now]; true to flash now for a press still waiting. */
    fun onValue(now: Long, hasValue: Boolean): Boolean {
        val since = waitingSince ?: return false
        if (now - since > WAIT_MS) { waitingSince = null; return false }
        if (!hasValue) return false
        waitingSince = null
        return true
    }

    companion object {
        const val WAIT_MS = 15_000L
        const val FADE_IN_MS = 400L
        const val HOLD_MS = 900L
        const val FADE_OUT_MS = 500L
        /** The "내 위치 체감" line stays a little longer than the edge, to be read. */
        const val CARD_MS = 4_000L
    }
}
