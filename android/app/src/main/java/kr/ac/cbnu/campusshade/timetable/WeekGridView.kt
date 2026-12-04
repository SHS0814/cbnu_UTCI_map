package kr.ac.cbnu.campusshade.timetable

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kr.ac.cbnu.campusshade.R
import java.time.LocalDate

/**
 * The week as a grid like Everytime's: Mon–Fri (Sat/Sun only when used), 08–21 h
 * (wider when an entry needs it), each entry a coloured block. Tapping a block
 * calls [onEntryTap]. Shows weekly entries and the one-off ones in [weekStart]'s week.
 */
class WeekGridView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var onEntryTap: (Entry) -> Unit = {}

    var weekStart: LocalDate = LocalDate.now().with(java.time.DayOfWeek.MONDAY)
        set(value) { field = value; requestLayout(); invalidate() }

    var entries: List<Entry> = emptyList()
        set(value) { field = value; requestLayout(); invalidate() }

    private val density = resources.displayMetrics.density
    // 글자는 sp: 휴대폰 글꼴 크기 설정을 따른다.
    private val sp = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)
    private val headerHeight = 34 * density
    private val hourWidth = 32 * density
    private val hourHeight = 68 * density
    private val gridPaint = Paint().apply { color = ContextCompat.getColor(context, R.color.divider); strokeWidth = density }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary); textSize = 14 * sp; textAlign = Paint.Align.CENTER
    }
    private val todayPaint = TextPaint(labelPaint).apply { color = ContextCompat.getColor(context, R.color.brand); isFakeBoldText = true }
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14 * sp; isFakeBoldText = true }
    private val placePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 255, 255, 255); textSize = 12.5f * sp }
    private val blocks = mutableListOf<Pair<RectF, Entry>>()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val hit = blocks.lastOrNull { it.first.contains(e.x, e.y) } ?: return false
            performClick()
            onEntryTap(hit.second)
            return true
        }
    })

    /** Entries drawn this week. */
    private fun visible(): List<Entry> {
        val end = weekStart.plusDays(6)
        return entries.filter { it.date == null || (!it.date.isBefore(weekStart) && !it.date.isAfter(end)) }
    }

    private fun days(shown: List<Entry>): List<Int> {
        val last = when {
            shown.any { it.weekday == 7 } -> 7
            shown.any { it.weekday == 6 } -> 6
            else -> 5
        }
        return (1..last).toList()
    }

    private fun hours(shown: List<Entry>): IntRange {
        val first = minOf(FIRST_HOUR, shown.minOfOrNull { it.startMinute / 60 } ?: FIRST_HOUR)
        val last = maxOf(LAST_HOUR, shown.maxOfOrNull { (it.endMinute + 59) / 60 } ?: LAST_HOUR).coerceAtMost(24)
        return first until last
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = headerHeight + hours(visible()).count() * hourHeight + density
        setMeasuredDimension(width, height.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val shown = visible()
        val days = days(shown)
        val hours = hours(shown)
        val columnWidth = (width - hourWidth) / days.size
        val today = LocalDate.now()
        blocks.clear()

        days.forEachIndexed { i, day ->
            val x = hourWidth + columnWidth * (i + 0.5f)
            val paint = if (weekStart.plusDays(day - 1L) == today) todayPaint else labelPaint
            canvas.drawText(TimeText.dayName(day), x, headerHeight - 11 * density, paint)
            canvas.drawLine(hourWidth + columnWidth * i, headerHeight, hourWidth + columnWidth * i, height.toFloat(), gridPaint)
        }
        hours.forEachIndexed { i, hour ->
            val y = headerHeight + i * hourHeight
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
            canvas.drawText(hour.toString(), hourWidth / 2, y + 17 * density, labelPaint)
        }
        canvas.drawLine(0f, height - density / 2, width.toFloat(), height - density / 2, gridPaint)

        val top = headerHeight - hours.first * hourHeight
        for (entry in shown.sortedBy { it.startMinute }) {
            val column = days.indexOf(entry.weekday).takeIf { it >= 0 } ?: continue
            val rect = RectF(
                hourWidth + columnWidth * column + density,
                top + entry.startMinute / 60f * hourHeight + density,
                hourWidth + columnWidth * (column + 1) - density,
                top + entry.endMinute / 60f * hourHeight - density,
            )
            blockPaint.color = colorFor(entry)
            canvas.drawRoundRect(rect, 4 * density, 4 * density, blockPaint)
            drawText(canvas, entry, rect)
            blocks += rect to entry
        }
    }

    private fun drawText(canvas: Canvas, entry: Entry, rect: RectF) {
        val pad = 4 * density
        val textWidth = (rect.width() - 2 * pad).toInt().coerceAtLeast(1)
        val maxHeight = rect.height() - 2 * pad
        val title = layout(entry.title, titlePaint, textWidth, 3)
        val placeText = entry.place.takeIf { it.isNotBlank() } ?: entry.buildingCode
        val place = placeText?.let { layout(it, placePaint, textWidth, 2) }
        canvas.save()
        canvas.clipRect(rect)
        canvas.translate(rect.left + pad, rect.top + pad)
        title.draw(canvas)
        if (place != null && title.height + place.height <= maxHeight) {
            canvas.translate(0f, title.height.toFloat())
            place.draw(canvas)
        }
        canvas.restore()
    }

    private fun layout(text: String, paint: TextPaint, width: Int, lines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    override fun performClick(): Boolean = super.performClick()

    private fun colorFor(entry: Entry): Int =
        if (entry.kind == EntryKind.EVENT) EVENT_COLOR else PALETTE[Math.floorMod(entry.title.hashCode(), PALETTE.size)]

    private companion object {
        const val FIRST_HOUR = 8
        const val LAST_HOUR = 21
        // 흰 글씨가 읽히는 진한 색들
        val PALETTE = intArrayOf(
            0xFFE57373.toInt(), 0xFF64B5F6.toInt(), 0xFF81C784.toInt(), 0xFFFFB74D.toInt(),
            0xFFBA68C8.toInt(), 0xFF4DB6AC.toInt(), 0xFFF06292.toInt(), 0xFF7986CB.toInt(),
            0xFFA1887F.toInt(), 0xFF9CCC65.toInt(),
        ).map { darken(it) }.toIntArray()
        val EVENT_COLOR = 0xFF607D8B.toInt()

        fun darken(color: Int): Int = Color.rgb(
            (Color.red(color) * 0.85).toInt(), (Color.green(color) * 0.85).toInt(), (Color.blue(color) * 0.85).toInt(),
        )
    }
}
