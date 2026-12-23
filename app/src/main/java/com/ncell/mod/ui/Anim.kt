package com.ncell.mod.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Centralized 60fps pure-Kotlin animation toolkit (zero third-party deps). */
object Anim {
    val decel = DecelerateInterpolator(2.2f)
    val fastOutSlowIn = PathInterpolator(0.2f, 0f, 0f, 1f)
    /** Apple iOS UINavigationController / sheet cubic-bezier (silky deceleration even at 60Hz). */
    val iosCurve = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    /** Velvety exponential-out curve for reveals, tabs, search, and tactile press release. */
    val appleEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val overshoot = OvershootInterpolator(1.3f)
    private val heightAnims = java.util.WeakHashMap<View, ValueAnimator>()

    private fun measureExactHeight(view: View): Int {
        val parent = view.parent as? View
        val ml = (view.layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin ?: 0
        val mr = (view.layoutParams as? ViewGroup.MarginLayoutParams)?.rightMargin ?: 0
        val availW = if (parent != null && parent.width > 0) {
            (parent.width - parent.paddingLeft - parent.paddingRight - ml - mr).coerceAtLeast(1)
        } else {
            (view.resources.displayMetrics.widthPixels - ml - mr).coerceAtLeast(1)
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return view.measuredHeight
    }

    /** Smooth interruptible height + alpha accordion expand (exact width measurement, zero jump). */
    fun expand(view: View, durationMs: Long = 260L) {
        heightAnims.remove(view)?.cancel()
        view.animate().cancel()
        val targetH = measureExactHeight(view)
        if (targetH <= 0) {
            view.visibility = View.VISIBLE
            view.alpha = 1f
            return
        }
        val lp = view.layoutParams ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        val startH = if (view.visibility == View.VISIBLE && view.height > 0) view.height else 0
        lp.height = startH
        view.layoutParams = lp
        view.alpha = if (startH > 0) view.alpha else 0f
        view.visibility = View.VISIBLE

        val anim = ValueAnimator.ofInt(startH, targetH).apply {
            duration = durationMs
            interpolator = decel
            addUpdateListener { a ->
                val v = a.animatedValue as Int
                view.layoutParams.height = v
                view.alpha = (a.animatedFraction * 1.3f).coerceIn(0f, 1f)
                view.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        view.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        view.alpha = 1f
                        view.requestLayout()
                    }
                    heightAnims.remove(view)
                }
            })
        }
        heightAnims[view] = anim
        anim.start()
    }

    /** Smooth interruptible height + alpha accordion collapse. */
    fun collapse(view: View, durationMs: Long = 220L) {
        heightAnims.remove(view)?.cancel()
        view.animate().cancel()
        val startH = view.height
        if (startH <= 0 || view.visibility != View.VISIBLE) {
            view.visibility = View.GONE
            return
        }
        val anim = ValueAnimator.ofInt(startH, 0).apply {
            duration = durationMs
            interpolator = decel
            addUpdateListener { a ->
                val v = a.animatedValue as Int
                view.layoutParams.height = v
                view.alpha = (1f - a.animatedFraction * 1.3f).coerceIn(0f, 1f)
                view.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        view.visibility = View.GONE
                        view.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        view.alpha = 1f
                    }
                    heightAnims.remove(view)
                }
            })
        }
        heightAnims[view] = anim
        anim.start()
    }

    /**
     * Ensures populated list containers render cleanly at full opacity with zero
     * alpha-dip flash or vertical layout shift during tab/chip/filter swaps.
     */
    fun animateList(container: ViewGroup) {
        if (container.childCount == 0) return
        container.animate().cancel()
        container.translationY = 0f
        container.alpha = 1f
    }

    /** Smooth 360-degree spin for refresh icon buttons. */
    fun spinOnce(view: View) {
        view.animate().cancel()
        view.rotation = 0f
        view.animate().rotation(360f).setDuration(480L).setInterpolator(decel).start()
    }

    /** Smooth Apple-style lift for newly selected tab pills or icons. */
    fun pop(view: View, fromScale: Float = 0.90f) {
        view.animate().cancel()
        view.scaleX = fromScale
        view.scaleY = fromScale
        view.animate().scaleX(1f).scaleY(1f).setDuration(240L).setInterpolator(appleEase).start()
    }

    /** Smooth text color transition. */
    fun animateTextColor(tv: TextView, fromColor: Int, toColor: Int, durationMs: Long = 180L) {
        if (fromColor == toColor) {
            tv.setTextColor(toColor)
            return
        }
        ValueAnimator.ofObject(ArgbEvaluator(), fromColor, toColor).apply {
            duration = durationMs
            addUpdateListener { tv.setTextColor(it.animatedValue as Int) }
            start()
        }
    }

    /** Smooth horizontal error shake for invalid inputs or wrong OTP. */
    fun shake(view: View) {
        view.animate().cancel()
        val d = Theme.dpF(view.context, 8f)
        ObjectAnimator.ofFloat(view, View.TRANSLATION_X, 0f, -d, d, -d * 0.65f, d * 0.65f, -d * 0.3f, 0f).apply {
            duration = 360L
            start()
        }
    }

    /** Smoothly animates a container's height when its inner content changes (e.g. more/less toggle). */
    fun animateHeightChange(container: View, durationMs: Long = 240L, mutate: () -> Unit) {
        val startH = container.height
        mutate()
        if (startH <= 0) return
        val widthSpec = View.MeasureSpec.makeMeasureSpec(container.width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        container.measure(widthSpec, heightSpec)
        val endH = container.measuredHeight
        if (endH == startH || endH <= 0) return
        val lp = container.layoutParams
        lp.height = startH
        container.layoutParams = lp
        ValueAnimator.ofInt(startH, endH).apply {
            duration = durationMs
            interpolator = decel
            addUpdateListener { anim ->
                container.layoutParams.height = anim.animatedValue as Int
                container.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    container.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    container.requestLayout()
                }
            })
            start()
        }
    }
}

