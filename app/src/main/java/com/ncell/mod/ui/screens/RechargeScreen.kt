package com.ncell.mod.ui.screens

import android.net.Uri
import com.ncell.mod.core.PhoneNumber
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SwipeTabPager
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.CommerceApi
import com.ncell.mod.api.HistoryApi
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/** Online and scratch card recharges share the recipient and recent payments. */
class RechargeScreen(app: AppNavigator) : Screen(app) {

    private lateinit var recentRow: LinearLayout
    private lateinit var recentCard: LinearLayout
    private lateinit var syncStrip: com.ncell.mod.ui.SyncStrip
    private var recentList: List<JSONObject> = emptyList()
    private var busy = false

    private data class Gateway(val id: String, val name: String)
    private data class QuickOption(val amount: Int, val badge: String, val message: String)
    private data class BonusBand(val start: Double, val end: Double, val message: String)
    private var selected: Gateway? = null
    private var minimum: Int? = null
    private var maximum: Int? = null
    private var quickOptions: List<QuickOption> = emptyList()
    private var bonusBands: List<BonusBand> = emptyList()
    private val quickChipBoxes = LinkedHashMap<Int, TextView>()
    private lateinit var gatewayBox: LinearLayout
    private lateinit var quickRow: LinearLayout
    private lateinit var bonusBanner: LinearLayout
    private lateinit var bonusText: TextView
    private lateinit var amount: EditText
    private lateinit var recipient: EditText
    private var online = true
    private val ink = 0xFF222732.toInt()
    private val muted = 0xFF5B616D.toInt()
    private val paper = 0xFFF9F9FA.toInt()
    private val edge = 0xFFF1F1F1.toInt()
    private val purple = 0xFF6A2C91.toInt()
    private fun dp(n: Int) = Theme.dp(ctx, n.toFloat())

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(paper)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Recharge", onBack = null))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)
        val tabs = AnimatedTabBar(ctx, labelSizeSp = 13.7f).apply { accentFor = { 0xFFEE3E80.toInt() } }
        root.addView(tabs)
        root.addView(Ui.hDivider(ctx))

        val onlineScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val onlineBody = Ui.vBox(ctx).apply {
            val p = Theme.dp(ctx, 16f)
            setPadding(p, Theme.dp(ctx, 14f), p, Theme.dp(ctx, 20f))
        }
        onlineScroll.addView(onlineBody)

        val cardScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val cardBody = Ui.vBox(ctx).apply {
            val p = Theme.dp(ctx, 16f)
            setPadding(p, Theme.dp(ctx, 14f), p, Theme.dp(ctx, 20f))
        }
        cardScroll.addView(cardBody)

