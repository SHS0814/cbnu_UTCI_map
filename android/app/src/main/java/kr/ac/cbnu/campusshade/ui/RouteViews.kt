package kr.ac.cbnu.campusshade.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kr.ac.cbnu.campusshade.BarPart

/** Colours of the route bar, the legend and the map's sunny stretches. */
object RouteColors {
    const val SUN = 0xFFF59E0B.toInt()
    const val SHADE = 0xFFCBD5E1.toInt()
    const val UNKNOWN = 0xFFE5E7EB.toInt()
    const val COLD = 0xFF3B82F6.toInt()
    const val HEAT = 0xFFDC2626.toInt()
    const val NAVY = 0xFF1E3A8A.toInt()
    const val SHADE_TEXT = 0xFF475569.toInt()

    fun of(part: BarPart): Int = when (part) {
        BarPart.SUN -> SUN
        BarPart.SHADE -> SHADE
        BarPart.UNKNOWN -> UNKNOWN
        BarPart.COLD -> COLD
        BarPart.HEAT -> HEAT
    }
}

/** A route's time bar: the stretches in walking order, each as wide as its share of the walk. */
class RouteBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val rect = RectF()
    private var parts: List<Pair<BarPart, Double>> = emptyList()

    fun setParts(parts: List<Pair<BarPart, Double>>) {
        this.parts = parts
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize((8 * density).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        clip.reset()
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        paint.color = RouteColors.UNKNOWN
        canvas.drawRect(rect, paint)
        var x = 0f
        for ((part, share) in parts) {
            val w = (share * width).toFloat()
            paint.color = RouteColors.of(part)
            canvas.drawRect(x, 0f, x + w, height.toFloat(), paint)
            x += w
        }
        canvas.restore()
    }
}

/** The small speech bubble over the selected route on the map: "● 햇빛 +0.7분". */
object RouteBubble {
    fun render(context: Context, text: String, dotColor: Int): Bitmap {
        val d = context.resources.displayMetrics.density
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12 * d
            color = 0xFF111827.toInt()
            typeface = Typeface.DEFAULT_BOLD
        }
        val dotR = 3.5f * d
        val padX = 9 * d
        val padY = 6 * d
        val gap = 5 * d
        val tail = 6 * d
        val textW = textPaint.measureText(text)
        val fm = textPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        val w = padX * 2 + dotR * 2 + gap + textW
        val h = padY * 2 + textH
        val stroke = 1 * d
        val bitmap = Bitmap.createBitmap((w + stroke * 2).toInt() + 1, (h + tail + stroke * 2).toInt() + 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(stroke, stroke)
        val body = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, Path.Direction.CW)
            moveTo(w / 2 - tail, h - 1)
            lineTo(w / 2, h + tail)
            lineTo(w / 2 + tail, h - 1)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = 0x33000000
        }
        canvas.drawPath(body, edge)
        canvas.drawPath(body, fill)
        val cy = h / 2
        canvas.drawCircle(padX + dotR, cy, dotR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor })
        canvas.drawText(text, padX + dotR * 2 + gap, cy - (fm.ascent + fm.descent) / 2, textPaint)
        return bitmap
    }
}
