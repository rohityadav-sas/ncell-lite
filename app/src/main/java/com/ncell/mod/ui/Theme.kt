package com.ncell.mod.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue

enum class FontWeight {
    REGULAR,
    MEDIUM,
    SEMIBOLD,
    BOLD,
}

object Theme {
    const val PURPLE = 0xFF672D91.toInt()
    const val PURPLE_DARK = 0xFF532177.toInt()
    const val PURPLE_LIGHT = 0xFF8B5EB0.toInt()
    const val PINK = 0xFFE91E7A.toInt()
    const val PINK_BADGE = 0xFFDD2C7A.toInt()
    const val PINK_SOFT = 0xFFFCE4EF.toInt()
    const val LAVENDER_BG = 0xFFF2ECF9.toInt()
    const val LAVENDER_CARD = 0xFFF5EEFC.toInt()
    const val LAVENDER_GRAD_END = 0xFFEDE1FA.toInt()
    const val PAGE_BG = 0xFFF7F7FA.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val CARD_BORDER = 0xFFECE9F3.toInt()
    const val DIVIDER = 0xFFEEEEF3.toInt()
    const val INPUT_BORDER = 0xFFD4D4DC.toInt()
    const val ICON_CIRCLE_BG = 0xFFF2F2F5.toInt()
    const val SHIMMER_BG = 0xFFE6ECF2.toInt()

    const val TEXT_PRIMARY = 0xFF17171B.toInt()
    const val TEXT_SECONDARY = 0xFF5A5D66.toInt()
    const val TEXT_MUTED = 0xFF8C909A.toInt()

    const val GREEN_BG = 0xFFEBF7ED.toInt()
    const val GREEN_BORDER = 0xFF9CD4A4.toInt()
    const val GREEN_TEXT = 0xFF2B7A34.toInt()
    const val GREEN_CHECK = 0xFF1F8E3D.toInt()

    const val CREAM_BG = 0xFFFFF8E5.toInt()
    const val CREAM_BORDER = 0xFFF3D587.toInt()
    const val CREAM_TEXT = 0xFF8A6B10.toInt()

    const val RED = 0xFFD32F2F.toInt()
    const val RED_BG = 0xFFFFEBEE.toInt()

    const val BRONZE_START = 0xFFB87021.toInt()
    const val BRONZE_END = 0xFFA45F16.toInt()
    const val SILVER_START = 0xFF7B8794.toInt()
    const val SILVER_END = 0xFFAAB4BE.toInt()
    const val GOLD_START = 0xFFC9901A.toInt()
    const val GOLD_END = 0xFFF3BC51.toInt()
    const val PLATINUM_START = 0xFF3E3A5A.toInt()
    const val PLATINUM_END = 0xFF6C6691.toInt()

    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val semiBold = if (android.os.Build.VERSION.SDK_INT >= 28)
        Typeface.create(Typeface.DEFAULT, 600, false) else medium

    fun font(@Suppress("UNUSED_PARAMETER") ctx: Context, weight: FontWeight = FontWeight.REGULAR): Typeface =
        when (weight) {
            FontWeight.REGULAR -> Typeface.DEFAULT
            FontWeight.MEDIUM -> medium
            FontWeight.SEMIBOLD -> semiBold
            FontWeight.BOLD -> Typeface.DEFAULT_BOLD
        }

    fun dp(ctx: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun dpF(ctx: Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    fun roundRect(
        ctx: Context,
        fill: Int,
        radiusDp: Float = 16f,
        strokeColor: Int = 0,
        strokeDp: Float = 0f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dpF(ctx, radiusDp)
        if (strokeColor != 0 && strokeDp > 0f) {
            setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun topRoundRect(
        ctx: Context,
        fill: Int,
        radiusDp: Float = 22f,
    ): GradientDrawable {
        val r = dpF(ctx, radiusDp)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    /** Flush top-left attached card pill (rounded TL/TR/BR, square BL) matching original Ncell pack & offer badges. */
    fun tabBadgeRect(
        ctx: Context,
        startColor: Int,
        endColor: Int = startColor,
        radiusDp: Float = 8f,
    ): GradientDrawable {
        val r = dpF(ctx, radiusDp)
        return GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(r, r, r, r, r, r, 0f, 0f)
        }
    }

    fun gradientRect(
        ctx: Context,
        startColor: Int,
        endColor: Int,
        radiusDp: Float = 16f,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM,
        strokeColor: Int = 0,
        strokeDp: Float = 0f,
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(startColor, endColor)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(ctx, radiusDp)
        if (strokeColor != 0 && strokeDp > 0f) {
            setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun circle(
        ctx: Context,
        fill: Int,
        strokeColor: Int = 0,
        strokeDp: Float = 0f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (strokeColor != 0 && strokeDp > 0f) {
            setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun ripple(content: Drawable, rippleColor: Int = 0x1A672D91): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, content)

    fun tierGradient(ctx: Context, tierName: String): GradientDrawable {
        val t = tierName.uppercase()
        val (s, e) = when {
            t.contains("PLAT") -> PLATINUM_START to PLATINUM_END
            t.contains("GOLD") -> GOLD_START to GOLD_END
            t.contains("SILV") -> SILVER_START to SILVER_END
            else -> BRONZE_START to BRONZE_END
        }
        return gradientRect(ctx, s, e, 20f, GradientDrawable.Orientation.LEFT_RIGHT)
    }
}
