package kr.ac.cbnu.campusshade.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import kr.ac.cbnu.campusshade.SunMoon
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** When the dome slides to a new time and when it simply jumps there. */
object SkyMotion {
    /** Code-driven jumps at least this long (e.g. "현재 시각") slide; shorter ones just jump. */
    const val SLIDE_MIN_MINUTES = 15f
    const val SLIDE_MS = 220L

    /**
     * True to animate from [fromMinutes] to [toMinutes]. While the user drags or taps the
     * slider ([userDriven]) the dome follows the finger at once: an animation restarted
     * on every touch event (120 Hz) would never get past its first frame.
     */
    fun shouldSlide(userDriven: Boolean, fromMinutes: Float, toMinutes: Int): Boolean =
        !userDriven && abs(toMinutes - fromMinutes) >= SLIDE_MIN_MINUTES
}

/** Sky colours for a sun altitude: night, dawn or dusk twilight, day. */
object SkyPalette {
    private val NIGHT = intArrayOf(0xFF0B1636.toInt(), 0xFF24386B.toInt())
    // 해가 지평선 아래 몇 도일 때: 남색 위에 붉은 기운 (회색으로 섞이지 않게 거쳐 간다)
    private val DEEP_DAWN = intArrayOf(0xFF2B3A7A.toInt(), 0xFFD9909A.toInt())
    private val DEEP_DUSK = intArrayOf(0xFF33306E.toInt(), 0xFFE5807E.toInt())
    private val DAWN = intArrayOf(0xFFF8D9C2.toInt(), 0xFFFFB98C.toInt())
    private val DUSK = intArrayOf(0xFFF29AAE.toInt(), 0xFFFFA65C.toInt())
    private val DAY = intArrayOf(0xFF6DB3EE.toInt(), 0xFFD3EBFC.toInt())

    /** Top and bottom colours of the dome; [morning] picks dawn over dusk in twilight. */
    fun dome(sunAltitude: Double, morning: Boolean): IntArray {
        val deep = if (morning) DEEP_DAWN else DEEP_DUSK
        val twilight = if (morning) DAWN else DUSK
        return when {
            sunAltitude <= -10 -> NIGHT
            sunAltitude < -5 -> mix(NIGHT, deep, (sunAltitude + 10) / 5)
            sunAltitude < -1 -> mix(deep, twilight, (sunAltitude + 5) / 4)
            sunAltitude <= 3 -> twilight
            sunAltitude < 10 -> mix(twilight, DAY, (sunAltitude - 3) / 7)
            else -> DAY
        }
    }

    /** One colour standing for the moment: the slider thumb and track. */
    fun accent(sunAltitude: Double, morning: Boolean): Int {
        val (top, bottom) = dome(sunAltitude, morning).let { it[0] to it[1] }
        return if (sunAltitude in -5.0..10.0) bottom else ColorUtils.blendARGB(top, bottom, 0.25f)
    }

    /** 0 by day, 1 at full night: how much the stars show. */
    fun starAlpha(sunAltitude: Double): Float = ((-2 - sunAltitude) / 8).coerceIn(0.0, 1.0).toFloat()

    private fun mix(a: IntArray, b: IntArray, t: Double): IntArray {
        val f = t.coerceIn(0.0, 1.0).toFloat()
        return intArrayOf(ColorUtils.blendARGB(a[0], b[0], f), ColorUtils.blendARGB(a[1], b[1], f))
    }
}

/**
 * The campus sky at the chosen moment, drawn as a half-dome seen facing south:
 * east on the left, west on the right, the zenith at the top. A body at
 * altitude h and azimuth A sits at x = -cos h · sin A, y = sin h (an
 * orthographic view onto the east–west plane), so the sun's day path is a
 * dashed arc and noon is its highest point.
 */
class SkyDomeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val dark = isDarkTheme(context)

    private var date: LocalDate? = null
    private var shownMinutes = 0f
    private var animator: ValueAnimator? = null
    private var animatorTarget = -1

    // 그날의 해 경로 (화면 좌표가 아니라 -1..1 좌표로 들고 있다가 크기에 맞춘다)
    private var pathPoints: List<Pair<Float, Float>> = emptyList()
    private val stars: List<Triple<Float, Float, Float>> = Random(7).let { rnd ->
        List(46) {
            // 돔 안쪽 고른 점: 반지름은 sqrt로, 지평선 바로 위는 비운다.
            val r = kotlin.math.sqrt(rnd.nextFloat()) * 0.92f
            val a = Math.PI * (0.06 + 0.88 * rnd.nextFloat())
            Triple((r * cos(a)).toFloat(), (r * sin(a)).toFloat(), 0.6f + rnd.nextFloat() * 1.1f)
        }
    }

    private val dome = RectF()
    private val domePath = Path()
    private var cx = 0f
    private var baseY = 0f
    private var radius = 0f

    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(5 * density, 5 * density), 0f)
    }
    private val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.5f * density
        color = if (dark) 0xFF4B5563.toInt() else 0xFFD1D5DB.toInt()
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val moonDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val moonLit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F1DC.toInt() }
    private val moonPath = Path()
    private val oval = RectF()
    private val arcPath = Path()
    // 셰이더는 색·크기가 바뀔 때만 새로 만든다 (해·달 빛은 원점에 두고 캔버스를 옮겨 그린다).
    private var skyShaderKey: Triple<Int, Int, Float>? = null
    private val sunRadius = 11 * density
    private val moonRadius = 10 * density
    private val sunGlow = RadialGradient(
        0f, 0f, sunRadius * 3.4f,
        intArrayOf(0xAAFFE7A3.toInt(), 0x44FFD27A, 0x00FFD27A), floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val sunDisc = RadialGradient(
        -sunRadius * 0.3f, -sunRadius * 0.3f, sunRadius * 1.3f,
        0xFFFFF6D5.toInt(), 0xFFFFC23D.toInt(), Shader.TileMode.CLAMP,
    )
    private val moonGlow = RadialGradient(0f, 0f, moonRadius * 2.6f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)

    /**
     * Show [minutes] after midnight on [date]. Follows at once while the user drives the
     * slider ([userDriven]) and slides only on larger jumps made in code (see [SkyMotion]).
     */
    fun setMoment(date: LocalDate, minutes: Int, userDriven: Boolean = false) {
        if (date != this.date || !isLaidOut) {
            animator?.cancel()
            this.date = date
            pathPoints = sunPath(date)
            shownMinutes = minutes.toFloat()
            rebuildArc()
            invalidate()
            return
        }
        if (animator?.isRunning == true && animatorTarget == minutes && !userDriven) return
        if (!SkyMotion.shouldSlide(userDriven, shownMinutes, minutes)) {
            animator?.cancel()
            if (shownMinutes != minutes.toFloat()) {
                shownMinutes = minutes.toFloat()
                invalidate()
            }
            return
        }
        animator?.cancel()
        animatorTarget = minutes
        animator = ValueAnimator.ofFloat(shownMinutes, minutes.toFloat()).apply {
            duration = SkyMotion.SLIDE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { shownMinutes = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        // 반원이 폭을 다 쓰되 너무 커지지 않게
        val height = min(width / 2f + 8 * density, 170 * density).toInt()
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val pad = 4 * density
        radius = min(w / 2f - pad, h - 2 * pad)
        cx = w / 2f
        baseY = h - pad
        dome.set(cx - radius, baseY - radius, cx + radius, baseY + radius)
        domePath.reset()
        domePath.addArc(dome, 180f, 180f)
        domePath.close()
        rebuildArc()
    }

    override fun onDraw(canvas: Canvas) {
        val day = date ?: return
        if (radius <= 0) return
        val time = day.atStartOfDay(SunMoon.SEOUL).plusSeconds((shownMinutes * 60).toLong())
        val sun = SunMoon.sun(time)
        val morning = sun.azimuth < 180
        val colors = SkyPalette.dome(sun.altitude, morning)

        canvas.save()
        canvas.clipPath(domePath)
        val key = Triple(colors[0], colors[1], baseY - radius)
        if (key != skyShaderKey) {
            skyShaderKey = key
            skyPaint.shader = LinearGradient(0f, baseY - radius, 0f, baseY, colors[0], colors[1], Shader.TileMode.CLAMP)
        }
        canvas.drawRect(dome.left, dome.top, dome.right, baseY, skyPaint)

        val starAlpha = SkyPalette.starAlpha(sun.altitude)
        if (starAlpha > 0) {
            for ((sx, sy, size) in stars) {
                starPaint.alpha = (starAlpha * (140 + 115 * (size - 0.6f) / 1.1f)).toInt()
                canvas.drawCircle(cx + sx * radius, baseY - sy * radius, size * density, starPaint)
            }
        }

        arcPaint.color = if (sun.altitude < -2) 0x66FFFFFF else 0x99FFFFFF.toInt()
        canvas.drawPath(arcPath, arcPaint)

        if (sun.altitude > -3) {
            drawSun(canvas, project(sun.altitude, sun.azimuth))
        } else {
            val moon = SunMoon.moon(time)
            if (moon.altitude > -1) drawMoon(canvas, project(moon.altitude, moon.azimuth), moon)
        }
        canvas.restore()

        canvas.drawLine(0f, baseY, width.toFloat(), baseY, horizonPaint)
    }

    private fun drawSun(canvas: Canvas, at: Pair<Float, Float>) {
        val (x, y) = at
        val r = sunRadius
        canvas.save()
        canvas.translate(x, y)
        glowPaint.shader = sunGlow
        canvas.drawCircle(0f, 0f, r * 3.4f, glowPaint)
        discPaint.shader = sunDisc
        canvas.drawCircle(0f, 0f, r, discPaint)
        canvas.restore()
    }

    /**
     * The moon with its phase. Facing south from the northern hemisphere a waxing
     * moon is lit on the right (west), a waning one on the left.
     */
    private fun drawMoon(canvas: Canvas, at: Pair<Float, Float>, moon: SunMoon.Moon) {
        val (x, y) = at
        val r = moonRadius
        canvas.save()
        canvas.translate(x, y)
        glowPaint.shader = moonGlow
        canvas.drawCircle(0f, 0f, r * 2.6f, glowPaint)
        canvas.restore()
        canvas.drawCircle(x, y, r, moonDark)

        val k = moon.illuminated.toFloat()
        val e = r * abs(1 - 2 * k)
        moonPath.reset()
        oval.set(x - r, y - r, x + r, y + r)
        moonPath.arcTo(oval, -90f, 180f, true) // 밝은 쪽 반원: 위 → 오른쪽 → 아래
        oval.set(x - e, y - r, x + e, y + r)
        // 명암 경계: 보름에 가까우면 왼쪽으로 부풀고, 초승달이면 오른쪽으로 파인다.
        moonPath.arcTo(oval, 90f, if (k > 0.5f) 180f else -180f)
        moonPath.close()
        canvas.save()
        if (!moon.waxing) canvas.scale(-1f, 1f, x, y)
        canvas.drawPath(moonPath, moonLit)
        canvas.restore()
    }

    private fun project(altitude: Double, azimuth: Double): Pair<Float, Float> {
        val (u, v) = unit(altitude, azimuth)
        return cx + u * radius to baseY - v * radius
    }

    private fun rebuildArc() {
        arcPath.reset()
        if (radius <= 0) return
        var drawing = false
        for ((u, v) in pathPoints) {
            val x = cx + u * radius
            val y = baseY - v * radius
            if (v < -0.02f) { drawing = false; continue }
            if (drawing) arcPath.lineTo(x, y) else arcPath.moveTo(x, y)
            drawing = true
        }
    }

    private companion object {
        fun unit(altitude: Double, azimuth: Double): Pair<Float, Float> {
            val h = Math.toRadians(altitude)
            val a = Math.toRadians(azimuth)
            return (-cos(h) * sin(a)).toFloat() to sin(h).toFloat()
        }

        fun sunPath(date: LocalDate): List<Pair<Float, Float>> {
            val start: ZonedDateTime = date.atStartOfDay(SunMoon.SEOUL)
            return (0..24 * 6).map { i ->
                val sun = SunMoon.sun(start.plusMinutes(10L * i))
                unit(sun.altitude, sun.azimuth)
            }
        }

        fun isDarkTheme(context: Context): Boolean {
            val value = TypedValue()
            val found = context.theme.resolveAttribute(com.google.android.material.R.attr.colorSurface, value, true)
            return found && value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT &&
                ColorUtils.calculateLuminance(value.data) < 0.4
        }
    }
}

/**
 * The time slider's track: the day's own sky colours from 0 to 24 h (from the
 * real sun altitude on that date), with small marks at 0/6/12/18/24 h.
 */
class SkyTrackDrawable(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
    private var colors = IntArray(2) { Color.GRAY }
    private val rect = RectF()

    fun setDate(date: LocalDate) {
        val start = date.atStartOfDay(SunMoon.SEOUL)
        colors = IntArray(49) { i ->
            val sun = SunMoon.sun(start.plusMinutes(30L * i))
            SkyPalette.accent(sun.altitude, sun.azimuth < 180)
        }
        updateShader()
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) = updateShader()

    private fun updateShader() {
        val b = bounds
        if (b.isEmpty) return
        paint.shader = LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val h = 8 * density
        val cy = b.exactCenterY()
        rect.set(b.left.toFloat(), cy - h / 2, b.right.toFloat(), cy + h / 2)
        canvas.drawRoundRect(rect, h / 2, h / 2, paint)
        for (i in 1..3) {
            val x = b.left + b.width() * i / 4f
            canvas.drawCircle(x, cy, 1.5f * density, tickPaint)
        }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** "0 6 12 18 24" under the slider, lined up with its track (same side padding). */
class TimeTicksView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        color = 0xFF5F6368.toInt()
    }

    fun setTextColor(color: Int) { paint.color = color; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (paint.fontSpacing + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val left = paddingLeft.toFloat()
        val span = (width - paddingLeft - paddingRight).toFloat()
        val y = paddingTop - paint.ascent()
        for (i in 0..4) {
            canvas.drawText((i * 6).toString(), left + span * i / 4f, y, paint)
        }
    }
}
