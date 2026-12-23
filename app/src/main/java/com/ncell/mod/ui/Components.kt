package com.ncell.mod.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

object Ui {
    const val HEADER_ICON = 0xFF79737E.toInt()
    const val HEADER_CIRCLE = 0xFFF1F1F2.toInt()

    fun tv(
        ctx: Context,
        text: CharSequence = "",
        sizeSp: Float = 14f,
        color: Int = Theme.TEXT_PRIMARY,
        bold: Boolean = false,
        maxLines: Int = Int.MAX_VALUE,
        weight: FontWeight? = null,
    ): TextView = TextView(ctx).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        val resolvedWeight = weight ?: if (bold) FontWeight.SEMIBOLD else FontWeight.REGULAR
        typeface = Theme.font(ctx, resolvedWeight)
        includeFontPadding = false
        if (maxLines < Int.MAX_VALUE) {
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    fun vBox(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun hBox(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    fun spacer(ctx: Context, hDp: Float = 0f, wDp: Float = 0f): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            if (wDp > 0f) Theme.dp(ctx, wDp) else 1,
            if (hDp > 0f) Theme.dp(ctx, hDp) else 1,
        )
    }

    fun weightSpacer(ctx: Context): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }

    fun hDivider(ctx: Context, color: Int = Theme.DIVIDER): View = View(ctx).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Theme.dp(ctx, 1f).coerceAtLeast(1),
        )
    }

    fun vDivider(ctx: Context, heightDp: Float = 36f, color: Int = Theme.DIVIDER): View = View(ctx).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(
            Theme.dp(ctx, 1f).coerceAtLeast(1),
            Theme.dp(ctx, heightDp),
        )
    }

    fun iconView(
        ctx: Context,
        type: IconType,
        color: Int = Theme.PURPLE,
        sizeDp: Float = 22f,
        strokeDp: Float = 1.55f,
    ): ImageView = ImageView(ctx).apply {
        val px = Theme.dp(ctx, sizeDp)
        layoutParams = LinearLayout.LayoutParams(px, px)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageDrawable(IconDrawables.get(ctx, type, color))
    }

    fun circleIconBtn(
        ctx: Context,
        type: IconType,
        iconColor: Int = Theme.TEXT_SECONDARY,
        bgColor: Int = Theme.ICON_CIRCLE_BG,
        circleDp: Float = 38f,
        iconDp: Float = 19f,
        onClick: () -> Unit,
    ): FrameLayout = FrameLayout(ctx).apply {
        val sz = Theme.dp(ctx, circleDp)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        background = Theme.ripple(Theme.circle(ctx, bgColor))
        isClickable = true
        isFocusable = true
        attachPressScale(this)
        setOnClickListener { onClick() }
        addView(
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(IconDrawables.get(ctx, type, iconColor))
            },
            FrameLayout.LayoutParams(Theme.dp(ctx, iconDp), Theme.dp(ctx, iconDp), Gravity.CENTER),
        )
    }

    fun brandRow(app: AppNavigator, home: Boolean = false): LinearLayout {
        val ctx = app.ctx
        val toolsOffset = if (home) 0f else -Theme.dpF(ctx, 3.6f)
        return hBox(ctx).apply {
            clipToPadding = false
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 7f), Theme.dp(ctx, 16f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(
                ImageView(ctx).apply {
                    setImageResource(com.ncell.mod.R.drawable.ic_ncell_logo)
                    translationY = -Theme.dpF(ctx, 2.6f)
                    translationX = Theme.dpF(ctx, .7f)
                    scaleType = ImageView.ScaleType.FIT_START
                    layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 72f), Theme.dp(ctx, 23.5f))
                },
            )
            addView(Ui.weightSpacer(ctx))
            addView(Ui.circleIconBtn(ctx, IconType.SEARCH, 0xFF5E5966.toInt(), 0xFFF1F1F2.toInt(), 32f, 22f) {
                showGlobalSearch(app)
            }.apply { contentDescription = "Search packs"; translationY = toolsOffset + Theme.dpF(ctx, .4f) })
            addView(Ui.spacer(ctx, wDp = 15f))
            addView(Ui.circleIconBtn(ctx, IconType.AVATAR, 0xFF5B616D.toInt(), 0xFFF1F1F2.toInt(), 32f, 17.2f) {
                app.push(com.ncell.mod.ui.screens.ProfileScreen(app))
            }.apply {
                contentDescription = "My Account"
                translationY = toolsOffset + Theme.dpF(ctx, 0.4f)
            })
        }
    }

    fun headerActions(app: AppNavigator): LinearLayout = hBox(app.ctx).apply {
        translationY = -Theme.dpF(app.ctx, 0.36f)
        clipChildren = false
        clipToPadding = false
        setPadding(0, 0, Theme.dp(app.ctx, 3f), 0)
        addView(circleIconBtn(app.ctx, IconType.SEARCH, HEADER_ICON, HEADER_CIRCLE, 40f, 25.5f) {
            showGlobalSearch(app)
        }.apply { contentDescription = "Search packs" })
    }

    fun badge(
        ctx: Context,
        text: String,
        bgColor: Int,
        borderColor: Int,
        textColor: Int,
        radiusDp: Float = 13f,
    ): TextView = tv(ctx, text, 11.5f, textColor, weight = FontWeight.MEDIUM).apply {
        background = Theme.roundRect(ctx, bgColor, radiusDp, borderColor, 1f)
        setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 3f), Theme.dp(ctx, 10f), Theme.dp(ctx, 3f))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    fun primaryButton(
        ctx: Context,
        label: String,
        bgColor: Int = Theme.PURPLE,
        radiusDp: Float = 12f,
        heightDp: Float = 46f,
        onClick: () -> Unit,
    ): TextView = tv(ctx, label, 15f, Theme.WHITE, weight = FontWeight.MEDIUM).apply {
        gravity = Gravity.CENTER
        background = Theme.ripple(Theme.roundRect(ctx, bgColor, radiusDp), 0x33FFFFFF)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Theme.dp(ctx, heightDp),
        )
        isClickable = true
        isFocusable = true
        attachPressScale(this)
        setOnClickListener { onClick() }
    }

    fun card(
        ctx: Context,
        fill: Int = Theme.WHITE,
        radiusDp: Float = 16f,
        borderColor: Int = Theme.CARD_BORDER,
        padDp: Float = 16f,
        elevationDp: Float = 2f,
    ): LinearLayout = vBox(ctx).apply {
        background = Theme.roundRect(ctx, fill, radiusDp, borderColor, 1f)
        if (elevationDp > 0f) {
            elevation = Theme.dpF(ctx, elevationDp)
            applySoftShadow(this)
        }
        val p = Theme.dp(ctx, padDp)
        setPadding(p, p, p, p)
    }

    /** Soft lavender-neutral shadow halo (matches original React Native iOS/Android card elevation). */
    fun applySoftShadow(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.outlineSpotShadowColor = 0x26672D91
            view.outlineAmbientShadowColor = 0x16672D91
        }
    }

    /** Dashed hairline divider matching Confirm Purchase Payment Summary (09_help_tab.png). */
    fun dashedDivider(ctx: Context, color: Int = Theme.DIVIDER): View = View(ctx).apply {
        val gd = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.LINE
            setStroke(
                Theme.dp(ctx, 1f).coerceAtLeast(1),
                color,
                Theme.dpF(ctx, 4f),
                Theme.dpF(ctx, 3f),
            )
        }
        background = gd
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Theme.dp(ctx, 2f),
        )
    }

    fun outlinedInput(
        ctx: Context,
        hint: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        maxLength: Int = 64,
        center: Boolean = false,
    ): EditText = EditText(ctx).apply {
        this.hint = hint
        this.inputType = inputType
        textSize = 15f
        typeface = Theme.font(ctx, FontWeight.REGULAR)
        setTextColor(Theme.TEXT_PRIMARY)
        setHintTextColor(Theme.TEXT_MUTED)
        gravity = if (center) Gravity.CENTER else (Gravity.CENTER_VERTICAL or Gravity.START)
        background = Theme.roundRect(ctx, Theme.WHITE, 10f, Theme.INPUT_BORDER, 1f)
        val hp = Theme.dp(ctx, 14f)
        val vp = Theme.dp(ctx, 12f)
        setPadding(hp, vp, hp, vp)
        filters = arrayOf(InputFilter.LengthFilter(maxLength))
        minHeight = Theme.dp(ctx, 48f)
    }

    /** Standard sub-screen top bar matching Ncell ("<  Title" with optional right action). */
    fun topBar(
        ctx: Context,
        title: String,
        onBack: (() -> Unit)?,
        rightAction: View? = null,
    ): LinearLayout = hBox(ctx).apply {
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Theme.WHITE)
        val hp = Theme.dp(ctx, 12f)
        val vp = Theme.dp(ctx, 8f)
        setPadding(hp, vp, hp, vp)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Theme.dp(ctx, 56f),
        )
        if (onBack != null) {
            addView(
                FrameLayout(ctx).apply {
                    val sz = Theme.dp(ctx, 36f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                        marginEnd = Theme.dp(ctx, 7f)
                    }
                    background = Theme.ripple(Theme.circle(ctx, 0x00000000))
                    isClickable = true
                    setOnClickListener { onBack() }
                    addView(
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            translationX = -Theme.dpF(ctx, 5.4f)
                            setImageDrawable(IconDrawables.get(ctx, IconType.CHEVRON_LEFT, Theme.TEXT_SECONDARY))
                        },
                        FrameLayout.LayoutParams(Theme.dp(ctx, 20f), Theme.dp(ctx, 20f), Gravity.CENTER),
                    )
                },
            )
        }
        addView(
            tv(ctx, title, 17.8f, 0xFF000000.toInt(), weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (onBack == null) marginStart = Theme.dp(ctx, 4f)
                }
            },
        )
        if (rightAction != null) addView(rightAction)
    }

    /** Subtle tactile press feedback for native buttery smoothness. */
    fun attachPressScale(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.968f).scaleY(0.968f).setDuration(110L).setInterpolator(Anim.appleEase).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(Anim.appleEase).start()
            }
            false
        }
    }

    fun spinnerView(ctx: Context, minHeightDp: Float = 160f): FrameLayout = FrameLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        minimumHeight = Theme.dp(ctx, minHeightDp)
        val spinSz = Theme.dp(ctx, 36f)
        addView(
            ProgressBar(ctx).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.PURPLE)
                contentDescription = "Loading"
            },
            FrameLayout.LayoutParams(spinSz, spinSz, Gravity.CENTER),
        )
    }

    fun syncStrip(ctx: Context): SyncStrip = SyncStrip(ctx)

    fun emptyView(ctx: Context, message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null): LinearLayout =
        vBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER
            val p = Theme.dp(ctx, 28f)
            setPadding(p, p, p, p)
            if (actionLabel != null && onAction != null) {
                val badgeSz = Theme.dp(ctx, 42f)
                val isz = Theme.dp(ctx, 20f)
                addView(FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                    background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 12f)
                    addView(iconView(ctx, IconType.INFO, Theme.PURPLE, 20f), FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
                })
                addView(spacer(ctx, 12f))
            }
            addView(tv(ctx, message, 14f, Theme.TEXT_SECONDARY).apply {
                gravity = Gravity.CENTER
                setLineSpacing(Theme.dpF(ctx, 2f), 1f)
            })
            if (actionLabel != null && onAction != null) {
                addView(spacer(ctx, 14f))
                addView(
                    primaryButton(ctx, actionLabel, Theme.PURPLE, 10f, 40f, onAction).apply {
                        layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 140f), Theme.dp(ctx, 40f))
                    },
                )
            }
        }

    fun errorCard(ctx: Context, message: String, minHeightDp: Float = 0f, onRetry: () -> Unit): LinearLayout =
        card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.DIVIDER, padDp = 0f, elevationDp = 0f).apply {
            if (minHeightDp > 0f) minimumHeight = Theme.dp(ctx, minHeightDp)
            gravity = Gravity.CENTER
            addView(emptyView(ctx, message, "Retry", onRetry).apply {
                val hp = Theme.dp(ctx, 20f)
                val vp = Theme.dp(ctx, 18f)
                setPadding(hp, vp, hp, vp)
            })
        }

    fun toast(ctx: Context, msg: String) {
        Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_SHORT).show()
    }
}

