package com.ncell.mod.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.core.Async
import com.ncell.mod.ui.screens.*
import org.json.JSONObject
import java.util.Locale

internal fun showGlobalSearch(app: AppNavigator) {
    val ctx = app.ctx
    var dismissing = false
    lateinit var root: LinearLayout
    lateinit var topBar: LinearLayout
    lateinit var scroll: ScrollView
    lateinit var query: EditText

    lateinit var dialog: Dialog
    fun dismissSmoothly(fast: Boolean = false, afterDismiss: (() -> Unit)? = null) {
        if (dismissing) return
        dismissing = true
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(query.windowToken, 0)
        val dur = if (fast) 150L else 210L
        root.animate().cancel()
        topBar.animate().cancel()
        scroll.animate().cancel()
        topBar.animate()
            .translationY(-Theme.dpF(ctx, 8f))
            .setDuration(dur)
            .setInterpolator(Anim.appleEase)
            .start()
        scroll.animate()
            .translationY(Theme.dpF(ctx, 20f))
            .alpha(0f)
            .setDuration(dur)
            .setInterpolator(Anim.appleEase)
            .start()
        root.animate()
            .alpha(0f)
            .setDuration(dur)
            .setInterpolator(Anim.appleEase)
            .withEndAction {
                if (dialog.isShowing) dialog.dismiss()
                afterDismiss?.invoke()
            }
            .start()
    }

    dialog = object : Dialog(ctx, android.R.style.Theme_Light_NoTitleBar) {
        @Suppress("OVERRIDE_DEPRECATION")
        @android.annotation.SuppressLint("GestureBackNavigation")
        override fun onBackPressed() {
            dismissSmoothly()
        }
    }
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
        ) { dismissSmoothly() }
    }
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    root = Ui.vBox(ctx).apply {
        setBackgroundColor(Theme.PAGE_BG)
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    }

    // Clean top search bar (Back arrow + soft #F4F2F8 pill input + Clear button)
    val clearBtn = FrameLayout(ctx).apply {
        val sz = Theme.dp(ctx, 28f)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
        visibility = View.GONE
        isClickable = true
        addView(
            Ui.iconView(ctx, IconType.CLOSE, Theme.TEXT_SECONDARY, 15f),
            FrameLayout.LayoutParams(Theme.dp(ctx, 15f), Theme.dp(ctx, 15f), Gravity.CENTER),
        )
    }

    query = EditText(ctx).apply {
        hint = "Search features, packs, GB, Rs..."
        inputType = InputType.TYPE_CLASS_TEXT
        textSize = 14.5f
        typeface = Theme.font(ctx, FontWeight.REGULAR)
        setTextColor(Theme.TEXT_PRIMARY)
        setHintTextColor(Theme.TEXT_MUTED)
        background = null
        maxLines = 1
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    }
    clearBtn.setOnClickListener { query.setText("") }

    topBar = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        setBackgroundColor(Theme.WHITE)
        setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 10f), Theme.dp(ctx, 14f), Theme.dp(ctx, 10f))

        val backBtn = FrameLayout(ctx).apply {
            val sz = Theme.dp(ctx, 40f)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { dismissSmoothly() }
            addView(
                Ui.iconView(ctx, IconType.CHEVRON_LEFT, Theme.TEXT_PRIMARY, 20f, 1.8f),
                FrameLayout.LayoutParams(Theme.dp(ctx, 20f), Theme.dp(ctx, 20f), Gravity.CENTER),
            )
        }
        addView(backBtn)
        addView(Ui.spacer(ctx, wDp = 4f))

        val pill = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
            layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 40f), 1f)
            setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 6f), 0)
            addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 17f))
            addView(Ui.spacer(ctx, wDp = 8f))
            addView(query)
            addView(clearBtn)
        }
        addView(pill)
    }
    root.addView(topBar)
    root.addView(Ui.hDivider(ctx))

    val results = Ui.vBox(ctx).apply {
        val hp = Theme.dp(ctx, 15f)
        setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 26f))
    }
    scroll = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        addView(results)
    }
    root.addView(scroll)

    data class FeatureEntry(
        val title: String,
        val subtitle: String,
        val icon: IconType,
        val keywords: String,
        val featured: Boolean = false,
        val action: () -> Unit,
    )

    val allFeatures = listOf(
        FeatureEntry("Best Offers", "Top deals & Cash Firta packs", IconType.CROWN, "deals discount cashback best offer", true) {
            app.push(PacksScreen(app, "Best Offer"))
        },
        FeatureEntry("Buy Packs", "Data, Voice & SMS packs", IconType.PACKS, "data voice sms combo plans", true) {
            app.openMainTab(MainTab.PACKS)
        },
        FeatureEntry("Recharge", "Pay online or scan recharge card", IconType.RECHARGE, "topup pin card esewa khalti connectips", true) {
            app.openMainTab(MainTab.RECHARGE)
        },
        FeatureEntry("Gift a Pack", "Send packs & redeem vouchers", IconType.GIFT, "send gift voucher", true) {
            app.push(GiftScreen(app))
        },
        FeatureEntry("Transfer & Request", "Send or request balance", IconType.TRANSFER, "balance transfer credit me send request", true) {
            app.push(TransferScreen(app))
        },
        FeatureEntry("Take Saapati", "Balance, Data, Voice & SMS loans", IconType.LOAN, "loan borrow credit saapati", true) {
            app.push(SaapatiScreen(app))
        },
        FeatureEntry("Ncell Services", "PAYG, HD Voice, eSIM & tools", IconType.SERVICES, "payg volte esim wifi calling tools", true) {
            app.push(ServicesScreen(app))
        },
        FeatureEntry("Usage & History", "Usage summary, logs & CDR", IconType.HISTORY, "cdr call log recharge history missed calls", true) {
            app.push(UsageHistoryScreen(app))
        },
        FeatureEntry("Play & Win", "Daily check-in & arcade games", IconType.GIFT, "games spin checkin quiz play win") {
            app.openMainTab(MainTab.GAMES)
        },
        FeatureEntry("Free SMS", "10 free daily Ncell-to-Ncell SMS", IconType.SMS, "text message daily sms") {
            app.push(FreeSmsScreen(app))
        },
        FeatureEntry("International Roaming", "Country rates & roaming packs", IconType.PLANE, "abroad travel international roaming") {
            app.push(RoamingScreen(app))
        },
        FeatureEntry("Ncell Rewardz", "Loyalty points, tier & redemptions", IconType.CROWN, "loyalty points bronze silver gold platinum") {
            app.push(RewardzScreen(app))
        },
        FeatureEntry("Request Balance (Credit Me)", "Ask another Ncell user for balance", IconType.WALLET, "request balance credit me") {
            app.push(TransferScreen(app, true))
        },
        FeatureEntry("My Account", "Profile, DND & security settings", IconType.PERSON, "profile dnd logout account settings") {
            app.push(ProfileScreen(app))
        },
        FeatureEntry("PIN / PUK", "View & copy SIM PIN/PUK codes", IconType.PIN, "sim pin puk unlock") {
            app.push(PinPukScreen(app))
        },
        FeatureEntry("Block SIM", "Suspend a lost or stolen SIM", IconType.BLOCK_SIM, "lost stolen suspend block sim") {
            app.push(SimBlockScreen(app))
        },
        FeatureEntry("Ncell Centres", "Find nearby stores & opening hours", IconType.LOCATION, "store shop office branch center centre") {
            app.push(CentersScreen(app))
        },
        FeatureEntry("Emergency Services", "Police, ambulance, fire & hotlines", IconType.SIREN, "police ambulance fire hotline emergency") {
            app.push(DirectoryScreen(app, true))
        },
        FeatureEntry("Toll Free Numbers", "Banks, wallets & helplines", IconType.TOLL, "helpline directory bank esewa khalti") {
            app.push(DirectoryScreen(app, false))
        },
    )

    data class PackEntry(
        val title: String,
        val priceText: String,
        val validity: String,
        val summary: String,
        val searchHay: String,
        val pack: JSONObject,
    )

    var cachedPacks = emptyList<PackEntry>()

    fun sectionHeader(label: String) = Ui.tv(ctx, label, 11.5f, Theme.TEXT_MUTED, weight = FontWeight.SEMIBOLD).apply {
        letterSpacing = 0.06f
        setPadding(Theme.dp(ctx, 4f), 0, 0, Theme.dp(ctx, 8f))
    }

    fun iconChip(icon: IconType, tint: Int = Theme.PURPLE, bg: Int = 0xFFF4EEFA.toInt()): FrameLayout {
        val sz = Theme.dp(ctx, 36f)
        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = Theme.roundRect(ctx, bg, 10f)
            val isz = Theme.dp(ctx, 18f)
            addView(
                Ui.iconView(ctx, icon, tint, 18f, 1.65f),
                FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
            )
        }
    }

    fun render(rawText: String) {
        val text = rawText.trim()
        clearBtn.visibility = if (text.isNotEmpty()) View.VISIBLE else View.GONE
        results.removeAllViews()
        scroll.scrollTo(0, 0)

        val matchedFeatures = if (text.isEmpty()) {
            allFeatures.filter { it.featured }
        } else {
            val q = text.lowercase(Locale.US)
            allFeatures.filter {
                it.title.lowercase(Locale.US).contains(q) ||
                    it.subtitle.lowercase(Locale.US).contains(q) ||
                    it.keywords.contains(q)
            }
        }

        if (matchedFeatures.isNotEmpty()) {
            results.addView(sectionHeader(if (text.isEmpty()) "QUICK ACTIONS" else "FEATURES"))
            val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 4f, elevationDp = 0.8f)
            for ((i, f) in matchedFeatures.withIndex()) {
                if (i > 0) {
                    card.addView(
                        Ui.hDivider(ctx, 0xFFF1F0F5.toInt()).apply {
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                marginStart = Theme.dp(ctx, 56f)
                                marginEnd = Theme.dp(ctx, 12f)
                            }
                        },
                    )
                }
                val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    background = Theme.ripple(Theme.roundRect(ctx, Color.TRANSPARENT, 10f))
                    setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 10f), Theme.dp(ctx, 10f), Theme.dp(ctx, 10f))
                    isClickable = true
                    setOnClickListener {
                        f.action()
                        dismissSmoothly(fast = true)
                    }
                    addView(iconChip(f.icon))
                    addView(Ui.spacer(ctx, wDp = 12f))
                    addView(
                        Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            addView(Ui.tv(ctx, f.title, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1))
                            addView(Ui.spacer(ctx, 1.5f))
                            addView(Ui.tv(ctx, f.subtitle, 12f, Theme.TEXT_SECONDARY, maxLines = 1))
                        },
                    )
                    addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_MUTED, 15f, 1.7f))
                }
                card.addView(row)
            }
            results.addView(card)
        }

        val matchedPacks = if (text.isNotEmpty()) {
            val q = text.lowercase(Locale.US)
            cachedPacks.filter { it.searchHay.contains(q) }.take(15)
        } else {
            emptyList()
        }

        if (matchedPacks.isNotEmpty()) {
            if (matchedFeatures.isNotEmpty()) results.addView(Ui.spacer(ctx, 16f))
            results.addView(sectionHeader("MATCHING PACKS"))
            val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 4f, elevationDp = 0.8f)
            for ((i, p) in matchedPacks.withIndex()) {
                if (i > 0) {
                    card.addView(
                        Ui.hDivider(ctx, 0xFFF1F0F5.toInt()).apply {
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                marginStart = Theme.dp(ctx, 56f)
                                marginEnd = Theme.dp(ctx, 12f)
                            }
                        },
                    )
                }
                val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    background = Theme.ripple(Theme.roundRect(ctx, Color.TRANSPARENT, 10f))
                    setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 10f), Theme.dp(ctx, 10f), Theme.dp(ctx, 10f))
                    isClickable = true
                    setOnClickListener {
                        PacksScreen.showPackDetailSheet(app, p.pack)
                        dismissSmoothly(fast = true)
                    }
                    addView(iconChip(IconType.PACKS, Theme.PURPLE, 0xFFF4EEFA.toInt()))
                    addView(Ui.spacer(ctx, wDp = 12f))
                    addView(
                        Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            addView(Ui.tv(ctx, p.title, 14f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1))
                            if (p.summary.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 1.5f))
                                addView(Ui.tv(ctx, p.summary, 12f, Theme.TEXT_SECONDARY, maxLines = 1))
                            }
                        },
                    )
                    addView(Ui.spacer(ctx, wDp = 8f))
                    addView(
                        Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            gravity = Gravity.END
                            addView(
                                Ui.tv(ctx, "Rs. ${p.priceText}", 14f, Theme.PURPLE, weight = FontWeight.SEMIBOLD, maxLines = 1),
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                            )
                            if (p.validity.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 2f))
                                addView(
                                    Ui.tv(ctx, p.validity, 11f, Theme.TEXT_MUTED, maxLines = 1),
                                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                                )
                            }
                        },
                    )
                }
                card.addView(row)
            }
            results.addView(card)
        }

        if (matchedFeatures.isEmpty() && matchedPacks.isEmpty()) {
            results.addView(Ui.emptyView(ctx, "No matching features or packs for \"$text\""))
        }
    }

    query.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = render(s?.toString().orEmpty())
    })
    render("")

    dialog.setContentView(root)
    dialog.window?.apply {
        setWindowAnimations(0)
        addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        @Suppress("DEPRECATION")
        clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setDimAmount(0f)
        setGravity(Gravity.TOP)
        setLayout(MATCH_PARENT, MATCH_PARENT)
        @Suppress("DEPRECATION")
        statusBarColor = Theme.WHITE
        @Suppress("DEPRECATION")
        navigationBarColor = Theme.PAGE_BG
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        @Suppress("DEPRECATION")
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    // Choreographed Apple-smooth reveal: silky fade + subtle header glide + results lift (zero layout thrash)
    root.alpha = 0f
    topBar.translationY = -Theme.dpF(ctx, 10f)
    scroll.translationY = Theme.dpF(ctx, 26f)
    scroll.scaleX = 0.985f
    scroll.scaleY = 0.985f
    scroll.alpha = 0f
    dialog.show()
    root.post {
        root.animate()
            .alpha(1f)
            .setDuration(230L)
            .setInterpolator(Anim.appleEase)
            .withLayer()
            .start()
        topBar.animate()
            .translationY(0f)
            .setDuration(270L)
            .setInterpolator(Anim.iosCurve)
            .withLayer()
            .start()
        scroll.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(310L)
            .setInterpolator(Anim.iosCurve)
            .withLayer()
            .start()
        query.requestFocus()
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT)
    }

    val account = app.store.activeMsisdnHint() ?: return
    val catalog = Async.run(
        work = {
            val saved = app.store.readCache(account, "plans_all")
            val seen = HashSet<String>()
            val out = ArrayList<PackEntry>()
            fun collect(arr: org.json.JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val pack = arr.optJSONObject(i) ?: continue
                    val title = PacksScreen.cleanPackTitle(pack)
                    if (title == "Ncell Pack" || PacksScreen.packPriceNum(pack) <= 0) continue
                    val price = PacksScreen.packPriceFormatted(pack)
                    val validity = PacksScreen.packValidity(pack)
                    val key = "${title.lowercase(Locale.US)}|$price|$validity"
                    if (!seen.add(key)) continue
                    val descLines = PacksScreen.packDescLines(pack)
                    val summary = descLines
                        .map { it.replace(Regex("^[✅•\\-*\\s]+"), "").replace(Regex("^(?:Benefit|Volume)\\s*:\\s*", RegexOption.IGNORE_CASE), "").trim() }
                        .firstOrNull { line ->
                            val l = line.lowercase(Locale.US)
                            line.isNotEmpty() && !l.matches(Regex("^price\\s*:\\s*\\d+(?:\\.\\d+)?.*$")) && !l.startsWith("validity:")
                        }
                        .orEmpty()
                    val hay = "$title $price rs.$price rs $price $validity ${descLines.joinToString(" ")}".lowercase(Locale.US)
                    out.add(PackEntry(title, price, validity, summary, hay, pack))
                }
            }
            collect(saved?.optJSONArray("bestOffers"))
            collect(saved?.optJSONArray("availablePackages"))
            out
        },
        onSuccess = {
            if (dialog.isShowing && app.store.activeMsisdnHint() == account && it.isNotEmpty()) {
                cachedPacks = it
                if (query.text.toString().trim().isNotEmpty()) {
                    render(query.text.toString())
                }
            }
        },
        onError = {},
    )
    dialog.setOnDismissListener { catalog.cancel() }
}