/**
 * Zero-layout-shift 2dp hairline bar that doubles as a top-bar divider when idle
 * and sweeps a smooth purple-pink sync beam while background data refreshes.
 */
class SyncStrip(ctx: Context) : View(ctx) {
    private val trackPaint = Paint().apply { color = Theme.DIVIDER }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private var syncing = false
    private var beamAlpha = 0f

    private val sweep = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1050L
        repeatCount = ValueAnimator.INFINITE
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener {
            val w = width.toFloat().coerceAtLeast(1f)
            matrix.setTranslate(-w * 0.45f + it.animatedFraction * (w * 1.9f), 0f)
            beamPaint.shader?.setLocalMatrix(matrix)
            invalidate()
        }
    }

    init {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Theme.dp(ctx, 2f).coerceAtLeast(2),
        )
    }

    fun setSyncing(active: Boolean) {
        if (syncing == active) return
        syncing = active
        if (active) {
            beamAlpha = 1f
            if (isAttachedToWindow && !sweep.isStarted) sweep.start()
            invalidate()
        } else {
            sweep.cancel()
            beamAlpha = 0f
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0) return
        val bw = w * 0.45f
        beamPaint.shader = LinearGradient(
            0f, 0f, bw, 0f,
            intArrayOf(0x006A2C91, 0xFF8B3BC4.toInt(), 0xFFEE3E80.toInt(), 0x00EE3E80),
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) sweep.cancel()
        else if (syncing && !sweep.isStarted) sweep.start()
    }

    override fun onDetachedFromWindow() {
        sweep.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        canvas.drawRect(0f, h - 1f.coerceAtMost(h), width.toFloat(), h, trackPaint)
        if (syncing && beamAlpha > 0f && beamPaint.shader != null) {
            canvas.drawRect(0f, 0f, width.toFloat(), h, beamPaint)
        }
    }
}

/**
 * Reusable Ncell tab bar with a smoothly sliding pink (#E91E7A) indicator bar
 * and animated active/inactive tab colors — zero rebuild flashes.
 */
