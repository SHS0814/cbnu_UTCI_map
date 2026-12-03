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

    /** Show [minutes] after midnight on [date]; slides there unless the date changed. */
    fun setMoment(date: LocalDate, minutes: Int) {
        if (date != this.date || !isLaidOut) {
            animator?.cancel()
            this.date = date
            pathPoints = sunPath(date)
            shownMinutes = minutes.toFloat()
            rebuildArc()
            invalidate()
            return
        }
        if (abs(shownMinutes - minutes) < 0.5f) return
        animator?.cancel()
        animator = ValueAnimator.ofFloat(shownMinutes, minutes.toFloat()).apply {
            duration = 220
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
        val height = min(width / 2f + 8 * density, 190 * density).toInt()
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
        skyPaint.shader = LinearGradient(0f, baseY - radius, 0f, baseY, colors[0], colors[1], Shader.TileMode.CLAMP)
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
        val r = 11 * density
        glowPaint.shader = RadialGradient(
            x, y, r * 3.4f,
            intArrayOf(0xAAFFE7A3.toInt(), 0x44FFD27A, 0x00FFD27A), floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, r * 3.4f, glowPaint)
        discPaint.shader = RadialGradient(x - r * 0.3f, y - r * 0.3f, r * 1.3f, 0xFFFFF6D5.toInt(), 0xFFFFC23D.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, discPaint)
    }

    /**
     * The moon with its phase. Facing south from the northern hemisphere a waxing
     * moon is lit on the right (west), a waning one on the left.
     */
    private fun drawMoon(canvas: Canvas, at: Pair<Float, Float>, moon: SunMoon.Moon) {
        val (x, y) = at
        val r = 10 * density
        glowPaint.shader = RadialGradient(x, y, r * 2.6f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r * 2.6f, glowPaint)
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
