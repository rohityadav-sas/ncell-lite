package com.ncell.mod.ui

import android.content.Context
import android.graphics.drawable.Drawable
import com.ncell.mod.R

enum class IconType {
    BUY_DATA, BUY_VOICE, GLOBE, CREDIT_ME, RECHARGE_OTHER, BUBBLE,
    VOUCHER, PRICE_TAG, RECEIVED, VALIDITY,
    AUTO_TOP_UP, SCHEDULED_TOP_UP,
    USAGE_WALLET, USAGE_DATA, USAGE_CALL, USAGE_SMS,
    ESIM, QUICK_SIM, CALL_DETAILS, SIREN, TOLL, PAYG, MISSED, PIN, DATA_OFF, MESSAGE,
    HOME_FILLED, HOME_OUTLINE, AVATAR, PERSON, PLANE, HELP, HEADSET,
    PACKS, RECHARGE, RECHARGE_FILLED, SERVICES, PROFILE, PROFILE_RING, PENCIL,
    SEARCH, WALLET, CHEVRON_DOWN, CHEVRON_UP, CHEVRON_LEFT, CHEVRON_RIGHT,
    CLOCK, INFO, GIFT, GIFT_COLOR, SLIDERS, CROWN, TIER_EMBLEM,
    DATA, PHONE, SMS, TRANSFER, LOAN, HISTORY, LOCATION, SIM, SHIELD,
    TRASH, CHECK, PLUS, CLOSE, REFRESH, LOGOUT,
    LINK, USAGE_BARS, BLOCK_SIM, TIER_WINGED, LOCK, COPY,
}

/**
 * Loads exact native Android VectorDrawables extracted from com.mventus.ncell.activity v8.4.0.0.
 * Zero PNG bloat (~12 KB binary compiled XML total), hardware-accelerated & crisp at any DPI.
 */
