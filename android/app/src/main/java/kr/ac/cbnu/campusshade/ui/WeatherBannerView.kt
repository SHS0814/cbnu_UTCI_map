package kr.ac.cbnu.campusshade.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kr.ac.cbnu.campusshade.SunMoon
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The "현재 날씨" sheet's banner: a rounded card in the sky's colour right now
 * (SkyPalette by the sun's altitude, navy with stars at night) and, on the
 * right, a dashed sky arc with the sun or the moon in its current phase where
 * it stands (east left, west right, as in the time sheet's dome).
 */
class WeatherBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private var time: ZonedDateTime? = null

    /** True when the sky is dark enough for white text on it. */
    var isDark = false
        private set

    private val corner = 20 * density
    private val bounds = RectF()
    private val clip = Path()
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(4 * density, 4 * density), 0f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC93C.toInt() }
    private val moonDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val moonLit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF6F1DC.toInt() }
    private val moonPath = Path()
    private val oval = RectF()
    // 별 자리는 한 번만 뽑는다 (x, y는 0~1, 크기는 dp). 왼쪽 기온 글씨 뒤는 비워 둔다.
    private val stars = Random(7).let { r -> List(24) { Triple(0.4f + 0.6f * r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 1.1f) } }

    init {
        setMoment(ZonedDateTime.now(SunMoon.SEOUL))
    }

    fun setMoment(moment: ZonedDateTime) {
        time = moment
        val sun = SunMoon.sun(moment)
        isDark = ColorUtils.calculateLuminance(SkyPalette.dome(sun.altitude, sun.azimuth < 180)[0]) < 0.35
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(bounds, corner, corner, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val moment = time ?: return
        if (width == 0 || height == 0) return
        val sun = SunMoon.sun(moment)
        val colors = SkyPalette.dome(sun.altitude, sun.azimuth < 180)
        canvas.save()
        canvas.clipPath(clip)
        skyPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP)
        canvas.drawRect(bounds, skyPaint)

        val starAlpha = SkyPalette.starAlpha(sun.altitude)
        if (starAlpha > 0) {
            for ((sx, sy, size) in stars) {
                starPaint.alpha = (starAlpha * (120 + 120 * (size - 0.6f) / 1.1f)).toInt()
                canvas.drawCircle(sx * width, sy * height * 0.85f, size * density, starPaint)
            }
        }

        // 오른쪽의 하늘 반원: 지평선은 아래쪽, 동쪽(왼쪽) → 서쪽(오른쪽)
        val radius = min(height - 34 * density, 64 * density)
        val cx = width - radius - 22 * density
        val baseY = height - 14 * density
        arcPaint.color = if (isDark) 0x66FFFFFF else 0x99FFFFFF.toInt()
        canvas.drawArc(cx - radius, baseY - radius, cx + radius, baseY + radius, 180f, 180f, false, arcPaint)

        if (sun.altitude > -3) {
            drawSun(canvas, place(sun.altitude, sun.azimuth, cx, baseY, radius))
        } else {
            val moon = SunMoon.moon(moment)
            drawMoon(canvas, place(moon.altitude, moon.azimuth, cx, baseY, radius), moon)
        }
        canvas.restore()
    }

    /**
     * Where a body sits on the arc. Below the horizon it is still drawn just
     * above it, so the banner always shows the sun or the moon.
     */
    private fun place(altitude: Double, azimuth: Double, cx: Float, baseY: Float, radius: Float): Pair<Float, Float> {
        val h = Math.toRadians(altitude.coerceAtLeast(8.0))
        val a = Math.toRadians(azimuth)
        val u = (-cos(h) * sin(a)).toFloat()
        val v = sin(h).toFloat()
        return cx + u * radius to baseY - v * radius
    }

    private fun drawSun(canvas: Canvas, at: Pair<Float, Float>) {
        val (x, y) = at
        val r = 11 * density
        glowPaint.shader = RadialGradient(x, y, r * 3.2f, intArrayOf(0x99FFE7A0.toInt(), 0x33FFE7A0, 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r * 3.2f, glowPaint)
        canvas.drawCircle(x, y, r, sunPaint)
    }

    /** The moon lit as now: waxing on the right, waning on the left (seen facing south). */
    private fun drawMoon(canvas: Canvas, at: Pair<Float, Float>, moon: SunMoon.Moon) {
        val (x, y) = at
        val r = 10 * density
        glowPaint.shader = RadialGradient(x, y, r * 2.8f, intArrayOf(0x66FFFFFF, 0x1AFFFFFF, 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r * 2.8f, glowPaint)
        canvas.drawCircle(x, y, r, moonDark)
        val k = moon.illuminated.toFloat()
        val e = r * abs(1 - 2 * k)
        moonPath.reset()
        oval.set(x - r, y - r, x + r, y + r)
        moonPath.arcTo(oval, -90f, 180f, true)
        oval.set(x - e, y - r, x + e, y + r)
        moonPath.arcTo(oval, 90f, if (k > 0.5f) 180f else -180f)
        moonPath.close()
        canvas.save()
        if (!moon.waxing) canvas.scale(-1f, 1f, x, y)
        canvas.drawPath(moonPath, moonLit)
        canvas.restore()
    }
}

/** 운량: [total] small dots in two rows, the first [filled] of them filled. */
class CloudDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF64748B.toInt() }
    private val off = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDDE3EA.toInt() }
    private var filled = 0
    private val total = 10
    private val perRow = 5

    fun setFilled(count: Int) {
        filled = count.coerceIn(0, total)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (2 * 7 * density + 4 * density).toInt()
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val r = 3.5f * density
        val gap = 4 * density
        for (i in 0 until total) {
            val col = i % perRow
            val row = i / perRow
            val x = r + col * (2 * r + gap)
            val y = r + row * (2 * r + gap)
            canvas.drawCircle(x, y, r, if (i < filled) on else off)
        }
    }
}
