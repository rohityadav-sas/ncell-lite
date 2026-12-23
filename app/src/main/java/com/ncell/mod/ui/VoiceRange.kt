package com.ncell.mod.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/** Snap each handle to an available plan, keeping Unlimited at the high end. */
internal class VoiceRange(
    ctx: Context,
    private val levels: List<Int>,
    initial: IntRange?,
    private val color: Int,
    private val changed: (IntRange?) -> Unit
) : View(ctx) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val margin = Theme.dpF(ctx, 10f)
    private var low = levels.indexOf(initial?.first).coerceAtLeast(0)
    private var high = levels.indexOf(initial?.last).takeIf { it >= low } ?: levels.lastIndex
    private var movingLow = false

    init {
        require(levels.size > 1)
        isClickable = true
        describe()
    }

    private fun label(i: Int) = if (levels[i] == Int.MAX_VALUE) "Unlimited" else "${levels[i]} mins"
    private fun x(i: Int) = margin + (width - margin * 2) * i / levels.lastIndex

    private fun describe() {
        contentDescription = "Voice minutes from ${label(low)} to ${label(high)}"
    }

    override fun onDraw(canvas: Canvas) {
        val y = Theme.dpF(context, 30f)
        ink.style = Paint.Style.FILL
        ink.color = Theme.DIVIDER
        ink.strokeWidth = Theme.dpF(context, 4f)
        canvas.drawLine(x(0), y, x(levels.lastIndex), y, ink)
        ink.color = color
        canvas.drawLine(x(low), y, x(high), y, ink)
        for (i in intArrayOf(low, high)) {
            ink.color = Theme.WHITE
            ink.style = Paint.Style.FILL
            val radius = Theme.dpF(context, 8f)
            canvas.drawCircle(x(i), y, radius, ink)
            ink.style = Paint.Style.STROKE
            ink.color = 0xFFDADAE2.toInt()
            ink.strokeWidth = Theme.dpF(context, 1f)
            canvas.drawCircle(x(i), y, radius, ink)
        }
        ink.style = Paint.Style.FILL
        ink.textSize = Theme.dpF(context, 12f)
        ink.color = Theme.TEXT_SECONDARY
        ink.textAlign = Paint.Align.LEFT
        canvas.drawText(label(low), 0f, height - margin, ink)
        ink.textAlign = Paint.Align.RIGHT
        canvas.drawText(label(high), width.toFloat(), height - margin, ink)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                movingLow = if (low == high) event.x < x(low) else abs(event.x - x(low)) < abs(event.x - x(high))
            }
            MotionEvent.ACTION_CANCEL -> { parent.requestDisallowInterceptTouchEvent(false); return true }
            MotionEvent.ACTION_UP -> { parent.requestDisallowInterceptTouchEvent(false); performClick() }
        }
        val idx = ((event.x - margin) * levels.lastIndex / (width - 2 * margin)).roundToInt()
        if (movingLow) low = idx.coerceIn(0, high) else high = idx.coerceIn(low, levels.lastIndex)
        changed(if (low == 0 && high == levels.lastIndex) null else levels[low]..levels[high])
        describe()
        invalidate()
        return true
    }
}