object IconDrawables {
    fun get(ctx: Context, type: IconType, color: Int = Theme.PURPLE): Drawable? {
        val (resId, preserveColors) = when (type) {
            IconType.BUY_DATA, IconType.BUY_VOICE, IconType.GLOBE, IconType.CREDIT_ME, IconType.RECHARGE_OTHER, IconType.BUBBLE,
            IconType.VOUCHER, IconType.PRICE_TAG, IconType.RECEIVED, IconType.VALIDITY,
            IconType.AUTO_TOP_UP, IconType.SCHEDULED_TOP_UP,
            IconType.USAGE_WALLET, IconType.USAGE_DATA, IconType.USAGE_CALL, IconType.USAGE_SMS,
            IconType.ESIM, IconType.QUICK_SIM, IconType.CALL_DETAILS, IconType.SIREN, IconType.TOLL, IconType.PAYG,
            IconType.MISSED, IconType.PIN, IconType.DATA_OFF, IconType.MESSAGE,
            IconType.AVATAR, IconType.PERSON, IconType.PLANE, IconType.HELP, IconType.HEADSET -> return symbol(type, color)
            IconType.HOME_FILLED -> R.drawable.ic_orig_home_fill to false
            IconType.HOME_OUTLINE -> R.drawable.ic_orig_home_line to false
            IconType.PACKS -> R.drawable.ic_orig_packs to false
            IconType.RECHARGE -> R.drawable.ic_orig_recharge_line to false
            IconType.RECHARGE_FILLED -> R.drawable.ic_orig_recharge_fill to false
            IconType.SERVICES -> R.drawable.ic_orig_services to false
            IconType.PROFILE, IconType.PROFILE_RING -> R.drawable.ic_orig_profile_ring to false
            IconType.PENCIL -> R.drawable.ic_orig_pencil to false
            IconType.SEARCH -> R.drawable.ic_orig_search to false
            IconType.WALLET -> R.drawable.ic_orig_wallet to false
            IconType.CHEVRON_DOWN -> R.drawable.ic_orig_chevron_down to false
            IconType.CHEVRON_UP -> R.drawable.ic_orig_chevron_up to false
            IconType.CHEVRON_LEFT -> R.drawable.ic_orig_chevron_left to false
            IconType.CHEVRON_RIGHT -> R.drawable.ic_orig_chevron_right to false
            IconType.CLOCK -> R.drawable.ic_orig_clock to false
            IconType.INFO -> R.drawable.ic_orig_info to false
            IconType.GIFT -> R.drawable.ic_orig_gift_mono to false
            IconType.GIFT_COLOR -> R.drawable.ic_orig_gift_color to true
            IconType.SLIDERS -> R.drawable.ic_orig_sliders to false
            IconType.CROWN -> R.drawable.ic_orig_crown to false
            IconType.TIER_EMBLEM -> R.drawable.ic_orig_tier_emblem to false
            IconType.DATA -> R.drawable.ic_orig_data to false
            IconType.PHONE -> R.drawable.ic_orig_phone to false
            IconType.SMS -> R.drawable.ic_orig_sms to false
            IconType.TRANSFER -> R.drawable.ic_orig_transfer to false
            IconType.LOAN -> R.drawable.ic_orig_saapati to true
            IconType.HISTORY -> R.drawable.ic_orig_history to false
            IconType.LOCATION -> R.drawable.ic_orig_location to false
            IconType.SIM -> R.drawable.ic_orig_sim to false
            IconType.SHIELD -> R.drawable.ic_orig_shield to false
            IconType.TRASH -> R.drawable.ic_orig_trash to false
            IconType.CHECK -> R.drawable.ic_orig_check to false
            IconType.PLUS -> R.drawable.ic_orig_plus to false
            IconType.CLOSE -> R.drawable.ic_orig_close to false
            IconType.REFRESH -> R.drawable.ic_orig_refresh to false
            IconType.LOGOUT -> R.drawable.ic_orig_logout to false
            IconType.LINK -> R.drawable.ic_orig_link to false
            IconType.USAGE_BARS -> R.drawable.ic_orig_usage_bars to false
            IconType.BLOCK_SIM -> R.drawable.ic_orig_block_sim to false
            IconType.TIER_WINGED -> R.drawable.ic_orig_tier_winged to false
            IconType.LOCK -> R.drawable.ic_orig_lock to false
            IconType.COPY -> R.drawable.ic_orig_copy to false
        }
        val d = ctx.getDrawable(resId)?.mutate() ?: return null
        if (!preserveColors) {
            d.setTint(color)
        }
        return d
    }
}

