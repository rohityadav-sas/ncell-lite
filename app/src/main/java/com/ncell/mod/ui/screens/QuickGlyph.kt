package com.ncell.mod.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

internal enum class QuickGlyph { REWARDS, BALANCE, SAAPATI }

internal class QuickGlyphView(ctx: Context, private val glyph: QuickGlyph) : View(ctx) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.5f
    }
    private val path = Path()

    private fun line(color: Int) {
        ink.style = Paint.Style.STROKE
        ink.color = color
    }

    private fun fill(color: Int) {
        ink.style = Paint.Style.FILL
        ink.color = color
    }

    private fun Canvas.polygon(vararg p: Float) {
        path.reset()
        path.moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        path.close()
        drawPath(path, ink)
    }

    override fun onDraw(c: Canvas) {
        c.scale(width / 26f, height / 26f)
        when (glyph) {
            QuickGlyph.REWARDS -> {
                fill(0xFF652D86.toInt())
                c.polygon(1.5f, 7f, 8f, 12f, 13f, 3f, 18f, 12f, 24.5f, 7f, 20f, 20f, 6f, 20f)
                c.drawCircle(3.7f, 7.6f, 2.4f, ink)
                c.drawCircle(22.3f, 7.6f, 2.4f, ink)
                c.drawCircle(13f, 4f, 2.4f, ink)
                c.drawRoundRect(4.5f, 20.6f, 21.5f, 23f, 1f, 1f, ink)
            }
            QuickGlyph.BALANCE -> {
                line(0xFF692C91.toInt())
                ink.strokeWidth = 1.25f
                repeat(2) {
                    c.drawArc(4f, 4.6f, 22f, 21.4f, 194f, 118f, false, ink)
                    path.reset()
                    path.moveTo(4.5f, 7.4f); path.lineTo(4.5f, 11.3f); path.lineTo(8.2f, 11.3f)
                    c.drawPath(path, ink)
                    c.rotate(180f, 13f, 13f)
                }
                c.drawLine(10f, 9.5f, 17f, 9.5f, ink)
                path.reset()
                path.moveTo(13f, 9.5f); path.cubicTo(16f, 12f, 13f, 13.5f, 10f, 13.5f)
                path.lineTo(14.6f, 17.4f)
                c.drawPath(path, ink)
                ink.strokeWidth = 1.5f
            }
            QuickGlyph.SAAPATI -> {
                fill(0xFFFF3679.toInt())
                c.drawRoundRect(4f, 3.5f, 21f, 6.5f, 1.5f, 1.5f, ink)
                c.polygon(17.5f, 1.7f, 22f, 6.5f, 17.5f, 6.5f)
                fill(0xFF960596.toInt())
                c.drawRoundRect(5f, 8f, 22f, 11f, 1.5f, 1.5f, ink)
                c.polygon(4f, 8f, 9f, 8f, 9f, 13f)
                fill(0xFFFECD1A.toInt())
                c.polygon(
                    5f, 19f, 11f, 14.2f, 16f, 14.2f, 16f, 16f, 19f, 14f,
                    22f, 14.5f, 16f, 20f, 12f, 20f, 9f, 23f,
                )
                fill(0xFF1849AF.toInt())
                c.polygon(3.6f, 19f, 5.6f, 17f, 11f, 22.5f, 9f, 24.5f)
            }
        }
    }
}
