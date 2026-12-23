package com.ncell.mod.ui.screens

import android.graphics.Path
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.Theme

internal fun contactPicker(app: AppNavigator, input: EditText): FrameLayout {
    val ctx = app.ctx
    return FrameLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 40f), -1)
        contentDescription = "Choose a phone number"
        isFocusable = true
        setOnClickListener { app.choosePhoneNumber(input) }
        val page = Path().apply {
            addCircle(12f, 9f, 3.2f, Path.Direction.CW)
            addArc(7.5f, 12f, 16.5f, 18f, 180f, 180f)
            lineTo(16.5f, 17f); lineTo(7.5f, 17f); close()
            for (y in listOf(6f, 11f, 16f)) addRoundRect(0f, y, 3f, y+2f, 1f, 1f, Path.Direction.CW)
        }
        addView(ImageView(ctx).apply {
            background = Theme.gradientRect(ctx, 0xFF9861AF.toInt(), 0xFF682C91.toInt(), 1f)
            setImageDrawable(ShapeDrawable(PathShape(page, 20f, 24f)).apply { paint.color = Theme.WHITE
                intrinsicWidth = Theme.dp(ctx, 21.5f)
                intrinsicHeight = Theme.dp(ctx, 25.1f) })
        }, FrameLayout.LayoutParams(Theme.dp(ctx, 21.5f), Theme.dp(ctx, 25.1f), Gravity.CENTER))
    }
}