private fun symbol(icon: IconType, tint: Int): Drawable {
    var receiver: android.graphics.Path? = null
    val path = android.graphics.Path().apply {
        when (icon) {
            IconType.VOUCHER -> {
                moveTo(1f, 5f); lineTo(23f, 5f); lineTo(23f, 9f)
                cubicTo(19f, 9f, 19f, 15f, 23f, 15f)
                lineTo(23f, 19f); lineTo(1f, 19f); lineTo(1f, 15f)
                cubicTo(5f, 15f, 5f, 9f, 1f, 9f)
                close()
                moveTo(9f, 5f); lineTo(9f, 19f)
            }
            IconType.PRICE_TAG -> {
                moveTo(2f, 2f); lineTo(12f, 2f); lineTo(22f, 12f)
                lineTo(12f, 22f); lineTo(2f, 12f); close()
                addCircle(7f, 7f, 1f, android.graphics.Path.Direction.CW)
            }
            IconType.RECEIVED -> {
                moveTo(2f, 6f); lineTo(2f, 12f); lineTo(8f, 12f)
                moveTo(2f, 12f); cubicTo(8f, 2f, 22f, 7f, 22f, 17f)
            }
            IconType.VALIDITY -> {
                addArc(2f, 2f, 22f, 22f, 0f, 270f)
                moveTo(12f, 7f); lineTo(12f, 12f); lineTo(17f, 12f)
                addCircle(16f, 3f, .6f, android.graphics.Path.Direction.CW)
                addCircle(20f, 6.5f, .6f, android.graphics.Path.Direction.CW)
            }
            IconType.AUTO_TOP_UP -> {
                addArc(3.4f, 3.4f, 20.6f, 20.6f, 42f, 302f)
                moveTo(15.6f, 10f)
                lineTo(21f, 10f)
                lineTo(21f, 4.6f)
            }
            IconType.SCHEDULED_TOP_UP -> {
                addCircle(12f, 12f, 9.2f, android.graphics.Path.Direction.CW)
                moveTo(12f, 6f)
                lineTo(12f, 12f)
                lineTo(17f, 12f)
            }
            IconType.USAGE_WALLET -> {
                moveTo(18f, 3f)
                lineTo(4f, 3f)
                cubicTo(1.5f, 3f, 1.5f, 6f, 4f, 6f)
                lineTo(21f, 6f)
                lineTo(21f, 20f)
                lineTo(3f, 20f)
                quadTo(2f, 20f, 2f, 19f)
                lineTo(2f, 4.5f)
                addCircle(16.5f, 12.5f, .5f, android.graphics.Path.Direction.CW)
            }
            IconType.USAGE_DATA -> {
                moveTo(7f, 3f); lineTo(7f, 21f)
                moveTo(3.5f, 17.5f); lineTo(7f, 21f); lineTo(10.5f, 17.5f)
                moveTo(17f, 21f); lineTo(17f, 3f)
                moveTo(13.5f, 6.5f); lineTo(17f, 3f); lineTo(20.5f, 6.5f)
            }
            IconType.USAGE_SMS -> {
                moveTo(2f, 21f)
                lineTo(2f, 12f)
                cubicTo(2f, -1.5f, 22f, -1.5f, 22f, 11.6f)
                cubicTo(22f, 17f, 18f, 21f, 12f, 21f)
                close()
            }
            IconType.USAGE_CALL -> {
                moveTo(7f, 2f)
                cubicTo(-4f, 1f, 4f, 22f, 17f, 22f)
                quadTo(22f, 22f, 22f, 17f)
                lineTo(16f, 14f); lineTo(12.5f, 17f)
                quadTo(9f, 15.5f, 7f, 11.5f)
                lineTo(10f, 8f); close()
                moveTo(14f, 6f); quadTo(17f, 7f, 18f, 10f)
                moveTo(15f, 2f); quadTo(21f, 4f, 22f, 9f)
            }
            IconType.ESIM -> {
                moveTo(4.1f, 1.4f)
                lineTo(14.7f, 1.4f)
                lineTo(20.8f, 7.5f)
                lineTo(20.8f, 21.7f)
                quadTo(20.8f, 22.6f, 19.9f, 22.6f)
                lineTo(4.1f, 22.6f)
                quadTo(3.2f, 22.6f, 3.2f, 21.7f)
                lineTo(3.2f, 2.3f)
                quadTo(3.2f, 1.4f, 4.1f, 1.4f)
                close()
                addRect(6.7f, 11.1f, 17.3f, 19.1f, android.graphics.Path.Direction.CW)
                moveTo(10.2f, 14.6f)
                lineTo(10.2f, 19.1f)
                moveTo(13.8f, 14.6f)
                lineTo(13.8f, 19.1f)
            }
            IconType.QUICK_SIM -> {
                moveTo(5f, 2f); lineTo(15f, 2f); lineTo(20f, 7f); lineTo(20f, 21f)
                quadTo(20f, 22f, 19f, 22f); lineTo(5f, 22f)
                quadTo(4f, 22f, 4f, 21f); lineTo(4f, 3f); quadTo(4f, 2f, 5f, 2f)
                addRoundRect(7f, 10f, 17f, 19f, .6f, .6f, android.graphics.Path.Direction.CW)
                moveTo(7f, 13f); lineTo(17f, 13f)
                moveTo(7f, 16f); lineTo(14f, 16f); lineTo(14f, 19f)
                moveTo(10f, 16f); lineTo(10f, 19f)
                for (x in listOf(10f, 14f)) { moveTo(x, 10f); lineTo(x, 13f) }
            }
            IconType.SIREN -> {
                moveTo(3.6f, 17f)
                lineTo(3.6f, 13f)
                arcTo(3.6f, 4.6f, 20.4f, 21.4f, 180f, 180f, false)
                lineTo(20.4f, 17f)
                addRoundRect(2f, 17f, 22f, 21f, .7f, .7f, android.graphics.Path.Direction.CW)
                addArc(6.8f, 7.8f, 17.2f, 18.2f, 275f, 85f)
                moveTo(12f, 1f); lineTo(12f, 2f)
                moveTo(3f, 3.5f); lineTo(4f, 4.5f)
                moveTo(21f, 3.5f); lineTo(20f, 4.5f)
            }
            IconType.MESSAGE -> {
                moveTo(2f, 21.4f)
                lineTo(2f, 3.6f); quadTo(2f, 2.8f, 2.8f, 2.8f)
                lineTo(21f, 2.8f); quadTo(21.8f, 2.8f, 21.8f, 3.6f)
                lineTo(21.8f, 17.5f); quadTo(21.8f, 18.3f, 21f, 18.3f)
                lineTo(6.6f, 18.3f); lineTo(2.9f, 21.7f)
                quadTo(2f, 22.5f, 2f, 21.4f)
                for (x in listOf(7.3f, 11.9f, 16.5f)) {
                    moveTo(x, 10.6f); lineTo(x + .01f, 10.6f)
                    addCircle(x, 10.6f, .4f, android.graphics.Path.Direction.CW)
                }
            }
            IconType.PIN -> {
                moveTo(3f, 4f); lineTo(3f, 20f)
                for (x in listOf(11f, 20f)) {
                    moveTo(x, 8.5f); lineTo(x, 12f)
                    moveTo(x - 3.4f, 11f); lineTo(x, 12f); lineTo(x + 3.4f, 11f)
                    moveTo(x - 2f, 15f); lineTo(x, 12f); lineTo(x + 2f, 15f)
                }
            }
            IconType.DATA_OFF, IconType.PAYG -> {
                val off = icon == IconType.DATA_OFF
                if (off) {
                    moveTo(2.5f, 2.5f); lineTo(21.5f, 21.5f)
                    moveTo(8.5f, 2f); lineTo(8.5f, 8f)
                    moveTo(15.5f, 22f); lineTo(15.5f, 20.5f)
                }
                moveTo(8.5f, if (off) 13f else 2f); lineTo(8.5f, 22f); lineTo(3f, 16.5f)
                moveTo(15.5f, if (off) 15f else 22f); lineTo(15.5f, 2f); lineTo(21f, 7.5f)
            }
            IconType.BUY_DATA -> {
                moveTo(8f, 4f); lineTo(8f, 20f)
                moveTo(5f, 17f); lineTo(8f, 20f); lineTo(11f, 17f)
                moveTo(18f, 20f); lineTo(18f, 4f)
                moveTo(15f, 7f); lineTo(18f, 4f); lineTo(21f, 7f)
            }
            IconType.GLOBE -> {
                addCircle(12f, 12f, 10.5f, android.graphics.Path.Direction.CW)
                addOval(8f, 1.5f, 16f, 22.5f, android.graphics.Path.Direction.CW)
                for (y in listOf(8.5f, 15.5f)) { moveTo(2.2f, y); lineTo(21.8f, y) }
            }
            IconType.BUBBLE -> {
                moveTo(8f, 20f); lineTo(6f, 20f)
                quadTo(2f, 20f, 2f, 16f); lineTo(2f, 6f)
                quadTo(2f, 2f, 6f, 2f); lineTo(18f, 2f)
                quadTo(22f, 2f, 22f, 6f); lineTo(22f, 16f)
                quadTo(22f, 20f, 18f, 20f); lineTo(16f, 20f)
                lineTo(13f, 23f); lineTo(11f, 20f); close()
                moveTo(7f, 8f); lineTo(17f, 8f)
                moveTo(7f, 13f); lineTo(14f, 13f)
            }
            IconType.CREDIT_ME, IconType.RECHARGE_OTHER -> {
                if (icon == IconType.CREDIT_ME) {
                    moveTo(18f, 8f); lineTo(18f, 5f)
                    quadTo(18f, 2f, 15f, 2f); lineTo(5f, 2f)
                    quadTo(2f, 2f, 2f, 5f); lineTo(2f, 19f)
                    quadTo(2f, 22f, 5f, 22f); lineTo(15f, 22f)
                    quadTo(18f, 22f, 18f, 20f)
                    moveTo(8f, 5f); lineTo(12f, 5f)
                    addCircle(10f, 18f, 1.5f, android.graphics.Path.Direction.CW)
                } else {
                    addArc(1.5f, 2f, 21.5f, 22f, 0f, 270f)
                    moveTo(16f, 8f); lineTo(22f, 2f)
                    moveTo(18f, 2f); lineTo(22f, 2f); lineTo(22f, 6f)
                }
                val x = if (icon == IconType.CREDIT_ME) 15f else 7f
                moveTo(x, 10f); lineTo(x + 7f, 10f)
                moveTo(x + 4f, 10f); lineTo(x + 3f, 13f)
                moveTo(x + 1f, 13f); lineTo(x + 5f, 13f)
                quadTo(x + 8f, 13f, x + 7f, 16f)
                moveTo(x + 1f, 13f); lineTo(x + 5f, 18f)
            }
            IconType.MISSED, IconType.CALL_DETAILS, IconType.TOLL, IconType.BUY_VOICE -> {
                moveTo(6.5f, 2f)
                cubicTo(-4f, 4f, 5f, 23.3f, 17f, 22.25f)
                quadTo(21f, 22.25f, 22f, 17f)
                lineTo(16f, 14.5f); lineTo(13f, 17f)
                quadTo(9f, 15f, 7f, 11f)
                lineTo(9.5f, 8f); close()
                if (icon == IconType.MISSED || icon == IconType.TOLL) receiver = android.graphics.Path(this)
                when (icon) {
                    IconType.BUY_VOICE -> Unit
                    IconType.MISSED -> {
                        moveTo(15.3f, 3.5f); lineTo(20.7f, 8.9f)
                        moveTo(20.7f, 3.5f); lineTo(15.3f, 8.9f)
                    }
                    IconType.TOLL -> {
                        addArc(4f, 2f, 22f, 20f, 282f, 65f)
                        addArc(8f, 6f, 18f, 16f, 282f, 65f)
                    }
                    else -> { moveTo(14f, 4.5f); lineTo(21f, 4.5f); moveTo(14f, 9f); lineTo(21f, 9f) }
                }
            }
            IconType.AVATAR -> {
                val cw = android.graphics.Path.Direction.CW
                addCircle(12f, 12f, 11.55f, cw)
                addCircle(12f, 12f, 9.9f, android.graphics.Path.Direction.CCW)
                addCircle(12f, 11f, 5f, cw)
                moveTo(4f, 19f)
                quadTo(5.5f, 17.2f, 8f, 16.2f)
                quadTo(12f, 19.1f, 16f, 16.2f)
                quadTo(18.5f, 17.2f, 20f, 19f)
                quadTo(12f, 26.7f, 4f, 19f)
                close()
                offset(0.75f, 0.5f)
            }
            IconType.PERSON -> {
                addCircle(12f, 6.5f, 5f, android.graphics.Path.Direction.CW)
                addArc(3.5f, 14f, 20.5f, 30f, 180f, 180f)
            }
            IconType.PLANE -> {
                moveTo(2f, 6f)
                for ((x,y) in listOf(4 to 5, 14 to 8, 20 to 2, 23 to 2, 22 to 5, 16 to 11,
                    19 to 21, 17 to 23, 12 to 14, 7 to 18, 7 to 21, 6 to 22, 2 to 18, 3 to 17,
                    6 to 17, 10 to 12)) lineTo(x.toFloat(), y.toFloat())
                close()
            }
            IconType.HELP -> {
                addArc(2f, 3f, 21f, 22f, 0f, 280f)
                addCircle(11f, 10f, 3.5f, android.graphics.Path.Direction.CW)
                moveTo(5f, 19f)
                cubicTo(7f, 13f, 15f, 13f, 18f, 19f)
                moveTo(19f, 2f); lineTo(19f, 8f)
                moveTo(16f, 5f); lineTo(22f, 5f)
            }
            IconType.HEADSET -> {
                addArc(3f, 3f, 21f, 21f, 180f, 180f)
                addRoundRect(3f, 12f, 8f, 18f, 1f, 1f, android.graphics.Path.Direction.CW)
                addRoundRect(16f, 12f, 21f, 18f, 1f, 1f, android.graphics.Path.Direction.CW)
                moveTo(21f, 17f); quadTo(21f, 22f, 14f, 21f)
            }
            else -> error("Unsupported symbol")
        }
    }
    val stroke = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.PathShape(path, 24f, 24f)).apply {
        intrinsicWidth = 24
        intrinsicHeight = 24
        paint.color = tint
        paint.style = if (icon == IconType.PLANE || icon == IconType.AVATAR) android.graphics.Paint.Style.FILL else android.graphics.Paint.Style.STROKE
        paint.strokeWidth = when (icon) {
            IconType.VALIDITY, IconType.PRICE_TAG -> 2.3f
            IconType.BUY_DATA -> 2f
            IconType.GLOBE -> 1.45f
            IconType.CREDIT_ME -> .9f
            IconType.BUBBLE, IconType.RECHARGE_OTHER -> 1.25f
            IconType.AUTO_TOP_UP, IconType.SCHEDULED_TOP_UP -> 2.1f
            IconType.ESIM -> 1.72f
            IconType.QUICK_SIM -> .97f
            IconType.CALL_DETAILS, IconType.MISSED -> 1.7f
            IconType.SIREN, IconType.PIN, IconType.PERSON -> 1.52f
            IconType.MESSAGE -> 1.7f
            IconType.PAYG -> 2f
            IconType.DATA_OFF -> 2.22f
            else -> 1.65f
        }
        paint.strokeJoin = android.graphics.Paint.Join.ROUND
        paint.strokeCap = android.graphics.Paint.Cap.ROUND
    }
    val fillPath = when (icon) {
        // Only the contacts are shaded, leaving the card itself transparent.
        IconType.ESIM -> android.graphics.Path().apply {
            addRect(6.7f, 11.1f, 17.3f, 19.1f, android.graphics.Path.Direction.CW)
        }
        IconType.SIREN -> android.graphics.Path().apply {
            addArc(3.6f, 4.6f, 20.4f, 21.4f, 180f, 180f)
            lineTo(20.4f, 17f); lineTo(3.6f, 17f); close()
        }
        IconType.CALL_DETAILS, IconType.MISSED,
        IconType.TOLL, IconType.MESSAGE, IconType.GLOBE -> path
        else -> return stroke
    }
    val shade = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.PathShape(fillPath, 24f, 24f)).apply {
        paint.color = (tint and 0xffffff) or 0x34000000
        paint.style = android.graphics.Paint.Style.FILL
    }
    receiver?.let { outline ->
        val edge = android.graphics.Path()
        android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3.5f
            strokeJoin = android.graphics.Paint.Join.ROUND
            getFillPath(outline, edge)
        }
        edge.op(outline, android.graphics.Path.Op.INTERSECT)
        val inset = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.PathShape(edge, 24f, 24f)).apply {
            paint.color = (tint and 0xffffff) or 0x21000000
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(shade, inset, stroke))
    }
    return android.graphics.drawable.LayerDrawable(arrayOf(shade, stroke))
}
