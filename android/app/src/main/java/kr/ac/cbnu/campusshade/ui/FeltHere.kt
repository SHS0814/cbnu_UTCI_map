package kr.ac.cbnu.campusshade.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import kr.ac.cbnu.campusshade.FeltFlash
import kr.ac.cbnu.campusshade.FeltStage
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kotlin.math.roundToInt

/**
 * The felt temperature where you stand: the screen edge tinted by it and the
 * "내 위치 체감" line. Both show only briefly after '내 위치' is pressed
 * ([FeltFlash]); the value itself is kept up to date all the time.
 */
class FeltHere(private val activity: AppCompatActivity, private val binding: ActivityMainBinding) {
    private var utci: Double? = null
    private val flash = FeltFlash()
    private val handler = Handler(Looper.getMainLooper())
    private val hideCard = Runnable { binding.feltCard.visibility = View.GONE }

    /** The latest [utci] there, or null when unknown (not now, not on campus, or no location). */
    fun show(utci: Double?) {
        this.utci = utci
        if (utci == null) {
            handler.removeCallbacks(hideCard)
            binding.feltCard.visibility = View.GONE
        }
        if (flash.onValue(SystemClock.elapsedRealtime(), utci != null)) play()
    }

    /** '내 위치' was pressed: flash now, or as soon as a value arrives. */
    fun requestFlash() {
        if (flash.onRequest(SystemClock.elapsedRealtime(), utci != null)) play()
    }

    private fun play() {
        val value = utci ?: return
        binding.feltEdge.flash(FeltStage.of(value), FeltFlash.FADE_IN_MS, FeltFlash.HOLD_MS, FeltFlash.FADE_OUT_MS)
        binding.feltText.text = activity.getString(R.string.felt_here, value.roundToInt(), FeltStage.label(value))
        binding.feltCard.visibility = View.VISIBLE
        handler.removeCallbacks(hideCard)
        handler.postDelayed(hideCard, FeltFlash.CARD_MS)
    }

    fun dispose() = handler.removeCallbacksAndMessages(null)
}
