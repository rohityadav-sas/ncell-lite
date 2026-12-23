package com.ncell.mod.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin 1:1 replica of AOSP androidx.swiperefreshlayout.widget.SwipeRefreshLayout
 * and CircularProgressDrawable (used by React Native RefreshControl in com.mventus.ncell.activity).
 * Zero third-party dependencies, zero requestLayout() during pull/spin, full 165Hz VSync support.
 */
class SwipeRefreshView(
    ctx: Context,
    private val contentView: View,
    private val scrollTarget: View = contentView,
    private val onRefresh: () -> Unit,
) : FrameLayout(ctx) {

    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val circleSizePx = Theme.dp(ctx, 40f)
    private val initialOffsetTop = -circleSizePx.toFloat()
    private val totalDragDistance = Theme.dpF(ctx, 64f)
    private val slingshotDistance = Theme.dpF(ctx, 64f)
    private val restingOffsetY = slingshotDistance - circleSizePx.toFloat()
    private val dragRate = 1.0f // Matches AOSP SwipeRefreshLayout.onNestedScroll (1.0x unconsumed dy)

    private val spinnerBadge: FrameLayout
    private val ringView: MaterialSpinnerRing

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var initialDownX = 0f
    private var initialDownY = 0f
    private var initialMotionY = 0f
    private var isBeingDragged = false
    private var isRefreshing = false

    private var offsetAnim: ValueAnimator? = null
    private var scaleAnim: ValueAnimator? = null

    init {
        clipChildren = true
        clipToPadding = true

        addView(
            contentView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        ringView = MaterialSpinnerRing(ctx)
        spinnerBadge = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFAFAFA.toInt())
            }
            elevation = Theme.dpF(ctx, 6f)
            translationZ = Theme.dpF(ctx, 6f)
            translationY = initialOffsetTop
            visibility = View.INVISIBLE
            addView(ringView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        addView(
            spinnerBadge,
            LayoutParams(circleSizePx, circleSizePx, Gravity.TOP or Gravity.CENTER_HORIZONTAL),
        )
    }

    fun finishRefresh() {
        if (!isRefreshing) return
        isRefreshing = false
        if (visibleToUser) scaleDownAndHide() else resetBadge()
    }

    private var visibleToUser = false

    private fun resetBadge() {
        cancelBadgeAnims()
        ringView.stopSpin()
        spinnerBadge.visibility = View.INVISIBLE
        spinnerBadge.translationY = initialOffsetTop
        spinnerBadge.scaleX = 1f
        spinnerBadge.scaleY = 1f
        isBeingDragged = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        if (!isVisible) resetBadge()
        else if (isRefreshing) {
            spinnerBadge.translationY = restingOffsetY
            spinnerBadge.visibility = View.VISIBLE
            ringView.startSpin()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        // Every refresh container owns a vertical ScrollView. A gesture that
        // starts inside the list stays with it even if a fling reaches the top.
        if (!isEnabled || isRefreshing || scrollTarget.canScrollVertically(-1)) {
            activePointerId = MotionEvent.INVALID_POINTER_ID
            isBeingDragged = false
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                isBeingDragged = false
                initialDownX = ev.x
                initialDownY = ev.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val dx = ev.getX(idx) - initialDownX
                val dy = ev.getY(idx) - initialDownY
                if (dy > touchSlop && dy > abs(dx) && !isBeingDragged) {
                    initialMotionY = initialDownY + touchSlop
                    isBeingDragged = true
                    cancelBadgeAnims()
                    ringView.stopSpin()
                    spinnerBadge.scaleX = 1f
                    spinnerBadge.scaleY = 1f
                    spinnerBadge.visibility = View.VISIBLE
                }
            }
            MotionEvent.ACTION_POINTER_UP -> onSecondaryPointerUp(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isBeingDragged = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return isBeingDragged
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled || isRefreshing) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                isBeingDragged = false
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val y = ev.getY(idx)
                val overscrollTop = (y - initialMotionY) * dragRate
                if (isBeingDragged) {
                    if (overscrollTop > 0f) {
                        moveSpinner(overscrollTop)
                    } else {
                        spinnerBadge.translationY = initialOffsetTop
                        return false
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = ev.actionIndex
                if (idx >= 0) activePointerId = ev.getPointerId(idx)
            }
            MotionEvent.ACTION_POINTER_UP -> onSecondaryPointerUp(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = ev.findPointerIndex(activePointerId)
                val overscrollTop = if (idx >= 0) (ev.getY(idx) - initialMotionY) * dragRate else 0f
                isBeingDragged = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (ev.actionMasked == MotionEvent.ACTION_UP && overscrollTop > totalDragDistance) {
                    triggerRefresh()
                } else {
                    animateOffsetTo(initialOffsetTop, 200L) {
                        ringView.stopSpin()
                        spinnerBadge.visibility = View.INVISIBLE
                    }
                }
                return false
            }
        }
        return true
    }

    private fun onSecondaryPointerUp(ev: MotionEvent) {
        val pointerIndex = ev.actionIndex
        val pointerId = ev.getPointerId(pointerIndex)
        if (pointerId == activePointerId) {
            val newIndex = if (pointerIndex == 0) 1 else 0
            activePointerId = ev.getPointerId(newIndex)
        }
    }

    /** Exact AOSP SwipeRefreshLayout.moveSpinner rubber-band slingshot physics. */
    private fun moveSpinner(overscrollTop: Float) {
        val originalDragPercent = overscrollTop / totalDragDistance
        val dragPercent = min(1f, abs(originalDragPercent))
        val adjustedPercent = max(dragPercent - 0.4f, 0f) * 5f / 3f
        val extraOS = abs(overscrollTop) - totalDragDistance
        val tensionSlingshotPercent = max(0f, min(extraOS, slingshotDistance * 2f) / slingshotDistance)
        val t4 = tensionSlingshotPercent / 4f
        val tensionPercent = (t4 - t4 * t4) * 2f
        val extraMove = slingshotDistance * tensionPercent * 2f

        val targetY = initialOffsetTop + (slingshotDistance * dragPercent + extraMove)
        spinnerBadge.translationY = targetY

        val strokeStart = adjustedPercent * 0.8f
        val endTrim = min(0.8f, strokeStart)
        val arrowScale = min(1f, adjustedPercent)
        val rotation = (-0.25f + 0.4f * adjustedPercent + tensionPercent * 2f) * 0.5f
        val alpha = if (overscrollTop >= totalDragDistance) {
            255
        } else {
            (76 + ((255 - 76) * min(1f, adjustedPercent))).toInt().coerceIn(76, 255)
        }
        ringView.setPullState(
            endTrim = endTrim,
            rotationTurns = rotation,
            arrowScale = arrowScale,
            alpha = alpha,
        )
    }

    private fun triggerRefresh() {
        // Hand off loading feedback immediately to the screen's hairline SyncStrip
        // instead of hanging a continuous floating spinner over the content.
        scaleDownAndHide()
        onRefresh()
    }

    private fun animateOffsetTo(targetY: Float, durationMs: Long, onEnd: () -> Unit) {
        offsetAnim?.cancel()
        val startY = spinnerBadge.translationY
        if (abs(targetY - startY) < 0.5f) {
            spinnerBadge.translationY = targetY
            onEnd()
            return
        }
        offsetAnim = ValueAnimator.ofFloat(startY, targetY).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { spinnerBadge.translationY = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) onEnd()
                }
            })
            start()
        }
    }

    private fun scaleDownAndHide() {
        cancelBadgeAnims()
        scaleAnim = ValueAnimator.ofFloat(spinnerBadge.scaleX, 0f).apply {
            duration = 150L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val s = it.animatedValue as Float
                spinnerBadge.scaleX = s
                spinnerBadge.scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        scaleAnim = null
                        resetBadge()
                    }
                }
            })
            start()
        }
    }

    private fun cancelBadgeAnims() {
        offsetAnim?.cancel()
        scaleAnim?.cancel()
        offsetAnim = null
        scaleAnim = null
    }

    override fun onDetachedFromWindow() {
        visibleToUser = false
        resetBadge()
        super.onDetachedFromWindow()
    }
}

