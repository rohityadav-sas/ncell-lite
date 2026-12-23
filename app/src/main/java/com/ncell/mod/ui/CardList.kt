package com.ncell.mod.ui

import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView

/** Packs and Gift both place their list box directly inside a vertical ScrollView. */
internal fun <T> LinearLayout.addCards(items: List<T>, gap: Float, card: (T) -> View) {
    val viewport = parent as ScrollView
    val rows = object : LinearLayout(context), Runnable, ViewTreeObserver.OnScrollChangedListener {
        private val spacing = Theme.dp(context, gap)
        var next = 0
        private var watching = false
        private var lastScroll = 0L
        private var pending = false

        init { orientation = VERTICAL }

        fun append() {
            val params = LinearLayout.LayoutParams(-1, -2)
            if (next > 0) params.topMargin = spacing
            addView(card(items[next++]), params)
        }

        // Scroll callbacks run during traversal. Post construction after that frame.
        // Keep a larger reserve at rest and only refill mid-fling when nearly empty.
        override fun onScrollChanged() {
            if (!watching) return
            lastScroll = android.os.SystemClock.uptimeMillis()
            schedule()
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (changed) schedule()
        }

        private fun schedule() {
            if (watching && !pending && bottom - viewport.scrollY < viewport.height * 4) {
                pending = true
                post(this)
            }
        }

        override fun run() {
            pending = false
            if (!watching) return
            val remaining = bottom - viewport.scrollY
            val height = viewport.height
            if (remaining >= height * 4) return
            val quietIn = lastScroll + 100L - android.os.SystemClock.uptimeMillis()
            if (quietIn > 0 && remaining > height * 2) {
                pending = true
                postDelayed(this, quietIn)
                return
            }
            append()
            if (next == items.size) stopWatching()
        }

        private fun stopWatching() {
            if (!watching) return
            watching = false
            viewTreeObserver.removeOnScrollChangedListener(this)
            removeCallbacks(this)
            pending = false
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (!isVisible) stopWatching()
            else if (!watching && next < items.size) {
                watching = true
                viewTreeObserver.addOnScrollChangedListener(this)
                pending = true
                postDelayed(this, 180L)
            }
        }

        override fun onDetachedFromWindow() {
            stopWatching()
            super.onDetachedFromWindow()
        }
    }
    repeat(minOf(items.size, 6)) { rows.append() }
    addView(rows)
}