class AnimatedTabBar(
    private val ctx: Context,
    private val scrollable: Boolean = false,
    private val verticalPaddingDp: Float = 11f,
    private val labelSizeSp: Float = 13.5f,
    private val inactiveColor: Int = Theme.TEXT_SECONDARY,
    private val indicatorHeightDp: Float = 2.5f,
    private val indicatorCurve: android.animation.TimeInterpolator = Anim.iosCurve,
) : FrameLayout(ctx) {

    private val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
    var accentFor: (String) -> Int = { Theme.PINK }
    private val indicator = View(ctx).apply { setBackgroundColor(Theme.PINK) }
    private val innerFrame = FrameLayout(ctx)
    private val tabViews = mutableListOf<TextView>()
    private var currentLabels: List<String> = emptyList()
    private var indicatorMotion: ValueAnimator? = null
    private var selectedIndex = 0
    private var hScroll: HorizontalScrollView? = null
    private var onSelect: ((Int) -> Unit)? = null

    init {
        setBackgroundColor(Theme.WHITE)
        val indH = Theme.dp(ctx, indicatorHeightDp).coerceAtLeast(2)
        innerFrame.addView(
            row,
            LayoutParams(
                if (scrollable) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        innerFrame.addView(
            indicator,
            LayoutParams(Theme.dp(ctx, 64f), indH, Gravity.BOTTOM or Gravity.START),
        )
        if (scrollable) {
            hScroll = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(
                    innerFrame,
                    LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            addView(hScroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            addView(innerFrame, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    fun setTabs(labels: List<String>, initialIndex: Int = 0, listener: (Int) -> Unit) {
        onSelect = listener
        val targetIdx = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        if (labels == currentLabels && tabViews.size == labels.size && labels.isNotEmpty()) {
            select(targetIdx, animate = false, notify = false)
            return
        }
        currentLabels = labels.toList()
        indicator.setBackgroundColor(accentFor(labels.getOrNull(targetIdx).orEmpty()))
        selectedIndex = targetIdx
        row.removeAllViews()
        tabViews.clear()
        val hp = Theme.dp(ctx, if (scrollable) 15f else 6f)
        val tp = Theme.dp(ctx, verticalPaddingDp)
        val bp = tp

        for ((i, label) in labels.withIndex()) {
            val active = i == selectedIndex
            val tv = Ui.tv(
                ctx,
                label,
                labelSizeSp,
                if (active) accentFor(label) else inactiveColor,
                weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR,
            ).apply {
                gravity = Gravity.CENTER
                setPadding(hp, tp, hp, bp)
                layoutParams = if (scrollable) {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                } else {
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                isClickable = true
                setOnClickListener { select(i, animate = true, notify = true) }
            }
            tabViews.add(tv)
            row.addView(tv)
        }
        post { snapIndicator(selectedIndex, animate = false) }
    }

    fun select(index: Int, animate: Boolean = true, notify: Boolean = false) {
        if (index !in tabViews.indices) return
        indicator.setBackgroundColor(accentFor(tabViews[index].text.toString()))
        val prev = selectedIndex
        selectedIndex = index
        for ((i, tv) in tabViews.withIndex()) {
            val active = i == index
            tv.typeface = Theme.font(ctx, if (active) FontWeight.MEDIUM else FontWeight.REGULAR)
            if (animate && (i == prev || i == index)) {
                Anim.animateTextColor(tv, tv.currentTextColor, if (active) accentFor(tv.text.toString()) else inactiveColor, 180L)
            } else {
                tv.setTextColor(if (active) accentFor(tv.text.toString()) else inactiveColor)
            }
        }
        post { snapIndicator(index, animate = animate) }
        if (notify && prev != index) onSelect?.invoke(index)
    }

    fun canStep(delta: Int): Boolean = (selectedIndex + delta) in tabViews.indices

    fun step(delta: Int): Boolean {
        val next = selectedIndex + delta
        if (next !in tabViews.indices) return false
        select(next, animate = true, notify = true)
        return true
    }

    /**
     * Tracks a live horizontal pager drag 1:1 between [fromIndex] and [toIndex]
     * where [fraction] is in `0f..1f`. Updates indicator x/width and blends tab label colors.
     */
    fun setDragProgress(fromIndex: Int, toIndex: Int, fraction: Float) {
        if (fromIndex !in tabViews.indices || toIndex !in tabViews.indices) return
        indicatorMotion?.cancel()
        indicatorMotion = null
        val f = fraction.coerceIn(0f, 1f)
        val fromView = tabViews[fromIndex]
        val toView = tabViews[toIndex]
        val x = fromView.left + (toView.left - fromView.left) * f
        val w = (fromView.width + (toView.width - fromView.width) * f).toInt().coerceAtLeast(1)
        indicator.translationX = x
        if (indicator.layoutParams.width != w) {
            indicator.layoutParams.width = w
            indicator.requestLayout()
        }
        val fromAccent = accentFor(fromView.text.toString())
        val toAccent = accentFor(toView.text.toString())
        val eval = ArgbEvaluator()
        fromView.setTextColor(eval.evaluate(f, fromAccent, inactiveColor) as Int)
        if (toIndex != fromIndex) {
            toView.setTextColor(eval.evaluate(f, inactiveColor, toAccent) as Int)
        }
        indicator.setBackgroundColor(eval.evaluate(f, fromAccent, toAccent) as Int)
    }

    override fun onDetachedFromWindow() {
        indicatorMotion?.end()
        indicatorMotion = null
        super.onDetachedFromWindow()
    }

    private fun snapIndicator(index: Int, animate: Boolean) {
        if (index != selectedIndex) return
        indicatorMotion?.cancel()
        indicatorMotion = null
        val target = tabViews.getOrNull(index) ?: return
        val targetX = target.left.toFloat()
        val targetW = target.width
        if (targetW <= 0) return

        // Scroll horizontally so active tab is centered if scrollable
        hScroll?.let { sv ->
            val scrollTo = (target.left + targetW / 2 - sv.width / 2).coerceAtLeast(0)
            if (animate) sv.smoothScrollTo(scrollTo, 0) else sv.scrollTo(scrollTo, 0)
        }

        if (!animate) {
            indicator.translationX = targetX
            indicator.layoutParams.width = targetW
            indicator.requestLayout()
            return
        }
        val startX = indicator.translationX
        val startW = indicator.layoutParams.width.takeIf { it > 0 } ?: targetW
        indicatorMotion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            interpolator = indicatorCurve
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                indicator.translationX = startX + (targetX - startX) * f
                indicator.layoutParams.width = (startW + (targetW - startW) * f).toInt().coerceAtLeast(1)
                indicator.requestLayout()
            }
            start()
        }
    }
}

/**
 * Pure-Kotlin 1:1 full-width side-by-side horizontal tab pager (Twitter / ViewPager2 feel).
 * - Tracks finger 1:1 across 100% of screen width with current and neighbor pages moving side-by-side.
 * - Live-syncs AnimatedTabBar indicator & colors during drag and settle.
 * - Supports velocity flicks, interruptible mid-flight grabs, lazy neighbor preview,
 *   system edge-back guard, vertical scroll / pull-to-refresh yield, and nested HorizontalScrollView yield.
 */
class SwipeTabPager(
    ctx: Context,
    private val matchHeight: Boolean = true,
) : FrameLayout(ctx) {

    var swipeEnabled: () -> Boolean = { true }
    var onPagePreview: ((Int) -> Unit)? = null
    var onPageSelected: ((Int) -> Unit)? = null
    var linkedTabBar: AnimatedTabBar? = null

    private val pages = ArrayList<View>()
    var currentIndex: Int = 0
        private set

    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private val edgeGuardPx = Theme.dpF(ctx, 28f)
    private val minFlingDistPx = Theme.dpF(ctx, 18f)
    private val minFlingVelPx = Theme.dpF(ctx, 380f)

    private var downX = 0f
    private var downY = 0f
    private var dragStartOffset = 0f
    private var dragOffset = 0f // 0f = resting on currentIndex; negative = dragging toward next (+1); positive = toward prev (-1)
    private var activeNeighbor = -1
    private var dragging = false
    private var rejected = false
    private var velocityTracker: VelocityTracker? = null
    private var settleAnim: ValueAnimator? = null

    init {
        clipChildren = true
        clipToPadding = true
    }

    fun setPages(views: List<View>, initialIndex: Int = 0) {
        settleAnim?.cancel()
        settleAnim = null
        removeAllViews()
        pages.clear()
        pages.addAll(views)
        currentIndex = initialIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        dragOffset = 0f
        activeNeighbor = -1
        for ((i, v) in pages.withIndex()) {
            (v.parent as? ViewGroup)?.removeView(v)
            v.translationX = 0f
            v.visibility = if (i == currentIndex) View.VISIBLE else View.INVISIBLE
            addView(
                v,
                LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (matchHeight) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    fun setCurrentPage(index: Int, animate: Boolean = true, notify: Boolean = false) {
        if (index !in pages.indices) return
        if (index == currentIndex && settleAnim == null && abs(dragOffset) < 0.5f) {
            if (notify) onPageSelected?.invoke(index)
            return
        }
        val w = width.toFloat()
        if (!animate || w <= 0f || !isAttachedToWindow) {
            settleAnim?.cancel()
            settleAnim = null
            val old = currentIndex
            currentIndex = index
            dragOffset = 0f
            activeNeighbor = -1
            for ((i, v) in pages.withIndex()) {
                v.translationX = 0f
                v.visibility = if (i == currentIndex) View.VISIBLE else View.INVISIBLE
            }
            if (old != currentIndex || notify) {
                linkedTabBar?.select(currentIndex, animate = false, notify = false)
                if (notify) onPageSelected?.invoke(currentIndex)
            }
            return
        }

        // Smooth full-width slide between currentIndex and target index
        settleAnim?.cancel()
        val fromIdx = currentIndex
        val dir = if (index > fromIdx) 1 else -1
        onPagePreview?.invoke(index)
        val fromPage = pages[fromIdx]
        val toPage = pages[index]
        for ((i, v) in pages.withIndex()) {
            v.visibility = if (i == fromIdx || i == index) View.VISIBLE else View.INVISIBLE
        }
        activeNeighbor = index
        val startOffset = dragOffset.coerceIn(-w, w)
        val endOffset = -dir * w
        settleAnim = ValueAnimator.ofFloat(startOffset, endOffset).apply {
            duration = 290L
            interpolator = Anim.iosCurve
            addUpdateListener { anim ->
                val off = anim.animatedValue as Float
                dragOffset = off
                fromPage.translationX = off
                toPage.translationX = off + dir * w
                val frac = (abs(off) / w).coerceIn(0f, 1f)
                linkedTabBar?.setDragProgress(fromIdx, index, frac)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    settleAnim = null
                    if (cancelled) return
                    finishCommit(fromIdx, index, notify)
                }
            })
            start()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (pages.size <= 1 || !swipeEnabled()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                rejected = width > 0 && (downX < edgeGuardPx || downX > width - edgeGuardPx)
                recycleVelocity()
                if (!rejected) {
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                }
                // Allow grabbing a page smoothly mid-settle animation
                if (settleAnim != null && !rejected) {
                    settleAnim?.cancel()
                    settleAnim = null
                    dragStartOffset = dragOffset
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                dragStartOffset = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!dragging) rejected = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (rejected) return false
                velocityTracker?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                val absDx = abs(dx)
                val absDy = abs(dy)
                if (absDy > touchSlop && absDy >= absDx) {
                    rejected = true
                    return false
                }
                if (absDx > touchSlop && absDx > absDy * 1.25f) {
                    val activePage = pages.getOrNull(currentIndex) ?: return false
                    if (canChildScrollHorizontally(activePage, downX, downY, dx)) {
                        rejected = true
                        return false
                    }
                    dragging = true
                    downX = ev.x // Start 1:1 tracking from the exact unlock point (zero initial jump!)
                    dragStartOffset = dragOffset
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                rejected = false
                recycleVelocity()
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (pages.size <= 1 || rejected) return false
        velocityTracker?.addMovement(ev)
        val w = width.toFloat().coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val rawOffset = dragStartOffset + (ev.x - downX)
                applyDragOffset(rawOffset, w)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    recycleVelocity()
                    return false
                }
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val off = dragOffset
                dragging = false
                recycleVelocity()
                settleAfterDrag(off, vx, w)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                recycleVelocity()
                settleAfterDrag(dragOffset, 0f, w)
                return false
            }
        }
        return dragging
    }

    private fun applyDragOffset(rawOffset: Float, w: Float) {
        val dir = if (rawOffset < 0f) 1 else if (rawOffset > 0f) -1 else 0
        val neighborIdx = currentIndex + dir
        val hasNeighbor = dir != 0 && neighborIdx in pages.indices

        val clamped = if (hasNeighbor) {
            rawOffset.coerceIn(-w, w)
        } else {
            // Soft edge rubber-band resistance at first / last tab
            (rawOffset * 0.22f).coerceIn(-w * 0.16f, w * 0.16f)
        }
        dragOffset = clamped

        val curPage = pages[currentIndex]
        curPage.visibility = View.VISIBLE
        curPage.translationX = clamped

        if (hasNeighbor) {
            if (activeNeighbor != neighborIdx) {
                if (activeNeighbor in pages.indices && activeNeighbor != currentIndex) {
                    pages[activeNeighbor].visibility = View.INVISIBLE
                    pages[activeNeighbor].translationX = 0f
                }
                activeNeighbor = neighborIdx
                onPagePreview?.invoke(neighborIdx)
            }
            val nPage = pages[neighborIdx]
            if (nPage.visibility != View.VISIBLE) nPage.visibility = View.VISIBLE
            nPage.translationX = clamped + dir * w
            linkedTabBar?.setDragProgress(currentIndex, neighborIdx, (abs(clamped) / w).coerceIn(0f, 1f))
        } else {
            if (activeNeighbor in pages.indices && activeNeighbor != currentIndex) {
                pages[activeNeighbor].visibility = View.INVISIBLE
                pages[activeNeighbor].translationX = 0f
                activeNeighbor = -1
            }
        }
    }

    private fun settleAfterDrag(off: Float, vx: Float, w: Float) {
        val dir = if (off < 0f) 1 else if (off > 0f) -1 else 0
        val neighborIdx = currentIndex + dir
        val hasNeighbor = dir != 0 && neighborIdx in pages.indices

        val flingMatch = hasNeighbor && abs(off) >= minFlingDistPx && abs(vx) >= minFlingVelPx && (vx * off > 0f)
        val pastThreshold = hasNeighbor && abs(off) >= w * 0.30f
        val commit = flingMatch || pastThreshold

        val fromIdx = currentIndex
        val curPage = pages[fromIdx]
        val nPage = if (hasNeighbor) pages[neighborIdx] else null
        val targetOffset = if (commit) -dir * w else 0f
        val remaining = abs(targetOffset - off)
        val dur = ((remaining / w) * 280f).toLong().coerceIn(160L, 280L)

        if (remaining < 1f) {
            if (commit) finishCommit(fromIdx, neighborIdx, notify = true)
            else finishCancel(fromIdx, neighborIdx)
            return
        }

        settleAnim?.cancel()
        settleAnim = ValueAnimator.ofFloat(off, targetOffset).apply {
            duration = dur
            interpolator = Anim.iosCurve
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                dragOffset = v
                curPage.translationX = v
                if (nPage != null) {
                    nPage.translationX = v + dir * w
                    linkedTabBar?.setDragProgress(fromIdx, neighborIdx, (abs(v) / w).coerceIn(0f, 1f))
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    settleAnim = null
                    if (cancelled) return
                    if (commit) finishCommit(fromIdx, neighborIdx, notify = true)
                    else finishCancel(fromIdx, neighborIdx)
                }
            })
            start()
        }
    }

    private fun finishCommit(oldIdx: Int, newIdx: Int, notify: Boolean) {
        currentIndex = newIdx
        dragOffset = 0f
        activeNeighbor = -1
        for ((i, v) in pages.withIndex()) {
            v.translationX = 0f
            v.visibility = if (i == newIdx) View.VISIBLE else View.INVISIBLE
        }
        linkedTabBar?.select(newIdx, animate = false, notify = false)
        if (notify) onPageSelected?.invoke(newIdx)
    }

    private fun finishCancel(stayIdx: Int, neighborIdx: Int) {
        dragOffset = 0f
        activeNeighbor = -1
        for ((i, v) in pages.withIndex()) {
            v.translationX = 0f
            v.visibility = if (i == stayIdx) View.VISIBLE else View.INVISIBLE
        }
        if (neighborIdx in pages.indices) {
            linkedTabBar?.select(stayIdx, animate = false, notify = false)
        }
    }

    private fun canChildScrollHorizontally(view: View, x: Float, y: Float, dx: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is ViewGroup) {
            val sx = view.scrollX
            val sy = view.scrollY
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                val cx = x + sx - child.left
                val cy = y + sy - child.top
                if (cx >= 0f && cx < child.width && cy >= 0f && cy < child.height) {
                    if (canChildScrollHorizontally(child, cx, cy, dx)) return true
                }
            }
        }
        val dir = if (dx < 0f) 1 else -1
        return view !== pages.getOrNull(currentIndex) && view.canScrollHorizontally(dir)
    }

    private fun recycleVelocity() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        settleAnim?.cancel()
        settleAnim = null
        recycleVelocity()
        for ((i, v) in pages.withIndex()) {
            v.translationX = 0f
            v.visibility = if (i == currentIndex) View.VISIBLE else View.INVISIBLE
        }
        super.onDetachedFromWindow()
    }
}
