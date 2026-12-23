package com.ncell.mod.ui.screens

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
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SwipeTabPager
import com.ncell.mod.ui.SyncStrip
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import com.ncell.mod.ui.addCards
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Clean, unified Balance Transfer, Request Balance (Credit Me), and Transfer History screen. */
class TransferScreen(app: AppNavigator, private val creditOnly: Boolean = false) : Screen(app) {

    private var activeTab = if (creditOnly) 1 else 0 // 0=Send Balance, 1=Request, 2=History
    private lateinit var tabBar: AnimatedTabBar
    private lateinit var syncStrip: SyncStrip
    private lateinit var historyBox: LinearLayout
    private var historyLoaded = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Transfer & Request", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        tabBar = AnimatedTabBar(ctx, scrollable = false, verticalPaddingDp = 11.5f, labelSizeSp = 13.5f).apply {
            accentFor = { Theme.PINK }
        }
        root.addView(tabBar)
        root.addView(Ui.hDivider(ctx))

        fun makePage(): Pair<ScrollView, LinearLayout> {
            val sc = ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                clipChildren = false
            }
            val box = Ui.vBox(ctx).apply {
                clipChildren = false
                clipToPadding = false
                val hp = Theme.dp(ctx, 15f)
                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 26f))
            }
            sc.addView(box)
            return sc to box
        }

        val (sendScroll, sendBox) = makePage()
        val (creditScroll, creditBox) = makePage()
        val (histScroll, histBox) = makePage()
        historyBox = histBox
        val histRefresh = SwipeRefreshView(ctx, histScroll) { loadTransferHistory(histBox, forceRefresh = true) }

        buildSendForm(sendBox)
        buildCreditMeForm(creditBox)

        fun ensureHistoryLoaded() {
            if (historyLoaded) return
            historyLoaded = true
            loadTransferHistory(histBox)
        }

        val pager = SwipeTabPager(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            linkedTabBar = tabBar
            setPages(listOf(sendScroll, creditScroll, histRefresh), activeTab)
            onPagePreview = { idx -> if (idx == 2) ensureHistoryLoaded() }
            onPageSelected = { idx ->
                activeTab = idx
                if (idx == 2) ensureHistoryLoaded()
            }
        }
        root.addView(pager)

        tabBar.setTabs(listOf("Send Balance", "Request", "History"), activeTab) { idx ->
            activeTab = idx
            if (idx == 2) ensureHistoryLoaded()
            pager.setCurrentPage(idx, animate = true, notify = false)
        }
        if (activeTab == 2) ensureHistoryLoaded()
        return root
    }

    private fun softField(hint: String, inputType: Int, maxLen: Int): EditText =
        Ui.outlinedInput(ctx, hint, inputType, maxLen).apply {
            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
            textSize = 15f
            typeface = Theme.font(ctx, FontWeight.MEDIUM)
            setHintTextColor(Theme.TEXT_MUTED)
            setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 14f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 48f))
        }

    private fun phoneField(input: EditText): LinearLayout = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 48f))
        setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 8f), 0)
        input.background = null
        input.setPadding(0, 0, 0, 0)
        input.textSize = 15f
        input.typeface = Theme.font(ctx, FontWeight.MEDIUM)
        input.setHintTextColor(Theme.TEXT_MUTED)
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(contactPicker(app, input))
    }

    private fun quickAmountRow(amounts: List<Int>, target: EditText): View {
        val hScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
        for ((i, v) in amounts.withIndex()) {
            val chip = Ui.tv(ctx, "Rs. $v", 12.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                background = Theme.ripple(Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 18f, 0xFFE5D4F6.toInt(), 1f))
                setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener {
                    target.setText(v.toString())
                    target.setSelection(target.text.length)
                }
            }
            row.addView(chip)
            if (i < amounts.size - 1) row.addView(Ui.spacer(ctx, wDp = 7f))
        }
        hScroll.addView(row)
        return hScroll
    }

    private fun feeNote(text: String): View = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        background = Theme.roundRect(ctx, 0xFFF5F6F9.toInt(), 10f)
        setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 9f), Theme.dp(ctx, 11f), Theme.dp(ctx, 9f))
        addView(Ui.iconView(ctx, IconType.INFO, Theme.TEXT_MUTED, 14.5f, 1.6f))
        addView(Ui.spacer(ctx, wDp = 8f))
        addView(
            Ui.tv(ctx, text, 12f, Theme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
    }

    private fun buildSendForm(box: LinearLayout) {
        val msisdn = app.store.activeMsisdnHint()
        val cachedBal = msisdn?.let { app.store.readCache(it, "balance") }
        val balVal = cachedBal?.optJSONObject("creditBalanceDetail")?.opt("balance")?.toString()?.toDoubleOrNull()
        val balStr = balVal?.let { String.format(Locale.US, "Rs. %.2f", it) } ?: "Rs. --"

        // Hero Balance Banner Card
        val balCard = Ui.card(ctx, fill = 0xFFF8F6FC.toInt(), radiusDp = 14f, borderColor = 0xFFECE3F5.toInt(), padDp = 14f, elevationDp = 0f).apply {
            addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                addView(
                    Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(Ui.tv(ctx, "Available Balance", 12f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM))
                        addView(Ui.spacer(ctx, 3f))
                        addView(Ui.tv(ctx, balStr, 22f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                    },
                )
                addView(
                    Ui.tv(ctx, "Rs. 10 – 200", 11.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                        background = Theme.roundRect(ctx, Theme.WHITE, 10f, 0xFFE5D8F3.toInt(), 1f)
                        setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 4f), Theme.dp(ctx, 9f), Theme.dp(ctx, 4f))
                    },
                )
            })
        }
        box.addView(balCard)
        box.addView(Ui.spacer(ctx, 12f))

        // Form Card
        val formCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 15f, elevationDp = 1f)
        formCard.addView(Ui.tv(ctx, "Recipient Ncell Number", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        formCard.addView(Ui.spacer(ctx, 7f))
        val numIn = EditText(ctx).apply {
            hint = "98XXXXXXXX"
            inputType = InputType.TYPE_CLASS_PHONE
            setTextColor(Theme.TEXT_PRIMARY)
            maxLines = 1
            isSingleLine = true
        }
        val numWrap = phoneField(numIn)
        formCard.addView(numWrap)
        formCard.addView(Ui.spacer(ctx, 14f))

        formCard.addView(Ui.tv(ctx, "Amount (Rs.)", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        formCard.addView(Ui.spacer(ctx, 7f))
        val amtIn = softField("Enter amount (10 – 200)", InputType.TYPE_CLASS_NUMBER, 5)
        formCard.addView(amtIn)
        formCard.addView(Ui.spacer(ctx, 10f))
        formCard.addView(quickAmountRow(listOf(10, 20, 50, 100, 200), amtIn))
        formCard.addView(Ui.spacer(ctx, 16f))

        var busy = false
        formCard.addView(
            Ui.primaryButton(ctx, "Send Balance", Theme.PURPLE, 12f, 48f) {
                if (busy) return@primaryButton
                val receiver = numIn.text.toString().trim()
                val amount = amtIn.text.toString().trim()
                if (receiver.isEmpty()) {
                    Anim.shake(numWrap)
                    Ui.toast(ctx, "Enter recipient mobile number")
                    return@primaryButton
                }
                if (amount.isEmpty()) {
                    Anim.shake(amtIn)
                    Ui.toast(ctx, "Enter amount (Rs. 10 – 200)")
                    return@primaryButton
                }
                busy = true
                launchWithLoader(
                    work = { app.auth.authenticated { CommerceApi.balanceTransfer(it, receiver, amount, otp = null) } },
                    onSuccess = {
                        busy = false
                        promptTransferOtp(receiver, amount)
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("Transfer Failed", err.message ?: "Unable to initiate transfer", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            },
        )
        formCard.addView(Ui.spacer(ctx, 12f))
        formCard.addView(feeNote("Standard service charge + government taxes apply. Verified via SMS OTP."))
        box.addView(formCard)
    }

    private fun buildCreditMeForm(box: LinearLayout) {
        val formCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 15f, elevationDp = 1f)
        formCard.addView(Ui.tv(ctx, "Request Balance From", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        formCard.addView(Ui.spacer(ctx, 7f))
        val numIn = EditText(ctx).apply {
            hint = "98XXXXXXXX"
            inputType = InputType.TYPE_CLASS_PHONE
            setTextColor(Theme.TEXT_PRIMARY)
            maxLines = 1
            isSingleLine = true
        }
        val numWrap = phoneField(numIn)
        formCard.addView(numWrap)
        formCard.addView(Ui.spacer(ctx, 14f))

        formCard.addView(Ui.tv(ctx, "Amount (Rs.)", 13f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        formCard.addView(Ui.spacer(ctx, 7f))
        val amtIn = softField("Enter amount", InputType.TYPE_CLASS_NUMBER, 5)
        formCard.addView(amtIn)
        formCard.addView(Ui.spacer(ctx, 10f))
        formCard.addView(quickAmountRow(listOf(10, 20, 30, 50, 100, 200), amtIn))
        formCard.addView(Ui.spacer(ctx, 16f))

        var busy = false
        formCard.addView(
            Ui.primaryButton(ctx, "Send Balance Request", Theme.PURPLE, 12f, 48f) {
                if (busy) return@primaryButton
                val donor = numIn.text.toString().trim()
                val amount = amtIn.text.toString().trim()
                if (donor.isEmpty()) {
                    Anim.shake(numWrap)
                    Ui.toast(ctx, "Enter Ncell mobile number")
                    return@primaryButton
                }
                if (amount.isEmpty()) {
                    Anim.shake(amtIn)
                    Ui.toast(ctx, "Enter amount")
                    return@primaryButton
                }
                busy = true
                launchWithLoader(
                    work = { app.auth.authenticated { CommerceApi.requestBalance(it, donor, amount) } },
                    onSuccess = {
                        busy = false
                        app.showDialog("Request Sent", "Balance request for Rs. $amount sent to $donor.", positiveLabel = "OK")
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("Failed", err.message ?: "Request failed", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            },
        )
        formCard.addView(Ui.spacer(ctx, 12f))
        formCard.addView(feeNote("Sends a Credit Me request to another Ncell prepaid user. Standard charges apply on transfer."))
        box.addView(formCard)
    }

    private fun promptTransferOtp(receiver: String, amount: String) {
        app.showBottomSheet("Verify Transfer OTP") { dismiss ->
            Ui.vBox(ctx).apply {
                val p = Theme.dp(ctx, 20f)
                setPadding(p, Theme.dp(ctx, 14f), p, Theme.dp(ctx, 22f))
                val summary = Ui.vBox(ctx).apply {
                    background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 12f, 0xFFECE3F5.toInt(), 1f)
                    setPadding(Theme.dp(ctx, 13f), Theme.dp(ctx, 11f), Theme.dp(ctx, 13f), Theme.dp(ctx, 11f))
                    addView(Ui.tv(ctx, "Transfer Rs. $amount to $receiver", 14.5f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                    addView(Ui.spacer(ctx, 3f))
                    addView(Ui.tv(ctx, "Enter the OTP sent by SMS to confirm.", 12.5f, Theme.TEXT_SECONDARY))
                }
                addView(summary)
                addView(Ui.spacer(ctx, 14f))
                val otpIn = softField("6-digit OTP", InputType.TYPE_CLASS_NUMBER, 8).apply {
                    gravity = Gravity.CENTER
                }
                addView(otpIn)
                addView(Ui.spacer(ctx, 16f))
                var submitting = false
                addView(
                    Ui.primaryButton(ctx, "Confirm Transfer · Rs. $amount", Theme.PURPLE, 12f, 48f) {
                        if (submitting) return@primaryButton
                        val code = otpIn.text.toString().trim()
                        if (code.length < 4) {
                            Anim.shake(otpIn)
                            Ui.toast(ctx, "Enter valid OTP")
                            return@primaryButton
                        }
                        submitting = true
                        launchWithLoader(
                            work = { app.auth.authenticated { CommerceApi.balanceTransfer(it, receiver, amount, otp = code) } },
                            onSuccess = {
                                submitting = false
                                dismiss()
                                app.showDialog("Transfer Complete", "Rs. $amount sent to $receiver.", positiveLabel = "OK")
                            },
                            onError = { err ->
                                submitting = false
                                app.showDialog("Transfer Failed", err.message ?: "Invalid OTP", positiveLabel = "OK")
                            },
                            onCancel = { submitting = false },
                        )
                    },
                )
            }
        }
    }

    private fun loadTransferHistory(targetBox: LinearLayout = historyBox, forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val cacheKey = "transfer_history"
        fun renderItems(arr: JSONArray) {
            targetBox.removeAllViews()
            if (arr.length() == 0) {
                targetBox.addView(Ui.emptyView(ctx, "No balance transfers in the last 30 days."))
                return
            }
            val list = ArrayList<JSONObject>(arr.length())
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
            targetBox.addCards(list, 10f) { item ->
                val peer = item.firstStr("receiverMsisdn", "targetMsisdn", "msisdn", "toMsisdn")
                val amt = item.firstStr("amount", "transferAmount", "txnAmount")
                val date = NepalTime.formatFriendlyDate(item.firstStr("transferDate", "txnDate", "date"))
                Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    background = Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f)
                    elevation = Theme.dpF(ctx, 0.8f)
                    setPadding(Theme.dp(ctx, 13f), Theme.dp(ctx, 13f), Theme.dp(ctx, 14f), Theme.dp(ctx, 13f))
                    val sz = Theme.dp(ctx, 38f)
                    addView(
                        FrameLayout(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(sz, sz)
                            background = Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 10f)
                            val isz = Theme.dp(ctx, 18f)
                            addView(
                                Ui.iconView(ctx, IconType.TRANSFER, Theme.PURPLE, 18f, 1.7f),
                                FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                            )
                        },
                    )
                    addView(Ui.spacer(ctx, wDp = 12f))
                    addView(
                        Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            addView(Ui.tv(ctx, peer.ifEmpty { "Balance Transfer" }, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                            if (date.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 2.5f))
                                addView(Ui.tv(ctx, date, 12.5f, Theme.TEXT_SECONDARY, maxLines = 1))
                            }
                        },
                    )
                    if (amt.isNotEmpty()) {
                        addView(Ui.spacer(ctx, wDp = 8f))
                        addView(Ui.tv(ctx, "Rs. $amt", 15f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                    }
                }
            }
        }

        val cached = msisdn?.let { app.store.readCache(it, cacheKey)?.optJSONArray("items") }
        if (cached != null) {
            renderItems(cached)
            if (!forceRefresh && app.store.isFresh(msisdn, cacheKey, 60_000L)) return
        } else {
            targetBox.removeAllViews()
            targetBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        syncStrip.setSyncing(forceRefresh || cached != null)
        launch(
            work = {
                val resp = app.auth.authenticated { HistoryApi.transferHistory(it) }
                resp.optJSONObject("balanceTransferHistoryResponse")?.optJSONArray("balanceTransferHistoryList")
                    ?: resp.optJSONArray("balanceTransferHistoryList")
                    ?: resp.optJSONArray("transferHistoryList")
                    ?: resp.optJSONArray("transferHistory")
                    ?: resp.optJSONArray("data")
                    ?: JSONArray()
            },
            onSuccess = { arr ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, cacheKey, JSONObject().put("items", arr))
                renderItems(arr)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (cached != null) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    targetBox.removeAllViews()
                    targetBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load transfer history") { loadTransferHistory(targetBox, true) })
                }
            },
        )
    }
}