        // 1. Recent Payments card (hidden when empty or not yet cached)
        recentCard = Ui.card(ctx, radiusDp = 16f, padDp = 14f, borderColor = edge, elevationDp = 0f).apply {
            setPadding(paddingLeft, dp(14), paddingRight, dp(12))
            visibility = View.GONE
            val hdr = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(
                    Ui.tv(ctx, "Recent Payments", 15.5f, ink, weight = FontWeight.SEMIBOLD).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                addView(
                    Ui.tv(ctx, "View All", 14f, purple, weight = FontWeight.MEDIUM).apply {
                        setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 4f), 0, Theme.dp(ctx, 4f))
                        setOnClickListener { showRecentRechargesSheet() }
                    },
                )
            }
            addView(hdr)
            addView(Ui.spacer(ctx, 12f))
            val hScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
            recentRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
            hScroll.addView(recentRow)
            addView(hScroll)
        }
        onlineBody.addView(recentCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        fun makePhoneInput(): Pair<LinearLayout, EditText> {
            val wrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF2F2F4.toInt(), 10f, 0xFFEBECF0.toInt(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 41f))
                setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 7f), 0)
            }
            val input = EditText(ctx).apply {
                hint = "98XXXXXXXX"
                inputType = InputType.TYPE_CLASS_PHONE
                textSize = 15.5f
                typeface = Theme.font(ctx, FontWeight.MEDIUM)
                setTextColor(ink)
                setHintTextColor(Theme.TEXT_MUTED)
                background = null
                filters = arrayOf(InputFilter.LengthFilter(14))
                setPadding(dp(3), 0, 0, 0)
                setText(app.store.activeMsisdnHint().orEmpty())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }
            wrap.addView(input)
            wrap.addView(contactPicker(app, input).apply { scaleX = .8f; scaleY = .8f; translationX = Theme.dpF(ctx, 2.5f); translationY = -Theme.dpF(ctx, 1.5f) })
            return wrap to input
        }

        val (onlineNumWrap, numInput) = makePhoneInput()
        val (cardNumWrap, cardNumInput) = makePhoneInput()
        var syncingNum = false
        fun syncNumber(from: EditText, to: EditText) {
            from.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (syncingNum) return
                    val txt = s?.toString().orEmpty()
                    if (to.text.toString() != txt) {
                        syncingNum = true
                        to.setText(txt)
                        to.setSelection(txt.length)
                        syncingNum = false
                    }
                }
            })
        }
        syncNumber(numInput, cardNumInput)
        syncNumber(cardNumInput, numInput)
        recipient = numInput

        // Page 0: Pay Online form + Payment Method
        val onlineFormCard = Ui.card(ctx, radiusDp = 12f, padDp = 15f, borderColor = edge, elevationDp = 0f).apply {
            clipToPadding = false
            clipChildren = false
            addView(Ui.tv(ctx, "Mobile Number", 13.5f, muted, weight = FontWeight.REGULAR))
            addView(Ui.spacer(ctx, 8f))
            addView(onlineNumWrap)
            addView(Ui.spacer(ctx, 16f))
            addView(Ui.tv(ctx, "Amount (Rs.)", 13.5f, muted))
            addView(Ui.spacer(ctx, 8f))
            amount = Ui.outlinedInput(ctx, "Enter amount", InputType.TYPE_CLASS_NUMBER, 7).apply {
                background = Theme.roundRect(ctx, 0xFFF2F2F4.toInt(), 10f, 0xFFEBECF0.toInt(), 1f)
                textSize = 14.5f
                setPadding(dp(17), 0, dp(17), dp(4))
                layoutParams = LinearLayout.LayoutParams(-1, dp(41))
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        updateAmountBonusUi()
                    }
                })
            }
            addView(amount)
            quickRow = Ui.hBox(ctx)
            addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                clipToPadding = false
                clipChildren = false
                addView(quickRow)
            })
            bonusText = Ui.tv(ctx, "", 12.5f, 0xFF136924.toInt(), weight = FontWeight.MEDIUM).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            bonusBanner = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFEFFAF1.toInt(), 10f, 0xFFB7E4C0.toInt(), 1f)
                setPadding(dp(11), dp(8), dp(11), dp(8))
                visibility = View.GONE
                addView(
                    Ui.iconView(ctx, IconType.CHECK, 0xFF17812E.toInt(), 14f, 2f).apply {
                        background = Theme.circle(ctx, 0xFFD9F3DE.toInt())
                        setPadding(dp(3), dp(3), dp(3), dp(3))
                    },
                    LinearLayout.LayoutParams(dp(20), dp(20)),
                )
                addView(Ui.spacer(ctx, wDp = 8f))
                addView(bonusText)
            }
            addView(bonusBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(11) })
        }
        onlineBody.addView(onlineFormCard)
        val methods = Ui.vBox(ctx).apply {
            addView(Ui.spacer(ctx, 14f))
            addView(Ui.tv(ctx, "Payment Method", 15.5f, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, 8f))
            addView(Ui.card(ctx, padDp = 12f, borderColor = edge, elevationDp = 0f).apply {
                addView(Ui.tv(ctx, "Payment Options", 14f, ink, weight = FontWeight.MEDIUM).apply { setPadding(dp(2), dp(2), 0, 0) })
                gatewayBox = Ui.vBox(ctx)
                addView(gatewayBox)
            })
        }
        onlineBody.addView(methods)

        // Page 1: Recharge Card form
        val pinInput = EditText(ctx).apply {
            hint = "0000 0000 0000 0000"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 14.5f
            typeface = Theme.font(ctx, FontWeight.MEDIUM)
            setTextColor(ink)
            setHintTextColor(Theme.TEXT_MUTED)
            background = Theme.roundRect(ctx, 0xFFF2F2F4.toInt(), 10f, 0xFFEBECF0.toInt(), 1f)
            filters = arrayOf(InputFilter.LengthFilter(19))
            isSaveEnabled = false
            setPadding(dp(17), 0, dp(17), dp(3))
        }
        val cardFormCard = Ui.card(ctx, radiusDp = 12f, padDp = 15f, borderColor = edge, elevationDp = 0f).apply {
            addView(Ui.tv(ctx, "Mobile Number", 13.5f, muted, weight = FontWeight.REGULAR))
            addView(Ui.spacer(ctx, 8f))
            addView(cardNumWrap)
            addView(Ui.spacer(ctx, 16f))
            addView(Ui.tv(ctx, "16 Digit PIN", 13.1f, muted, weight = FontWeight.MEDIUM).apply { translationY = Theme.dpF(ctx, .5f) })
            addView(Ui.spacer(ctx, 7f))
            addView(Ui.hBox(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(pinInput, LinearLayout.LayoutParams(0, Theme.dp(ctx, 41.1f), 1f))
                addView(Ui.spacer(ctx, wDp = 10.2f))
                addView(object : View(ctx) {
                    private val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = muted
                        style = android.graphics.Paint.Style.STROKE
                        strokeCap = android.graphics.Paint.Cap.ROUND
                        strokeJoin = android.graphics.Paint.Join.ROUND
                        strokeWidth = 1.5f
                    }
                    override fun onDraw(canvas: android.graphics.Canvas) {
                        canvas.scale(width / 42f, height / 42f)
                        repeat(4) {
                            canvas.drawLine(13f, 13f, 17f, 13f, stroke)
                            canvas.drawLine(13f, 13f, 13f, 17f, stroke)
                            canvas.rotate(90f, 21f, 21f)
                        }
                        canvas.drawRect(16.5f, 16.5f, 25.5f, 25.5f, stroke)
                    }
                }.apply {
                    contentDescription = "Scan recharge card PIN"
                    isFocusable = true
                    background = Theme.ripple(Theme.roundRect(ctx, 0xFFF2F2F4.toInt(), 12f))
                    Ui.attachPressScale(this)
                    setOnClickListener { if (!busy) app.scanRechargeCard(pinInput) }
                }, LinearLayout.LayoutParams(Theme.dp(ctx, 42.3f), Theme.dp(ctx, 42.3f)))
            })
        }
        cardBody.addView(cardFormCard)

        val onlineRefresh = SwipeRefreshView(ctx, onlineScroll) {
            loadRecentRecharges()
            loadAmounts(forceRefresh = true)
            loadMethods(forceRefresh = true)
        }
        val pager = SwipeTabPager(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            linkedTabBar = tabs
            setPages(listOf(onlineRefresh, cardScroll), 0)
            onPageSelected = { idx ->
                online = idx == 0
                if (online) pinInput.clearFocus() else amount.clearFocus()
            }
        }
        root.addView(pager)

        tabs.setTabs(listOf("Pay Online", "Recharge Card"), 0) { idx ->
            online = idx == 0
            if (online) pinInput.clearFocus() else amount.clearFocus()
            pager.setCurrentPage(idx, animate = true, notify = false)
        }

        // Pinned bottom purple "Continue" button (exact match to 07_recharge_card.png)
        val footer = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 12f), Theme.dp(ctx, 16f), Theme.dp(ctx, 15f))
        }
        lateinit var submitBtn: TextView
        submitBtn = Ui.primaryButton(ctx, "Continue", purple, 14f, 47f) {
            if (busy) return@primaryButton
            val target = try { PhoneNumber.normalize(numInput.text.toString()) }
                catch (_: com.ncell.mod.core.NcellException.InvalidInput) { null }
            if (target == null) {
                Anim.shake(numInput)
                Ui.toast(ctx, "Enter a valid mobile number")
                return@primaryButton
            }
            if (online) {
                reviewOnlineRecharge(target)
                return@primaryButton
            }
            val pin = pinInput.text.toString().replace(" ", "").trim()
            if (pin.length != 16 || !pin.all { it in '0'..'9' }) {
                Anim.shake(pinInput)
                Ui.toast(ctx, "Enter a valid number and 16-digit PIN")
                return@primaryButton
            }
            app.showDialog(
                title = "Confirm Recharge",
                message = "Apply recharge card PIN to $target?",
                negativeLabel = "NO",
                positiveLabel = "YES",
            ) {
                busy = true
                launchWithLoader(
                    work = { app.auth.authenticated { CommerceApi.manualRecharge(it, target, pin) } },
                    onSuccess = {
                        busy = false
                        pinInput.setText("")
                        app.showDialog("Recharge Successful", "Your recharge card has been applied to $target.", positiveLabel = "OK")
                        loadRecentRecharges()
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("Recharge Failed", err.message ?: "Invalid PIN or recharge error", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            }
        }
        footer.addView(submitBtn)
        root.addView(Ui.hDivider(ctx))
        root.addView(footer)

        loadRecentRecharges()
        loadMethods()
        loadAmounts()
        return root
    }

    private fun loadRecentRecharges() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        val cached = app.store.readCache(msisdn, "recharge_hist")?.optJSONArray("items")
        if (cached != null) {
            renderRecentChips(jsonArrayToList(cached))
        }
        launch(
            work = {
                val resp = app.auth.authenticated { HistoryApi.rechargeHistory(it) }
                HistoryApi.rechargeItems(resp)
            },
            onSuccess = { arr ->
                app.store.writeCache(msisdn, "recharge_hist", JSONObject().put("items", arr))
                renderRecentChips(jsonArrayToList(arr))
            },
            onError = {
                if (recentList.isEmpty()) recentCard.visibility = View.GONE
            },
        )
    }

    private fun renderRecentChips(items: List<JSONObject>) {
        recentList = items
        recentRow.removeAllViews()
        if (items.isEmpty()) {
            recentCard.visibility = View.GONE
            return
        }
        recentCard.visibility = View.VISIBLE
        val msisdn = app.store.activeMsisdnHint().orEmpty()
        for ((i, item) in items.take(6).withIndex()) {
            val num = item.firstStr("msisdn", "targetMsisdn", "mobileNumber").ifEmpty { msisdn }
            val amt = item.firstStr("amount", "rechargeAmount", "txnAmount").ifEmpty { "--" }
            val chip = Ui.vBox(ctx).apply {
                minimumWidth = Theme.dp(ctx, 110f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                background = Theme.roundRect(ctx, paper, 12f, edge, 1f)
                setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 8f), Theme.dp(ctx, 14f), Theme.dp(ctx, 8f))
                addView(Ui.tv(ctx, num, 13f, ink, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    isSingleLine = true
                })
                addView(Ui.spacer(ctx, 6f))
                addView(Ui.tv(ctx, "Rs.${amt.removeSuffix(".0")}", 12f, muted).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
            }
            chip.setOnClickListener {
                recipient.setText(num)
                if (online) amt.toDoubleOrNull()?.takeIf { it > 0 && it % 1.0 == 0.0 }?.let { amount.setText(it.toInt().toString()) }
            }
            recentRow.addView(chip)
            if (i < items.size - 1) recentRow.addView(Ui.spacer(ctx, wDp = 10f))
        }
    }

    /** 1:1 replica of original Recent Recharges bottom sheet (27_recharge_history.png). */
    private fun showRecentRechargesSheet() {
        app.showBottomSheet("Recent Recharges", historyHeader = true) { _ ->
            val rows = Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 14.2f)
                setPadding(hp, Theme.dp(ctx, 6f), hp, Theme.dp(ctx, 22f))
                // MIUI reports a smaller display height when gesture navigation is enabled.
                val windowHeight = recentCard.rootView.height
                minimumHeight = if (windowHeight > 0) (windowHeight * .263f).toInt()
                    else (ctx.resources.displayMetrics.heightPixels * .268f).toInt()
                if (recentList.isEmpty()) {
                    addView(Ui.emptyView(ctx, "No recent recharges in the last 30 days."))
                } else {
                    val msisdn = app.store.activeMsisdnHint().orEmpty()
                    for ((i, item) in recentList.withIndex()) {
                        val num = item.firstStr("msisdn", "targetMsisdn", "mobileNumber").ifEmpty { msisdn }
                        val amt = item.firstStr("amount", "rechargeAmount", "txnAmount").ifEmpty { "--" }
                        val rawDate = item.firstStr("rechargeDate", "txnDate", "transactionDate", "date", "createdDate")
                        val dateStr = NepalTime.formatRechargeDate(rawDate)
                        val row = Ui.hBox(ctx, Gravity.TOP).apply {
                            background = Theme.roundRect(ctx, 0xFFEEEEEE.toInt(), 9f)
                            setPadding(dp(11), dp(9), dp(11), dp(9))
                            val left = Ui.vBox(ctx).apply {
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                addView(Ui.tv(ctx, num, 12.5f, ink, weight = FontWeight.MEDIUM))
                                if (dateStr.isNotEmpty()) {
                                    addView(Ui.spacer(ctx, 4.5f))
                                    addView(Ui.tv(ctx, dateStr, 10f, ink))
                                }
                            }
                            addView(left)
                            addView(Ui.tv(ctx, "Rs. ${amt.removeSuffix(".0")}", 12.5f, ink, weight = FontWeight.MEDIUM))
                        }
                        addView(row)
                        if (i < recentList.size - 1) addView(Ui.spacer(ctx, 10f))
                    }
                }
            }
            ScrollView(ctx).apply { addView(rows) }
        }
    }

    private fun jsonArrayToList(arr: JSONArray): List<JSONObject> {
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun updateAmountBonusUi() {
        val raw = amount.text?.toString()?.trim().orEmpty()
        val typed = raw.toDoubleOrNull()
        val typedInt = typed?.takeIf { it > 0 && it % 1.0 == 0.0 }?.toInt()
        for ((amt, tv) in quickChipBoxes) {
            val active = typedInt == amt
            tv.setTextColor(if (active) purple else muted)
            tv.background = Theme.roundRect(
                ctx,
                if (active) 0xFFF4EAFD.toInt() else Theme.WHITE,
                10f,
                if (active) 0xFFA350ED.toInt() else 0xFFDCE0E6.toInt(),
                1.1f,
            )
        }
        val msg = if (typed != null && typed > 0) {
            val exact = typedInt?.let { n -> quickOptions.firstOrNull { it.amount == n }?.message?.takeIf { it.isNotBlank() } }
            exact ?: bonusBands.firstOrNull { typed >= it.start && typed <= it.end }?.message?.let { tmpl ->
                val fmtAmt = if (typed % 1.0 == 0.0) "Rs.${typed.toInt()}" else "Rs.$raw"
                tmpl.replace("(\$amount)", fmtAmt)
            }.orEmpty()
        } else {
            ""
        }
        if (msg.isNotEmpty()) {
            val wasHidden = bonusBanner.visibility != View.VISIBLE
            bonusText.text = msg
            bonusBanner.visibility = View.VISIBLE
            if (wasHidden) {
                bonusBanner.animate().cancel()
                bonusBanner.alpha = 0f
                bonusBanner.animate().alpha(1f).setDuration(160L).setInterpolator(Anim.appleEase).start()
            }
        } else {
            bonusBanner.visibility = View.GONE
        }
    }

    private fun loadAmounts(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        fun renderQuickAmounts(response: JSONObject) {
            val entries = response.optJSONArray("quickAmounts") ?: response.optJSONArray("quickAmountList")
                ?: response.optJSONArray("rechargeQuickAmountList") ?: return
            val parsedBands = ArrayList<BonusBand>()
            val bandsArr = response.optJSONArray("bands")
            if (bandsArr != null) {
                for (i in 0 until bandsArr.length()) {
                    val b = bandsArr.optJSONObject(i) ?: continue
                    val lo = b.str("startBand").toDoubleOrNull() ?: continue
                    val hi = b.str("endBand").toDoubleOrNull() ?: Double.MAX_VALUE
                    val m = b.str("message")
                    if (m.isNotBlank()) parsedBands.add(BonusBand(lo, hi, m))
                }
            }
            bonusBands = parsedBands

            val parsedOpts = ArrayList<QuickOption>()
            for (i in 0 until entries.length()) {
                val item = entries.optJSONObject(i)
                val raw = item?.firstStr("amount", "rechargeAmount", "value") ?: entries.optString(i)
                val number = raw.toDoubleOrNull()?.takeIf { it > 0 && it % 1 == 0.0 }?.toInt() ?: continue
                val res = item?.str("resourceText").orEmpty().trim()
                val badge = when {
                    res.isNotEmpty() -> if (res.startsWith("+")) res else "+$res"
                    else -> item?.str("badgeText").orEmpty()
                }
                parsedOpts.add(QuickOption(number, badge, item?.str("message").orEmpty()))
            }
            quickOptions = parsedOpts.sortedBy { it.amount }

            quickRow.removeAllViews()
            quickChipBoxes.clear()
            val fitRow = quickOptions.size in 1..5
            for ((idx, opt) in quickOptions.withIndex()) {
                quickRow.addView(FrameLayout(ctx).apply {
                    val box = Ui.tv(ctx, opt.amount.toString(), 13.5f, muted, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.roundRect(ctx, Theme.WHITE, 10f, 0xFFDCE0E6.toInt(), 1.1f)
                    }
                    quickChipBoxes[opt.amount] = box
                    addView(
                        box,
                        FrameLayout.LayoutParams(if (fitRow) ViewGroup.LayoutParams.MATCH_PARENT else dp(66), dp(38)).apply {
                            topMargin = dp(16)
                        },
                    )
                    if (opt.badge.isNotEmpty()) addView(
                        Ui.tv(ctx, opt.badge, 10f, 0xFF17812E.toInt(), maxLines = 1, weight = FontWeight.SEMIBOLD).apply {
                            background = Theme.roundRect(ctx, 0xFFEFFAF1.toInt(), 10f, 0xFF95D98C.toInt(), 1f)
                            setPadding(dp(5), 0, dp(5), 0)
                            gravity = Gravity.CENTER
                        },
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(17), Gravity.CENTER_HORIZONTAL).apply {
                            topMargin = Theme.dp(ctx, 7.3f)
                        },
                    )
                    Ui.attachPressScale(this)
                    setOnClickListener { amount.setText(opt.amount.toString()); amount.setSelection(amount.length()) }
                }, LinearLayout.LayoutParams(if (fitRow) 0 else -2, -2, if (fitRow) 1f else 0f).apply {
                    if (idx < quickOptions.size - 1) marginEnd = dp(if (fitRow) 7 else 10)
                })
            }
            updateAmountBonusUi()
        }
        msisdn?.let { app.store.readCache(it, "recharge_quick_amounts") }?.let { renderQuickAmounts(it) }
        launch(
            work = { app.auth.authenticated { CommerceApi.rechargeRates(it) } },
            onSuccess = { data ->
                val rates = data.optJSONObject("rates") ?: data
                minimum = rates.firstStr("rechargeMinAmount", "minAmount", "minRechargeAmount").toDoubleOrNull()?.let { kotlin.math.ceil(it).toInt() }
                maximum = rates.firstStr("rechargeMaxAmount", "maxAmount", "maxRechargeAmount").toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
            },
            onError = { /* The server also validates the amount. */ },
        )
        if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "recharge_quick_amounts", 5 * 60_000L)) return
        launch(
            work = { app.auth.authenticated { CommerceApi.rechargeQuickAmounts(it) } },
            onSuccess = { response ->
                if (msisdn != null) app.store.writeCache(msisdn, "recharge_quick_amounts", response)
                renderQuickAmounts(response)
            },
            onError = { /* Direct amount entry stays available. */ },
        )
    }

    private fun loadMethods(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        fun parseMethods(response: JSONObject): List<Gateway> {
            val entries = response.optJSONArray("responseData")?.optJSONObject(0)?.optJSONArray("paymentGateways")
                ?: response.optJSONArray("paymentGatewayList") ?: response.optJSONArray("paymentGateways")
                ?: response.optJSONArray("gatewayList") ?: JSONArray()
            return jsonArrayToList(entries).mapNotNull { item ->
                val id = item.firstStr("paymentGatewayIdentifier", "gatewayIdentifier", "id")
                val name = item.firstStr("displayName", "gatewayName", "paymentGatewayName", "name")
                if (id.isBlank() || name.isBlank() || item.str("status").lowercase() in
                    listOf("inactive", "disabled", "false", "suspended")) null else Gateway(id, name)
            }.distinctBy { it.id }
        }
        val cachedResp = msisdn?.let { app.store.readCache(it, "payment_gateways") }
        val cachedMethods = cachedResp?.let { parseMethods(it) }.orEmpty()
        val hasCached = cachedMethods.isNotEmpty()
        if (hasCached) {
            if (selected == null || cachedMethods.none { it.id == selected?.id }) selected = cachedMethods.first()
            renderMethods(cachedMethods)
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "payment_gateways", 5 * 60_000L)) {
                syncStrip.setSyncing(false)
                return
            }
        } else {
            gatewayBox.removeAllViews()
            gatewayBox.addView(Ui.spinnerView(ctx, minHeightDp = 150f))
        }
        syncStrip.setSyncing(forceRefresh || hasCached)
        fun retry(message: String = "Payment options unavailable") {
            syncStrip.setSyncing(false)
            if (hasCached) {
                if (forceRefresh) Ui.toast(ctx, message)
                return
            }
            selected = null
            gatewayBox.removeAllViews()
            gatewayBox.addView(Ui.emptyView(ctx, message, "Retry") { loadMethods(true) })
        }
        launch(
            work = { app.auth.authenticated { CommerceApi.paymentGateways(it) } },
            onSuccess = { response ->
                syncStrip.setSyncing(false)
                val methods = parseMethods(response)
                if (methods.isEmpty()) retry() else {
                    if (msisdn != null) app.store.writeCache(msisdn, "payment_gateways", response)
                    if (selected == null || methods.none { it.id == selected?.id }) selected = methods.first()
                    renderMethods(methods)
                }
            },
            onError = { err -> retry(err.message ?: "Payment options unavailable") },
        )
    }

    private fun renderMethods(methods: List<Gateway>) {
        gatewayBox.removeAllViews()
        for (method in methods) {
            val active = method == selected
            gatewayBox.addView(Ui.hBox(ctx).apply {
                background = Theme.ripple(Theme.roundRect(ctx, if (active) 0xFFF4EAFD.toInt() else Theme.WHITE,
                    10f, if (active) 0xFFA350ED.toInt() else 0xFFEAEAEA.toInt(), 1.1f))
                isSelected = active
                setPadding(dp(14), 0, dp(14), 0)
                addView(FrameLayout(ctx).apply {
                    val mark = paymentMark(ctx, method.name)
                    val w = if (mark is android.widget.ImageView) dp(21) else dp(36)
                    addView(mark, FrameLayout.LayoutParams(w, dp(20), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(36), dp(20)))
                addView(Ui.spacer(ctx, wDp = 12f))
                addView(Ui.tv(ctx, method.name, 14.5f, ink, weight = FontWeight.MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
                addView(Ui.iconView(ctx, IconType.CHECK, if (active) Theme.WHITE else Color.TRANSPARENT, 20f).apply {
                    background = if (active) Theme.circle(ctx, purple) else Theme.circle(ctx, Theme.WHITE, Theme.TEXT_MUTED, 1f)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                })
                setOnClickListener {
                    if (method != selected) {
                        selected = method
                        renderMethods(methods)
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = if (gatewayBox.childCount == 0) dp(7) else dp(7) })
        }
    }

    private fun reviewOnlineRecharge(target: String) {
        val provider = selected ?: return Ui.toast(ctx, "Choose a payment option")
        val value = amount.text.toString().toIntOrNull()
        if (value == null || value < (minimum ?: 1).coerceAtLeast(1) || value > (maximum ?: Int.MAX_VALUE)) {
            Anim.shake(amount)
            val limits = if (minimum != null && maximum != null) " between Rs. $minimum and Rs. $maximum" else ""
            Ui.toast(ctx, "Enter a valid amount$limits")
            return
        }
        val owner = app.store.activeMsisdnHint() ?: return
        app.showDialog("Confirm Recharge", "Recharge $target with Rs. $value via ${provider.name}?",
            negativeLabel = "Cancel", positiveLabel = "Continue") {
            if (busy || app.store.activeMsisdnHint() != owner) return@showDialog
            busy = true
            val reference = CommerceApi.newPaymentReference()
            launchWithLoader(
                work = { app.auth.authenticated {
                    check(it.msisdn == owner)
                    CommerceApi.initiateOnlineRecharge(it, target, provider.id, value, reference)
                } },
                onSuccess = { result ->
                    busy = false
                    val payload = result.optJSONObject("payload") ?: result
                    val link = payload.firstStr("paymentUrl", "redirectUrl", "url", "paymentGatewayUrl")
                    val uri = Uri.parse(link)
                    if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) {
                        Ui.toast(ctx, "No secure checkout link returned. Check recharge history before retrying.")
                    } else {
                        app.push(InAppWebScreen(app, "${provider.name} Checkout", link, isCheckout = true))
                    }
                },
                onError = { busy = false; Ui.toast(ctx, "Unable to open checkout. Check recharge history before retrying.") },
                onCancel = { busy = false },
            )
        }
    }
}
