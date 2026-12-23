package com.ncell.mod.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui

/** Local payment marks occupy the same slot even when a gateway is unavailable. */
internal fun paymentMark(ctx: Context, name: String, directory: Boolean = false): View {
    val provider = name.lowercase().filter { it.isLetterOrDigit() }
    if (provider != "connectips" && provider != "esewa" && provider != "khalti") {
        return Ui.iconView(ctx, IconType.WALLET, Theme.TEXT_SECONDARY, 23f)
    }
    return object : View(ctx) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        private val plane = if (provider == "khalti") Path().apply {
            moveTo(85f, 14f); lineTo(99f, 9f); lineTo(94f, 23f)
            lineTo(92f, 18f); lineTo(96f, 12f); lineTo(90f, 17f); close()
        } else null
        private val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        private val italic = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)

        private fun Canvas.label(text: String, x: Float, y: Float, size: Float, span: Float, face: Typeface, color: Int) {
            brush.style = Paint.Style.FILL
            brush.typeface = face
            brush.color = color
            brush.textSize = size
            brush.textScaleX = 1f
            brush.textScaleX = span / brush.measureText(text)
            drawText(text, x, y, brush)
        }

        override fun onDraw(canvas: Canvas) = with(canvas) {
            save()
            scale(width / 100f, height / 56f)
            if (plane != null) {
                label("khalti", 0f, 46f, 34f, 90f, Typeface.DEFAULT_BOLD, 0xFFEE0000.toInt())
                drawPath(plane, brush)
            } else if (provider == "esewa") {
                brush.color = 0xFF60BB47.toInt()
                drawCircle(19f, 28f, 11f, brush)
                label("e", 12f, 34f, 24f, 13f, serif, Color.WHITE)
                label("Sewa", 31f, 37f, 25f, 55f, serif, Color.BLACK)
                label("®", 87f, 28f, 6f, 5f, serif, Color.BLACK)
            } else {
                if (directory) {
                    drawRect(0f, 0f, 100f, 56f, brush.apply { color = 0xFFFBFBFB.toInt(); style = Paint.Style.FILL })
                } else drawColor(Color.WHITE)
                val red = 0xFFE51B29.toInt()
                val blue = 0xFF1A5B90.toInt()
                brush.color = red
                brush.strokeWidth = 1.6f
                brush.style = Paint.Style.STROKE
                for (i in 0..3) {
                    drawOval(36f, 2f, 56f, 16f, brush)
                    rotate(90f, 50f, 15f)
                }
                label("connect", 11f, 44f, 12f, 46f, italic, blue)
                label("IPS", 60f, 44f, 17f, 29f, Typeface.DEFAULT_BOLD, red)
                label("pay direct from bank", 11f, 53f, 7.5f, 78f, Typeface.DEFAULT_BOLD, blue)
            }
            restore()
        }
    }
}