private class MaterialSpinnerRing(ctx: Context) : View(ctx) {
    private val centerRadius = Theme.dpF(ctx, 7.5f)
    private val strokeWidthPx = Theme.dpF(ctx, 2.5f)
    private val arrowW = Theme.dpF(ctx, 10f)
    private val arrowH = Theme.dpF(ctx, 5f)
    private val materialInterp = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        strokeWidth = strokeWidthPx
        color = Color.BLACK
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val arcBounds = RectF()
    private val arrowPath = Path()

    private var startTrim = 0f
    private var endTrim = 0f
    private var ringRotation = 0f
    private var groupRotation = 0f
    private var arrowScale = 0f
    private var ringAlpha = 255
    private var spinning = false

    private var baseStartTrim = 0f
    private var baseRotation = 0f
    private var rotationCount = 0f
    private var spinAnimator: ValueAnimator? = null

    fun setPullState(endTrim: Float, rotationTurns: Float, arrowScale: Float, alpha: Int) {
        if (spinning) return
        this.startTrim = 0f
        this.endTrim = endTrim
        this.ringRotation = rotationTurns
        this.groupRotation = 0f
        this.arrowScale = arrowScale
        this.ringAlpha = alpha
        invalidate()
    }

    fun startSpin() {
        if (spinning) return
        spinning = true
        arrowScale = 0f
        ringAlpha = 255
        baseStartTrim = 0f
        baseRotation = ringRotation
        rotationCount = 0f

        spinAnimator?.cancel()
        spinAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1332L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                applySpinFrame(a.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationRepeat(animation: Animator) {
                    baseStartTrim = endTrim
                    baseRotation = ringRotation
                    rotationCount = (rotationCount + 1f) % 5f
                }
            })
            start()
            // Start at 22% into first cycle so arc is immediately visible like AOSP (never a 1px dot)
            currentPlayTime = 290L
        }
    }

    fun stopSpin() {
        spinning = false
        spinAnimator?.cancel()
        spinAnimator = null
    }

    private fun applySpinFrame(t: Float) {
        val minArc = 0.05f
        val maxArc = 0.8f
        val shrinkOffset = 0.5f

        val start: Float
        val end: Float
        if (t < shrinkOffset) {
            val scaled = t / shrinkOffset
            start = baseStartTrim
            end = baseStartTrim + (maxArc - minArc) * materialInterp.getInterpolation(scaled) + minArc
        } else {
            val scaled = (t - shrinkOffset) / (1f - shrinkOffset)
            end = baseStartTrim + maxArc
            start = end - ((maxArc - minArc) * (1f - materialInterp.getInterpolation(scaled)) + minArc)
        }
        startTrim = start
        endTrim = end
        ringRotation = baseRotation + 0.21f * t
        groupRotation = 216f * (t + rotationCount)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        arcBounds.set(cx - centerRadius, cy - centerRadius, cx + centerRadius, cy + centerRadius)

        arcPaint.alpha = ringAlpha
        arrowPaint.alpha = ringAlpha

        val startAngle = (startTrim + ringRotation) * 360f - 90f
        val endAngle = (endTrim + ringRotation) * 360f - 90f
        val sweepAngle = endAngle - startAngle

        canvas.save()
        canvas.rotate(groupRotation, cx, cy)
        if (abs(sweepAngle) > 0.5f) {
            canvas.drawArc(arcBounds, startAngle, sweepAngle, false, arcPaint)
        }
        if (arrowScale > 0.01f) {
            arrowPath.reset()
            arrowPath.moveTo(0f, 0f)
            arrowPath.lineTo(arrowW * arrowScale, 0f)
            arrowPath.lineTo(arrowW * arrowScale * 0.5f, arrowH * arrowScale)
            arrowPath.close()

            canvas.save()
            canvas.rotate(startAngle + sweepAngle, cx, cy)
            val tx = cx + centerRadius - (arrowW * arrowScale * 0.5f)
            val ty = cy + (strokeWidthPx * 0.35f)
            canvas.translate(tx, ty)
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()
        }
        canvas.restore()
    }
}
