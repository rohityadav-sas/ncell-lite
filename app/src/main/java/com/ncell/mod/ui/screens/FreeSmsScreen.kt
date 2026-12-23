package com.ncell.mod.ui.screens

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SyncStrip
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui

/** Clean, modern Free SMS screen with quota summary card and unified form styling. */
class FreeSmsScreen(app: AppNavigator) : Screen(app) {

    private lateinit var syncStrip: SyncStrip
    private lateinit var segRow: LinearLayout
    private lateinit var countTv: TextView
    private var busy = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Free SMS", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        val body = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            val hp = Theme.dp(ctx, 15f)
            setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 26f))
        }

        // 1. Clean Daily Quota Summary Card
        val quotaCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
            addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                addView(
                    Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(Ui.tv(ctx, "Daily Free SMS", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                        addView(Ui.spacer(ctx, 2f))
                        addView(Ui.tv(ctx, "Ncell to Ncell · resets every midnight", 12f, Theme.TEXT_SECONDARY))
                    },
                )
                countTv = Ui.tv(ctx, "-- / 10", 16f, Theme.PURPLE, weight = FontWeight.SEMIBOLD).apply {
                    background = Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 10f)
                    setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 4.5f), Theme.dp(ctx, 10f), Theme.dp(ctx, 4.5f))
                }
                addView(countTv)
            })
            addView(Ui.spacer(ctx, 12f))
            segRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 6f))
            }
            addView(segRow)
        }
        body.addView(quotaCard)
        val cachedBal = app.store.activeMsisdnHint()?.let { app.store.readCache(it, "balance") }
        val initRem = parseFreeSmsCount(cachedBal)
        renderQuota(initRem ?: 10, 10)
        body.addView(Ui.spacer(ctx, 12f))

        // 2. Clean Message Composer Card
        val formCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 15f, elevationDp = 1f)
        formCard.addView(Ui.tv(ctx, "Recipient Ncell Number", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        formCard.addView(Ui.spacer(ctx, 7f))

        val numWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 48f))
            setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 8f), 0)
        }
        val numInput = EditText(ctx).apply {
            hint = "98XXXXXXXX"
            inputType = InputType.TYPE_CLASS_PHONE
            textSize = 15f
            typeface = Theme.font(ctx, FontWeight.MEDIUM)
            setTextColor(Theme.TEXT_PRIMARY)
            setHintTextColor(Theme.TEXT_MUTED)
            background = null
            maxLines = 1
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        numWrap.addView(numInput)
        numWrap.addView(contactPicker(app, numInput))
        formCard.addView(numWrap)
        formCard.addView(Ui.spacer(ctx, 14f))

        val charCountTv = Ui.tv(ctx, "0 / 160", 12f, Theme.TEXT_MUTED, weight = FontWeight.MEDIUM)
        formCard.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(
                Ui.tv(ctx, "Message", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(charCountTv)
        })
        formCard.addView(Ui.spacer(ctx, 7f))

        val msgInput = Ui.outlinedInput(
            ctx,
            "Type your message...",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            160,
        ).apply {
            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
            gravity = Gravity.TOP or Gravity.START
            textSize = 14.5f
            setHintTextColor(Theme.TEXT_MUTED)
            setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 14f), Theme.dp(ctx, 12f))
            minHeight = Theme.dp(ctx, 112f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val len = s?.length ?: 0
                    charCountTv.text = "$len / 160"
                    charCountTv.setTextColor(if (len >= 150) 0xFFD81B60.toInt() else Theme.TEXT_MUTED)
                }
            })
        }
        formCard.addView(msgInput)
        formCard.addView(Ui.spacer(ctx, 18f))

        formCard.addView(
            Ui.primaryButton(ctx, "Send Free SMS", Theme.PURPLE, 12f, 48f) {
                if (busy) return@primaryButton
                val dest = numInput.text.toString().trim()
                val text = msgInput.text.toString().trim()
                if (dest.isEmpty()) {
                    Anim.shake(numWrap)
                    Ui.toast(ctx, "Enter recipient mobile number")
                    return@primaryButton
                }
                if (text.isEmpty()) {
                    Anim.shake(msgInput)
                    Ui.toast(ctx, "Enter message text")
                    return@primaryButton
                }
                busy = true
                launchWithLoader(
                    work = { app.auth.authenticated { AccountApi.sendFreeSms(it, dest, text) } },
                    onSuccess = {
                        busy = false
                        msgInput.setText("")
                        Ui.toast(ctx, "SMS sent successfully")
                        refreshQuota(force = true)
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("SMS Failed", err.message ?: "Unable to send SMS", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            },
        )
        body.addView(formCard)

        scroll.addView(body)
        root.addView(
            SwipeRefreshView(ctx, scroll) { refreshQuota(force = true) }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )

        refreshQuota(force = false)
        return root
    }

    private fun renderQuota(remaining: Int, total: Int) {
        val count = total.coerceIn(1, 10)
        val rem = remaining.coerceIn(0, count)
        countTv.text = "$rem / $count left"
        segRow.removeAllViews()
        val gap = Theme.dp(ctx, 4f)
        for (i in 0 until count) {
            val active = i < rem
            val seg = View(ctx).apply {
                background = Theme.roundRect(ctx, if (active) Theme.PURPLE else 0xFFEAE6F2.toInt(), 3f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = gap
                }
            }
            segRow.addView(seg)
        }
    }

    private fun parseFreeSmsCount(bal: org.json.JSONObject?): Int? {
        if (bal == null) return null
        val credit = bal.optJSONObject("creditBalanceDetail")
        val sms = bal.optJSONObject("freeSmsDetail") ?: bal.optJSONObject("freeSms")
        val candidates = arrayOf(
            credit?.opt("freeSmsCount"),
            sms?.opt("remainingCount"),
            sms?.opt("availableFreeSms"),
            sms?.opt("freeSmsCount"),
            bal.opt("freeSmsCount"),
        )
        for (raw in candidates) {
            if (raw == null || raw === org.json.JSONObject.NULL) continue
            val parsed = when (raw) {
                is Number -> raw.toInt()
                else -> raw.toString().trim().toIntOrNull()
            }
            if (parsed != null) return parsed
        }
        return null
    }

    private fun refreshQuota(force: Boolean) {
        val msisdn = app.store.activeMsisdnHint()
        if (!force && msisdn != null && app.store.isFresh(msisdn, "balance", 60_000L)) return
        syncStrip.setSyncing(true)
        launch(
            work = { app.auth.authenticated { AccountApi.balance(it) } },
            onSuccess = { bal ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, "balance", bal)
                val rem = parseFreeSmsCount(bal) ?: 0
                val sms = bal.optJSONObject("freeSmsDetail") ?: bal.optJSONObject("freeSms")
                val total = sms?.optInt("totalCount", sms.optInt("totalFreeSms", 10))?.coerceAtLeast(1) ?: 10
                renderQuota(rem, total)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (force) Ui.toast(ctx, err.message ?: "Refresh failed")
            },
        )
    }
}
