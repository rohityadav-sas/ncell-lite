package com.ncell.mod.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Offline recognizer for a single level line of separated, dark printed numerals. */
internal object PrintedPin {
    private const val COLS = 16
    private const val ROWS = 24
    private class Shape(val aspect: Float, val pixels: BooleanArray)
    private val templates by lazy {
        val bitmap = Bitmap.createBitmap(84, 84, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 72f
            textAlign = Paint.Align.CENTER
            color = Color.BLACK
        }
        val pixels = IntArray(84 * 84)
        val samples = Array(10) { ArrayList<Shape>() }
        for (family in arrayOf("sans-serif", "monospace", "serif", "sans-serif-condensed")) {
            for (style in 0..1) {
                paint.typeface = Typeface.create(family, style)
                for (i in samples.indices) {
                    bitmap.eraseColor(Color.WHITE)
                    canvas.drawText(i.toString(), 42f, 70f, paint)
                    bitmap.getPixels(pixels, 0, 84, 0, 0, 84, 84)
                    val mark = BooleanArray(pixels.size) { pixels[it] and 255 < 128 }
                    shape(mark, 84, 84, 0, 84)?.let { samples[i].add(it) }
                }
            }
        }
        bitmap.recycle()
        samples
    }

    // NV21 starts with a full-resolution luminance plane. Only copy the guide rectangle.
    fun read(data: ByteArray, width: Int, height: Int, rotation: Int, span: Int): String? {
        val rotated = rotation == 90 || rotation == 270
        val w = if (rotated) height else width
        val h = if (rotated) width else height
        val rows = span / 7
        if (span !in 190..w || rows > h || data.size < width * height) return null
        val histogram = IntArray(256)
        val line = IntArray(span * rows)
        for (y in 0 until rows) for (x in 0 until span) {
            val u = (w - span) / 2 + x
            val v = (h - rows) / 2 + y
            val index = when (rotation) {
                0 -> v * width + u
                90 -> (height - 1 - u) * width + v
                180 -> (height - 1 - v) * width + width - 1 - u
                270 -> u * width + width - 1 - v
                else -> return null
            }
            val value = data[index].toInt() and 255
            line[y * span + x] = value
            histogram[value]++
        }
        // Otsu threshold, with a minimum separation for blank or low-contrast frames.
        val total = line.sum().toDouble()
        var count = 0
        var sum = 0.0
        var threshold = 0
        var best = 0.0
        for (i in 0..254) {
            count += histogram[i]
            sum += histogram[i] * i
            val rest = line.size - count
            if (count == 0 || rest == 0) continue
            val gap = (total - sum) / rest - sum / count
            val score = gap * gap * count * rest
            if (gap >= 38 && score > best) {
                best = score
                threshold = i
            }
        }
        if (best == 0.0) return null
        val ink = BooleanArray(line.size) { line[it] <= threshold }
        val columns = IntArray(span)
        for (i in ink.indices) if (ink[i]) columns[i % span]++
        val glyphs = ArrayList<Shape>(16)
        var from = -1
        var minHeight = rows
        var maxHeight = 0
        for (x in 0..span) {
            if (x < span && columns[x] >= max(2, rows / 35)) {
                if (from == -1) from = x
            } else if (from >= 0) {
                if (x - from >= max(2, span / 180)) {
                    val glyph = shape(ink, span, rows, from, x) ?: return null
                    val heightPx = ((x - from) / glyph.aspect + .5f).toInt()
                    if (heightPx >= rows / 5) {
                        if (from == 0 || x == span || glyph.aspect !in .17f..1.1f || glyphs.size >= 16) return null
                        minHeight = min(minHeight, heightPx)
                        maxHeight = max(maxHeight, heightPx)
                        glyphs.add(glyph)
                    }
                }
                from = -1
            }
        }
        if (glyphs.size != 16 || minHeight < maxHeight * .75f) return null
        val result = StringBuilder(16)
        for (glyph in glyphs) {
            var first = Float.MAX_VALUE
            var second = Float.MAX_VALUE
            var digit = 0
            for (i in templates.indices) {
                var error = Float.MAX_VALUE
                for (sample in templates[i]) {
                    var mismatches = 0
                    for (j in sample.pixels.indices) if (sample.pixels[j] != glyph.pixels[j]) mismatches++
                    error = min(error, mismatches + abs(sample.aspect - glyph.aspect) * 100f)
                }
                if (error < first) {
                    second = first
                    first = error
                    digit = i
                } else second = min(second, error)
            }
            if (first > 84f || second - first < 6f) return null
            result.append(digit)
        }
        return result.toString()
    }

    private fun shape(ink: BooleanArray, width: Int, height: Int, left: Int, right: Int): Shape? {
        var l = right
        var r = left
        var t = height
        var b = 0
        for (y in 0 until height) for (x in left until right) if (ink[y * width + x]) {
            l = min(l, x)
            r = max(r, x + 1)
            t = min(t, y)
            b = max(b, y + 1)
        }
        if (l >= r || t == 0 || b == height) return null
        val pixels = BooleanArray(COLS * ROWS) { i ->
            val x = l + (2 * (i % COLS) + 1) * (r - l) / (2 * COLS)
            val y = t + (2 * (i / COLS) + 1) * (b - t) / (2 * ROWS)
            ink[y * width + x]
        }
        return Shape((r - l).toFloat() / (b - t), pixels)
    }
}
