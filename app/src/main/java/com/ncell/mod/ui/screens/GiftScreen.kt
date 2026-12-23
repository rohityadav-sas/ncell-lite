package com.ncell.mod.ui.screens

import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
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
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconDrawables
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

/** Clean, cohesive Gift a Pack screen with 3 swipeable tabs: Gift Packs, Vouchers, History. */
class GiftScreen(app: AppNavigator, initialTab: Int = 0) : Screen(app) {

    private enum class GiftSort(val label: String) {
        PRICE_DESC("Price ↓"),
        PRICE_ASC("Price ↑"),
        VALIDITY_DESC("Validity ↓"),
        VALIDITY_ASC("Validity ↑"),
    }

    private var activeTab = initialTab.coerceIn(0, 2) // 0=Gift Packs, 1=Vouchers, 2=History
    private var selectedCat = "All" // All, Data, Voice, SMS
    private var sortMode = GiftSort.PRICE_DESC
    private var searchQuery = ""
    private var historyFilter = "received" // received | purchased
    private var historyDescending = true
    private var loadingProducts = false
    private var allGiftProducts: List<JSONObject> = emptyList()

    private lateinit var tabBar: AnimatedTabBar
    private lateinit var syncStrip: SyncStrip
    private lateinit var giftChipsRow: LinearLayout
    private lateinit var giftListBox: LinearLayout
    private lateinit var voucherListBox: LinearLayout
    private lateinit var historyChipsRow: LinearLayout
    private lateinit var historyListBox: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchClearBtn: View

    private val initializedTabs = HashSet<Int>()
    private val updateSearch = Runnable { renderGiftList() }

    private fun filterPrefs() =
        ctx.applicationContext.getSharedPreferences("ncell_mod_prefs", android.content.Context.MODE_PRIVATE)

    private fun loadFilterPrefs() {
        val p = filterPrefs()
        sortMode = p.getString("gift_sort", null)?.let { n ->
            GiftSort.entries.firstOrNull { it.name == n }
        } ?: GiftSort.PRICE_DESC
        selectedCat = p.getString("gift_cat", "All") ?: "All"
        historyDescending = p.getBoolean("gift_hist_desc", true)
    }

    private fun saveFilterPrefs() {
        filterPrefs().edit()
            .putString("gift_sort", sortMode.name)
            .putString("gift_cat", selectedCat)
            .putBoolean("gift_hist_desc", historyDescending)
            .apply()
    }