/** Zero-dependency pure-Kotlin wrapping flow layout for filter pill grids (Pack Filter sheet). */
class FlowLayout(
    ctx: Context,
    private val hGapDp: Float = 8f,
    private val vGapDp: Float = 8f,
) : ViewGroup(ctx) {
    private val hGap = Theme.dp(ctx, hGapDp)
    private val vGap = Theme.dp(ctx, vGapDp)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val childWSpec = MeasureSpec.makeMeasureSpec(maxW.coerceAtLeast(0), MeasureSpec.AT_MOST)
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(childWSpec, childHSpec)
            val cw = c.measuredWidth
            val ch = c.measuredHeight
            if (x > 0 && x + cw > maxW) {
                x = 0
                y += rowH + vGap
                rowH = 0
            }
            x += cw + hGap
            if (ch > rowH) rowH = ch
        }
        val totalH = paddingTop + paddingBottom + y + rowH
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(totalH, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = (r - l) - paddingLeft - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val cw = c.measuredWidth
            val ch = c.measuredHeight
            if (x > paddingLeft && (x - paddingLeft) + cw > maxW) {
                x = paddingLeft
                y += rowH + vGap
                rowH = 0
            }
            c.layout(x, y, x + cw, y + ch)
            x += cw + hGap
            if (ch > rowH) rowH = ch
        }
    }
}