    override fun buildView(): View {
        loadFilterPrefs()
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top Bar + Hairline SyncStrip directly underneath (100% consistent across all screens)
        root.addView(Ui.topBar(ctx, "Gift a Pack", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        // 3 clear, evenly spaced swipeable tabs
        tabBar = AnimatedTabBar(ctx, scrollable = false, verticalPaddingDp = 11.5f, labelSizeSp = 13.5f).apply {
            accentFor = { Theme.PINK }
        }
        root.addView(tabBar)
        root.addView(Ui.hDivider(ctx))

        // Page 0: Gift Packs (Search + Category/Sort chips + SwipeRefresh list)
        val giftPage = buildGiftPacksPage()
        // Page 1: Vouchers (SwipeRefresh list)
        val vouchersPage = buildVouchersPage()
        // Page 2: History (Received/Sent + Order chips + SwipeRefresh list)
        val historyPage = buildHistoryPage()

        fun ensureTabReady(idx: Int) {
            if (!initializedTabs.add(idx)) return
            loadTabInto(idx, forceRefresh = false)
        }

        val pager = SwipeTabPager(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            linkedTabBar = tabBar
            setPages(listOf(giftPage, vouchersPage, historyPage), activeTab)
            onPagePreview = { idx -> ensureTabReady(idx) }
            onPageSelected = { idx ->
                activeTab = idx
                ensureTabReady(idx)
            }
        }
        root.addView(pager)

        tabBar.setTabs(listOf("Gift Packs", "Vouchers", "History"), activeTab) { idx ->
            activeTab = idx
            ensureTabReady(idx)
            pager.setCurrentPage(idx, animate = true, notify = false)
        }
        ensureTabReady(activeTab)
        return root
    }

    private fun buildGiftPacksPage(): View {
        val page = Ui.vBox(ctx).apply { setBackgroundColor(Theme.PAGE_BG) }

        // Compact pill search bar matching PacksScreen
        val searchWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 10f))
            val pill = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 38f))
                setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 6f), 0)
                addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 16.5f))
                addView(Ui.spacer(ctx, wDp = 8f))
            }
            searchInput = EditText(ctx).apply {
                hint = "Search gift packs, GB, mins, Rs..."
                inputType = InputType.TYPE_CLASS_TEXT
                textSize = 14f
                typeface = Theme.font(ctx, FontWeight.REGULAR)
                setTextColor(Theme.TEXT_PRIMARY)
                setHintTextColor(Theme.TEXT_MUTED)
                background = null
                maxLines = 1
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        searchQuery = s?.toString()?.trim().orEmpty()
                        searchClearBtn.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                        removeCallbacks(updateSearch)
                        postDelayed(updateSearch, 85L)
                    }
                })
            }
            searchClearBtn = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 28f)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
                visibility = View.GONE
                isClickable = true
                setOnClickListener { searchInput.setText("") }
                addView(
                    Ui.iconView(ctx, IconType.CLOSE, Theme.TEXT_SECONDARY, 15f),
                    FrameLayout.LayoutParams(Theme.dp(ctx, 15f), Theme.dp(ctx, 15f), Gravity.CENTER),
                )
            }
            pill.addView(searchInput)
            pill.addView(searchClearBtn)
            addView(pill)
        }
        page.addView(searchWrap)
        page.addView(Ui.hDivider(ctx))

        // Clean category + sort pill row wrapped together with scroll so pull-to-refresh drops cleanly from under the search bar divider
        val body = Ui.vBox(ctx).apply { setBackgroundColor(Theme.PAGE_BG) }
        val chipsScroll = HorizontalScrollView(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            isHorizontalScrollBarEnabled = false
        }
        giftChipsRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 4f))
        }
        chipsScroll.addView(giftChipsRow)
        body.addView(chipsScroll)
        renderGiftChips()

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        giftListBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 8f), Theme.dp(ctx, 15f), Theme.dp(ctx, 22f))
        }
        scroll.addView(giftListBox)
        body.addView(scroll)
        page.addView(
            SwipeRefreshView(ctx, body, scrollTarget = scroll) { loadGiftProducts(forceRefresh = true) }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )
        return page
    }

    private fun buildVouchersPage(): View {
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        voucherListBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 14f), Theme.dp(ctx, 15f), Theme.dp(ctx, 22f))
        }
        scroll.addView(voucherListBox)
        return SwipeRefreshView(ctx, scroll) { loadVouchers(forceRefresh = true) }
    }

    private fun buildHistoryPage(): View {
        val body = Ui.vBox(ctx).apply { setBackgroundColor(Theme.PAGE_BG) }
        val chipsScroll = HorizontalScrollView(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            isHorizontalScrollBarEnabled = false
        }
        historyChipsRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 12f), Theme.dp(ctx, 16f), Theme.dp(ctx, 4f))
        }
        chipsScroll.addView(historyChipsRow)
        body.addView(chipsScroll)
        renderHistoryChips()

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        historyListBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 8f), Theme.dp(ctx, 15f), Theme.dp(ctx, 22f))
        }
        scroll.addView(historyListBox)
        body.addView(scroll)
        return SwipeRefreshView(ctx, body, scrollTarget = scroll) { loadHistory(forceRefresh = true) }
    }

    private fun renderGiftChips() {
        giftChipsRow.removeAllViews()
        // Sort cycle pill first (highlighted soft lavender)
        val sortPill = Ui.tv(ctx, sortMode.label, 12.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
            background = Theme.ripple(Theme.roundRect(ctx, 0xFFEDE2F8.toInt(), 18f, 0xFFD9C2F2.toInt(), 1f))
            setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener {
                val all = GiftSort.entries
                sortMode = all[(sortMode.ordinal + 1) % all.size]
                saveFilterPrefs()
                renderGiftChips()
                renderGiftList()
            }
        }
        giftChipsRow.addView(sortPill)
        giftChipsRow.addView(Ui.spacer(ctx, wDp = 8f))

        val cats = listOf("All", "Data", "Voice", "SMS")
        for ((i, cat) in cats.withIndex()) {
            val active = cat == selectedCat
            val chip = Ui.tv(
                ctx,
                cat,
                12.5f,
                if (active) Theme.WHITE else Theme.TEXT_PRIMARY,
                weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR,
            ).apply {
                background = Theme.ripple(
                    Theme.roundRect(
                        ctx,
                        if (active) Theme.PURPLE else Theme.WHITE,
                        18f,
                        if (active) Theme.PURPLE else Theme.DIVIDER,
                        1f,
                    ),
                )
                setPadding(Theme.dp(ctx, 13f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 13f), Theme.dp(ctx, 6.5f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener {
                    if (selectedCat == cat) return@setOnClickListener
                    selectedCat = cat
                    saveFilterPrefs()
                    renderGiftChips()
                    renderGiftList()
                }
            }
            giftChipsRow.addView(chip)
            if (i < cats.size - 1) giftChipsRow.addView(Ui.spacer(ctx, wDp = 7f))
        }
    }

    private fun renderHistoryChips() {
        historyChipsRow.removeAllViews()
        for ((key, label) in listOf("received" to "Received", "purchased" to "Sent")) {
            val active = historyFilter == key
            val chip = Ui.tv(
                ctx,
                label,
                12.5f,
                if (active) Theme.WHITE else Theme.TEXT_PRIMARY,
                weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR,
            ).apply {
                background = Theme.ripple(
                    Theme.roundRect(
                        ctx,
                        if (active) Theme.PURPLE else Theme.WHITE,
                        18f,
                        if (active) Theme.PURPLE else Theme.DIVIDER,
                        1f,
                    ),
                )
                setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 14f), Theme.dp(ctx, 6.5f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener {
                    if (historyFilter == key) return@setOnClickListener
                    historyFilter = key
                    renderHistoryChips()
                    loadHistory(forceRefresh = false)
                }
            }
            historyChipsRow.addView(chip)
            historyChipsRow.addView(Ui.spacer(ctx, wDp = 8f))
        }
        val orderChip = Ui.tv(
            ctx,
            if (historyDescending) "Newest ↓" else "Oldest ↑",
            12.5f,
            Theme.PURPLE,
            weight = FontWeight.MEDIUM,
        ).apply {
            background = Theme.ripple(Theme.roundRect(ctx, 0xFFEDE2F8.toInt(), 18f, 0xFFD9C2F2.toInt(), 1f))
            setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 12f), Theme.dp(ctx, 6.5f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener {
                historyDescending = !historyDescending
                saveFilterPrefs()
                renderHistoryChips()
                loadHistory(forceRefresh = false)
            }
        }
        historyChipsRow.addView(orderChip)
    }

    private fun loadTabInto(tab: Int, forceRefresh: Boolean) {
        when (tab) {
            0 -> loadGiftProducts(forceRefresh)
            1 -> loadVouchers(forceRefresh)
            else -> loadHistory(forceRefresh)
        }
    }

    private fun loadGiftProducts(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        if (allGiftProducts.isEmpty() && msisdn != null) {
            app.store.readCache(msisdn, "gift_products")?.optJSONArray("items")?.let { arr ->
                val list = ArrayList<JSONObject>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                if (list.isNotEmpty()) allGiftProducts = list
            }
        }
        val hasCached = allGiftProducts.isNotEmpty()
        if (hasCached) {
            renderGiftList()
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "gift_products", 60_000L)) {
                return
            }
        } else {
            giftListBox.removeAllViews()
            giftListBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        if (loadingProducts) return
        loadingProducts = true
        syncStrip.setSyncing(forceRefresh || hasCached)
        launch(
            work = { app.auth.authenticated { CommerceApi.giftProducts(it, "instant", "desc", "price") } },
            onSuccess = { resp ->
                loadingProducts = false
                syncStrip.setSyncing(false)
                val arr: JSONArray? = resp.optJSONArray("products")
                    ?: resp.optJSONArray("productList")
                    ?: resp.optJSONArray("giftProducts")
                val list = ArrayList<JSONObject>(arr?.length() ?: 0)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        // Strip heavy unused base64 PNGs so cache stays tiny and instant to parse.
                        val lean = JSONObject(obj.toString()).apply { remove("image") }
                        list.add(lean)
                    }
                }
                allGiftProducts = list
                if (msisdn != null) app.store.writeCache(msisdn, "gift_products", JSONObject().put("items", JSONArray(list)))
                renderGiftList()
            },
            onError = { err ->
                loadingProducts = false
                syncStrip.setSyncing(false)
                if (hasCached) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    giftListBox.removeAllViews()
                    giftListBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load gift packs") { loadGiftProducts(true) })
                }
            },
        )
    }

    private val dataRe = Regex("(?:\\bdata\\b|\\b\\d+(?:\\.\\d+)?\\s*(?:gb|mb)\\b|\\b(?:gb|mb)\\b)", RegexOption.IGNORE_CASE)
    private val voiceRe = Regex("(?:\\bvoice\\b|\\bcalls?\\b|\\b(?:\\d+\\s*)?mins?\\b|\\bminutes?\\b)", RegexOption.IGNORE_CASE)
    private val smsRe = Regex("\\bsms\\b", RegexOption.IGNORE_CASE)

    private fun giftKind(p: JSONObject): String {
        val cat = p.str("productCategory").uppercase(Locale.US)
        val hay = "${p.firstStr("name", "productName", "ncellName")} ${p.str("description")}"
        val hasData = dataRe.containsMatchIn(hay)
        val hasVoice = voiceRe.containsMatchIn(hay)
        val hasSms = smsRe.containsMatchIn(hay)
        return when {
            hasData && hasVoice -> "Combo"
            cat == "SMS" || (hasSms && !hasData && !hasVoice) -> "SMS"
            cat == "VOICE" || (hasVoice && !hasData) -> "Voice"
            cat == "DATA" || hasData -> "Data"
            else -> "Combo"
        }
    }

    private fun matchesCategory(p: JSONObject): Boolean = when (selectedCat) {
        "All" -> true
        "Data" -> giftKind(p).let { it == "Data" || it == "Combo" }
        "Voice" -> giftKind(p).let { it == "Voice" || it == "Combo" }
        "SMS" -> giftKind(p) == "SMS" || p.str("description").contains("sms", true)
        else -> true
    }

    private fun validityDays(p: JSONObject): Double {
        val rawVal = p.firstStr("validity", "validityDays", "duration", "validFor").toDoubleOrNull()
        if (rawVal != null) {
            return when (p.str("validityUom").uppercase(Locale.US)) {
                "MONTH", "MONTHS" -> rawVal * 30.0
                "HOUR", "HOURS" -> rawVal / 24.0
                else -> rawVal
            }
        }
        val desc = p.str("description")
        Regex("(\\d+)\\s*days?", RegexOption.IGNORE_CASE).find(desc)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it }
        Regex("(\\d+)\\s*months?", RegexOption.IGNORE_CASE).find(desc)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let {
            return if (it == 12.0) 365.0 else it * 30.0
        }
        return Double.POSITIVE_INFINITY
    }

    private fun validityLabel(p: JSONObject): String {
        val v = p.firstStr("validity", "validityDays", "duration", "validFor")
        val uom = p.str("validityUom").uppercase(Locale.US)
        if (v.isNotEmpty()) {
            val u = when {
                uom.isEmpty() || uom.startsWith("DAY") -> if (v == "1") "Day" else "Days"
                uom.startsWith("HOUR") -> if (v == "1") "Hour" else "Hours"
                uom.startsWith("MONTH") -> if (v == "1") "Month" else "Months"
                else -> uom.lowercase(Locale.US).replaceFirstChar { it.uppercase() }
            }
            return "$v $u"
        }
        val desc = p.str("description")
        Regex("(\\d+)\\s*days?", RegexOption.IGNORE_CASE).find(desc)?.groupValues?.getOrNull(1)?.let { d ->
            return "$d ${if (d == "1") "Day" else "Days"}"
        }
        Regex("(\\d+)\\s*months?", RegexOption.IGNORE_CASE).find(desc)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { mo ->
            val days = if (mo == 12) 365 else mo * 30
            return "$days Days"
        }
        return ""
    }

    private fun priceNum(p: JSONObject): Double =
        p.firstStr("totalPrice", "price").toDoubleOrNull() ?: Double.POSITIVE_INFINITY

    private fun priceFormatted(p: JSONObject): String {
        val n = priceNum(p)
        if (!n.isFinite()) return p.firstStr("totalPrice", "price").ifEmpty { "--" }
        return if (n == n.toLong().toDouble()) n.toLong().toString() else String.format(Locale.US, "%.2f", n)
    }

    private fun cleanGiftSummary(desc: String): String {
        return desc
            .replace(Regex("^Gift\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*Cannot be sent to postpaid\\.?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*at\\s+just\\s+Rs\\.?\\s*\\d+(?:\\.\\d+)?\\.?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*valid\\s+for\\s+\\d+\\s+(?:days?|months?|hours?)\\.?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ',')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    private fun renderGiftList() {
        giftListBox.removeAllViews()
        if (allGiftProducts.isEmpty()) {
            giftListBox.addView(Ui.emptyView(ctx, "No giftable packs found."))
            return
        }
        val q = searchQuery.lowercase(Locale.US)
        val filtered = allGiftProducts.filter { p ->
            matchesCategory(p) && (q.isEmpty() ||
                p.firstStr("name", "productName", "ncellName").lowercase(Locale.US).contains(q) ||
                p.str("description").lowercase(Locale.US).contains(q) ||
                priceFormatted(p).contains(q) ||
                validityLabel(p).lowercase(Locale.US).contains(q))
        }
        val sorted = when (sortMode) {
            GiftSort.PRICE_DESC -> filtered.sortedByDescending(::priceNum)
            GiftSort.PRICE_ASC -> filtered.sortedBy(::priceNum)
            GiftSort.VALIDITY_DESC -> filtered.sortedByDescending { val d = validityDays(it); if (d.isFinite()) d else -1.0 }
            GiftSort.VALIDITY_ASC -> filtered.sortedBy(::validityDays)
        }

        if (sorted.isEmpty()) {
            giftListBox.addView(Ui.emptyView(ctx, if (q.isNotEmpty()) "No gift packs matching \"$searchQuery\"" else "No gift packs in $selectedCat"))
            return
        }
        val shown = sorted.size
        val total = allGiftProducts.size
        val countLabel = if (shown < total) {
            "$shown of $total gift pack${if (total == 1) "" else "s"}"
        } else {
            "$total gift pack${if (total == 1) "" else "s"}"
        }
        giftListBox.addView(
            Ui.tv(ctx, countLabel, 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setPadding(0, 0, Theme.dp(ctx, 2f), Theme.dp(ctx, 8f))
            },
        )
        giftListBox.addCards(sorted, 10f, ::buildGiftCard)
    }

    /** Clean, cohesive Gift Pack card matching redesigned PacksScreen cards (zero ribbons or repeated footers). */
    private fun buildGiftCard(p: JSONObject): View {
        val id = p.str("id")
        val name = p.firstStr("name", "productName", "ncellName").ifEmpty { "Gift Pack" }
        val price = priceFormatted(p)
        val validity = validityLabel(p)
        val rawDesc = p.str("description")
        val summary = cleanGiftSummary(rawDesc).ifEmpty { rawDesc }
        val kind = giftKind(p)

        val (badgeBg, badgeFg, stripIcon, stripTint) = when (kind) {
            "Voice" -> Quad(0xFFE0F4F5.toInt(), 0xFF007985.toInt(), IconType.PHONE, 0xFF00838F.toInt())
            "SMS" -> Quad(0xFFFCE8F2.toInt(), 0xFFD81B60.toInt(), IconType.SMS, 0xFFD81B60.toInt())
            "Data" -> Quad(0xFFF2E9FB.toInt(), Theme.PURPLE, IconType.DATA, Theme.PURPLE)
            else -> Quad(0xFFF2E9FB.toInt(), Theme.PURPLE, IconType.GIFT, Theme.PURPLE)
        }

        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { openSendGiftSheet(id, name, price, validity, summary, rawDesc) }
        }

        // Row 1: Category badge pill + Pack title
        card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(Ui.tv(ctx, kind, 11f, badgeFg, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                background = Theme.roundRect(ctx, badgeBg, 6f)
                setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f))
            })
            addView(Ui.spacer(ctx, wDp = 8f))
            addView(Ui.tv(ctx, name, 13.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        })
        card.addView(Ui.spacer(ctx, 6f))

        // Row 2: Hero Price + Validity pill | Clean Purple "Gift" button
        card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            val left = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, "Rs. $price", 20.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                if (validity.isNotEmpty()) {
                    addView(Ui.spacer(ctx, wDp = 8f))
                    addView(Ui.tv(ctx, validity, 11.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                        background = Theme.roundRect(ctx, 0xFFF3F1F7.toInt(), 8f)
                        setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f))
                    })
                }
            }
            addView(left)
            val giftIconSz = Theme.dp(ctx, 15f)
            val giftBtn = Ui.tv(ctx, "Gift", 13.5f, Theme.WHITE, weight = FontWeight.SEMIBOLD).apply {
                val mark = IconDrawables.get(ctx, IconType.GIFT, Theme.WHITE)
                mark?.setBounds(0, 0, giftIconSz, giftIconSz)
                setCompoundDrawablesRelative(mark, null, null, null)
                compoundDrawablePadding = Theme.dp(ctx, 6f)
                gravity = Gravity.CENTER
                background = Theme.ripple(Theme.roundRect(ctx, Theme.PURPLE, 10f), 0x33FFFFFF)
                setPadding(Theme.dp(ctx, 15f), 0, Theme.dp(ctx, 15f), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 36f))
                minimumWidth = Theme.dp(ctx, 78f)
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener { openSendGiftSheet(id, name, price, validity, summary, rawDesc) }
            }
            addView(giftBtn)
        })

        // Row 3: Soft tinted benefit strip matching PacksScreen
        if (summary.isNotEmpty()) {
            card.addView(Ui.spacer(ctx, 10f))
            card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 10f)
                setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 8f), Theme.dp(ctx, 10f), Theme.dp(ctx, 8f))
                addView(Ui.iconView(ctx, stripIcon, stripTint, 14f, 1.6f))
                addView(Ui.spacer(ctx, wDp = 7f))
                addView(Ui.tv(ctx, summary, 12.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 2).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setLineSpacing(Theme.dpF(ctx, 1.5f), 1f)
                })
            })
        }

        return card
    }

    private fun openSendGiftSheet(
        productId: String,
        name: String,
        price: String,
        validity: String,
        summary: String,
        rawDesc: String,
    ) {
        val prepaidOnly = rawDesc.contains("postpaid", ignoreCase = true)
        app.showBottomSheet("Send Gift") { dismiss ->
            ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addView(
                    Ui.vBox(ctx).apply {
                        val p = Theme.dp(ctx, 20f)
                        setPadding(p, Theme.dp(ctx, 14f), p, Theme.dp(ctx, 22f))

                        // Hero summary card matching Pack Details redesign
                        addView(Ui.vBox(ctx).apply {
                            background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 14f, 0xFFEAE3F5.toInt(), 1f)
                            setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 13f), Theme.dp(ctx, 14f), Theme.dp(ctx, 13f))
                            addView(Ui.tv(ctx, name, 14f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                            addView(Ui.spacer(ctx, 5f))
                            addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                addView(Ui.tv(ctx, "Rs. $price", 22f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                                if (validity.isNotEmpty()) {
                                    addView(Ui.spacer(ctx, wDp = 10f))
                                    addView(Ui.tv(ctx, validity, 12f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM).apply {
                                        background = Theme.roundRect(ctx, Theme.WHITE, 8f, 0xFFE6E0F0.toInt(), 1f)
                                        setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f))
                                    })
                                }
                            })
                            if (summary.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 8f))
                                addView(Ui.tv(ctx, summary, 13f, Theme.TEXT_SECONDARY).apply {
                                    setLineSpacing(Theme.dpF(ctx, 1.5f), 1f)
                                })
                            }
                            if (prepaidOnly) {
                                addView(Ui.spacer(ctx, 6f))
                                addView(Ui.tv(ctx, "Can be gifted to Ncell prepaid numbers only.", 11.5f, Theme.TEXT_MUTED))
                            }
                        })
                        addView(Ui.spacer(ctx, 16f))

                        addView(Ui.tv(ctx, "Recipient Ncell Number", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                        addView(Ui.spacer(ctx, 7f))
                        val numIn = EditText(ctx).apply {
                            hint = "98XXXXXXXX"
                            inputType = InputType.TYPE_CLASS_PHONE
                            textSize = 15f
                            typeface = Theme.font(ctx, FontWeight.MEDIUM)
                            setTextColor(Theme.TEXT_PRIMARY)
                            setHintTextColor(Theme.TEXT_MUTED)
                            background = null
                            filters = arrayOf(InputFilter.LengthFilter(14))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                        }
                        addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f, Theme.DIVIDER, 1f)
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 46f))
                            setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 6f), 0)
                            addView(numIn)
                            addView(contactPicker(app, numIn))
                        })
                        addView(Ui.spacer(ctx, 14f))

                        addView(Ui.tv(ctx, "Personal Message (Optional)", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                        addView(Ui.spacer(ctx, 7f))
                        val msgIn = Ui.outlinedInput(ctx, "Enjoy this gift!", InputType.TYPE_CLASS_TEXT, 100).apply {
                            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f, Theme.DIVIDER, 1f)
                        }
                        addView(msgIn)
                        addView(Ui.spacer(ctx, 20f))

                        var busy = false
                        addView(Ui.primaryButton(ctx, "Send Gift · Rs. $price", Theme.PURPLE, 12f, 48f) {
                            if (busy) return@primaryButton
                            val rec = numIn.text.toString().trim()
                            if (rec.isEmpty()) {
                                Anim.shake(numIn)
                                Ui.toast(ctx, "Enter recipient Ncell number")
                                return@primaryButton
                            }
                            busy = true
                            launchWithLoader(
                                work = {
                                    app.auth.authenticated { acc ->
                                        CommerceApi.giftPurchase(
                                            acc,
                                            productId = productId,
                                            gifteeMsisdn = rec,
                                            gifterName = acc.msisdn,
                                            message = msgIn.text.toString().trim().ifEmpty { null },
                                        )
                                    }
                                },
                                onSuccess = {
                                    busy = false
                                    dismiss()
                                    app.showDialog("Gift Sent!", "$name has been gifted to $rec.", positiveLabel = "OK")
                                },
                                onError = { err ->
                                    busy = false
                                    app.showDialog("Gift Failed", err.message ?: "Unable to send gift", positiveLabel = "OK")
                                },
                                onCancel = { busy = false },
                            )
                        }.apply { textSize = 15.5f })
                    },
                )
            }
        }
    }

    private fun loadVouchers(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val cacheKey = "gift_vouchers"
        fun renderVouchers(resp: JSONObject) {
            voucherListBox.removeAllViews()
            val arr = resp.optJSONArray("receivedVouchers") ?: resp.optJSONArray("vouchers")
                ?: resp.optJSONArray("voucherList") ?: resp.optJSONArray("data")
            if (arr == null || arr.length() == 0) {
                voucherListBox.addView(Ui.emptyView(ctx, "No gift vouchers received yet."))
                return
            }
            val entries = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            voucherListBox.addCards(entries, 10f) { v ->
                val id = v.firstStr("voucherId", "id")
                val title = v.firstStr("productName", "voucherName", "name").ifEmpty { "Gift Voucher" }
                val from = v.firstStr("senderMsisdn", "fromMsisdn", "sender")
                Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
                    addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                        val iconSq = FrameLayout(ctx).apply {
                            val sz = Theme.dp(ctx, 38f)
                            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                            background = Theme.roundRect(ctx, 0xFFF2E9FB.toInt(), 10f)
                            addView(
                                Ui.iconView(ctx, IconType.GIFT, Theme.PURPLE, 19f),
                                FrameLayout.LayoutParams(Theme.dp(ctx, 19f), Theme.dp(ctx, 19f), Gravity.CENTER),
                            )
                        }
                        addView(iconSq)
                        addView(Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            addView(Ui.tv(ctx, title, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                            if (from.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 2f))
                                addView(Ui.tv(ctx, "From $from", 12.5f, Theme.TEXT_SECONDARY))
                            }
                        })
                        addView(Ui.spacer(ctx, wDp = 8f))
                        addView(
                            Ui.primaryButton(ctx, "Redeem", Theme.PURPLE, 10f, 36f) {
                                launchWithLoader(
                                    work = { app.auth.authenticated { CommerceApi.activateVoucher(it, id) } },
                                    onSuccess = {
                                        Ui.toast(ctx, "Voucher redeemed!")
                                        loadVouchers(forceRefresh = true)
                                    },
                                    onError = { err -> app.showDialog("Redeem Failed", err.message ?: "Failed", positiveLabel = "OK") },
                                )
                            }.apply {
                                textSize = 13f
                                setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 14f), 0)
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 36f))
                            },
                        )
                    })
                }
            }
        }

        val cached = msisdn?.let { app.store.readCache(it, cacheKey) }
        if (cached != null) {
            renderVouchers(cached)
            if (!forceRefresh && app.store.isFresh(msisdn, cacheKey, 60_000L)) return
        } else {
            voucherListBox.removeAllViews()
            voucherListBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        syncStrip.setSyncing(forceRefresh || cached != null)
        launch(
            work = { app.auth.authenticated { CommerceApi.giftVouchers(it) } },
            onSuccess = { resp ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, cacheKey, resp)
                renderVouchers(resp)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (cached != null) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    voucherListBox.removeAllViews()
                    voucherListBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load vouchers") { loadVouchers(true) })
                }
            },
        )
    }

    private fun loadHistory(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val dir = historyFilter
        val order = if (historyDescending) "desc" else "asc"
        val cacheKey = "gift_history_${dir}_$order"
        fun renderHist(resp: JSONObject) {
            historyListBox.removeAllViews()
            val arr = resp.optJSONArray("products") ?: resp.optJSONArray("giftHistoryList")
                ?: resp.optJSONArray("historyList") ?: resp.optJSONArray("gifts")
                ?: resp.optJSONArray("history") ?: resp.optJSONArray("data") ?: resp.optJSONArray("giftHistory")
            if (arr == null || arr.length() == 0) {
                val emptyText = if (dir == "purchased") "No sent gifts yet." else "No received gifts yet."
                historyListBox.addView(Ui.emptyView(ctx, emptyText))
                return
            }
            val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            historyListBox.addCards(items, 10f) { g ->
                val title = g.firstStr("productName", "name", "packName").ifEmpty { "Gift Pack" }
                val peer = g.firstStr("receiverMsisdn", "senderMsisdn", "msisdn")
                val date = NepalTime.formatFriendlyDate(g.firstStr("createdDate", "giftDate", "date"))
                Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
                    addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                        val iconSq = FrameLayout(ctx).apply {
                            val sz = Theme.dp(ctx, 36f)
                            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                            background = Theme.roundRect(ctx, if (dir == "purchased") 0xFFF2E9FB.toInt() else 0xFFFCE8F2.toInt(), 10f)
                            addView(
                                Ui.iconView(ctx, IconType.GIFT, if (dir == "purchased") Theme.PURPLE else Theme.PINK, 18f),
                                FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                            )
                        }
                        addView(iconSq)
                        addView(Ui.vBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            addView(Ui.tv(ctx, title, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                            val sub = listOf(
                                peer.takeIf { it.isNotEmpty() }?.let { if (dir == "purchased") "To $it" else "From $it" }.orEmpty(),
                                date,
                            ).filter { it.isNotEmpty() }.joinToString("  •  ")
                            if (sub.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 3f))
                                addView(Ui.tv(ctx, sub, 12.5f, Theme.TEXT_SECONDARY))
                            }
                        })
                    })
                }
            }
        }

        val cached = msisdn?.let { app.store.readCache(it, cacheKey) }
        if (cached != null) {
            renderHist(cached)
            if (!forceRefresh && app.store.isFresh(msisdn, cacheKey, 60_000L)) return
        } else {
            historyListBox.removeAllViews()
            historyListBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        syncStrip.setSyncing(forceRefresh || cached != null)
        launch(
            work = { app.auth.authenticated { CommerceApi.giftHistory(it, dir, order) } },
            onSuccess = { resp ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, cacheKey, resp)
                if (historyFilter == dir) renderHist(resp)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (cached != null) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    historyListBox.removeAllViews()
                    historyListBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load history") { loadHistory(true) })
                }
            },
        )
    }

    override fun onDestroy() {
        if (::searchInput.isInitialized) searchInput.removeCallbacks(updateSearch)
        super.onDestroy()
    }

    private data class Quad(val bg: Int, val fg: Int, val icon: IconType, val tint: Int)
}
