package com.ncell.mod.ui.screens

import com.ncell.mod.ui.addCards
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.core.NcellFormat
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FlowLayout
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SwipeTabPager
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Clean, streamlined Packs catalog with cross-category search and persisted sort/filter preferences. */
class PacksScreen(app: AppNavigator, private val initialCategory: String? = null) : Screen(app) {

    private enum class SortMode(val label: String) {
        DEFAULT("Recommended"),
        PRICE_ASC("Price: Low → High"),
        PRICE_DESC("Price: High → Low"),
        VALIDITY_ASC("Validity: Short → Long"),
        VALIDITY_DESC("Validity: Long → Short"),
    }

    private class TabPage(
        val category: String,
        val root: View,
        val scroll: ScrollView,
        val listBox: LinearLayout,
        val swipeRefresh: SwipeRefreshView,
    ) {
        var dirty: Boolean = true
    }

    private lateinit var tabBar: AnimatedTabBar
    private lateinit var tabPager: SwipeTabPager
    private lateinit var overlayWrap: View
    private lateinit var overlayScroll: ScrollView
    private lateinit var overlayListBox: LinearLayout
    private lateinit var overlaySwipeRefresh: SwipeRefreshView
    private lateinit var searchInput: EditText
    private lateinit var syncStrip: com.ncell.mod.ui.SyncStrip
    private lateinit var searchClearBtn: View
    private lateinit var sortBtn: FrameLayout
    private lateinit var sortIconView: android.widget.ImageView
    private val tabPages = LinkedHashMap<String, TabPage>()

    private var bestOffers: List<JSONObject> = emptyList()
    private val packagesByCategory = LinkedHashMap<String, MutableList<JSONObject>>()
    private val loadedTabs = HashSet<String>()
    private var fetchGeneration = 0
    private val defaultOrder = listOf("Best Offer", "DATA & VOICE", "VOICE", "SMS")
    private var categories = defaultOrder
    private fun categoryOrder(label: String) = defaultOrder.indexOfFirst { it.equals(label, true) }.takeIf { it >= 0 } ?: Int.MAX_VALUE
    private var selectedTab = initialCategory?.takeUnless { it.equals("Roaming", true) } ?: "DATA & VOICE"

    private fun displayTabName(raw: String): String = when (raw.uppercase(Locale.US)) {
        "BEST OFFER" -> "Best Offer"
        "DATA & VOICE" -> "Data & Voice"
        "VOICE" -> "Voice"
        "SMS" -> "SMS"
        else -> raw
    }

    private var searchQuery = ""
    private val updateSearch = Runnable {
        syncDisplayMode()
        if (searchQuery.isNotEmpty()) overlayScroll.scrollTo(0, 0)
        renderCurrentView()
    }
    private var voiceFilter: IntRange? = null
    private fun voiceMinutes(pkg: JSONObject): Int? {
        val calls = parseAccounts(pkg).firstOrNull { it.icon == IconType.PHONE } ?: return null
        return if (calls.amount.contains("unlimited", true)) Int.MAX_VALUE
            else calls.amount.replace(",", "").toDoubleOrNull()?.toInt()
    }
    private var minPriceFilter: Double? = null
    private var maxPriceFilter: Double? = null
    private var sortMode: SortMode = SortMode.DEFAULT

    private val cacheTtlMs = 5 * 60 * 1000L

    private fun filterPrefs() =
        ctx.applicationContext.getSharedPreferences("ncell_mod_prefs", android.content.Context.MODE_PRIVATE)

    private fun loadFilterPrefs() {
        val p = filterPrefs()
        sortMode = p.getString("packs_sort", null)?.let { name ->
            SortMode.entries.firstOrNull { it.name == name }
        } ?: SortMode.DEFAULT
        minPriceFilter = p.getString("packs_min_price", "")?.toDoubleOrNull()
        maxPriceFilter = p.getString("packs_max_price", "")?.toDoubleOrNull()
        val mLo = p.getInt("packs_voice_min", -1)
        val mHi = p.getInt("packs_voice_max", -1)
        voiceFilter = if (mLo >= 0 && mHi >= mLo) mLo..mHi else null
    }

    private fun saveFilterPrefs() {
        filterPrefs().edit()
            .putString("packs_sort", sortMode.name)
            .putString("packs_min_price", minPriceFilter?.toString().orEmpty())
            .putString("packs_max_price", maxPriceFilter?.toString().orEmpty())
            .putInt("packs_voice_min", voiceFilter?.first ?: -1)
            .putInt("packs_voice_max", voiceFilter?.last ?: -1)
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

        // Top Bar: "Packs" + Filter/Sort button
        sortIconView = Ui.iconView(ctx, IconType.SLIDERS, Theme.TEXT_PRIMARY, 18f, 1.6f)
        sortBtn = FrameLayout(ctx).apply {
            val sz = Theme.dp(ctx, 36f)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = Theme.ripple(Theme.circle(ctx, Ui.HEADER_CIRCLE))
            isClickable = true
            contentDescription = "Filter and sort"
            Ui.attachPressScale(this)
            setOnClickListener { showPackFilterSheet() }
            addView(sortIconView, FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER))
        }
        root.addView(Ui.topBar(ctx, "Packs", if (initialCategory != null) ({ app.pop() }) else null, sortBtn))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        // Compact Pill Search Bar (searches across ALL categories when typing)
        val searchBarWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 6f))
        }
        val searchBox = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 38f))
            setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 6f), 0)
            addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 16.5f))
            addView(Ui.spacer(ctx, wDp = 8f))
        }
        searchInput = EditText(ctx).apply {
            hint = "Search packs, GB, mins, Rs..."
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
        searchBox.addView(searchInput)
        searchBox.addView(searchClearBtn)
        searchBarWrap.addView(searchBox)
        root.addView(searchBarWrap)

        // Clean 4-Tab Category Bar (fits 100% across width with zero horizontal overflow)
        val tabBarWrap = Ui.vBox(ctx).apply { setBackgroundColor(Theme.WHITE) }
        tabBar = AnimatedTabBar(ctx, scrollable = false, verticalPaddingDp = 11f, labelSizeSp = 13f)
        tabBar.accentFor = { Theme.PINK }
        tabBarWrap.addView(tabBar)
        root.addView(tabBarWrap)
        root.addView(Ui.hDivider(ctx))

        // True 1:1 full-width side-by-side tab pager for catalog categories
        val contentSlot = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tabPager = SwipeTabPager(ctx).apply {
            linkedTabBar = tabBar
            swipeEnabled = { searchQuery.isEmpty() }
            onPagePreview = { idx ->
                categories.getOrNull(idx)?.let { ensurePageRendered(it) }
            }
            onPageSelected = { idx ->
                categories.getOrNull(idx)?.let { cat ->
                    selectedTab = cat
                    ensurePageRendered(cat)
                    updateHeaderButtons()
                }
            }
        }
        contentSlot.addView(tabPager, FrameLayout.LayoutParams(-1, -1))

        // Overlay surface for Cross-Category Search results
        overlayScroll = ScrollView(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        overlayListBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 10f), Theme.dp(ctx, 15f), Theme.dp(ctx, 22f))
        }
        overlayScroll.addView(overlayListBox)
        overlaySwipeRefresh = SwipeRefreshView(ctx, overlayScroll) {
            fetchPlans(fromSwipe = true)
        }.apply {
            visibility = View.GONE
        }
        overlayWrap = overlaySwipeRefresh
        contentSlot.addView(overlayWrap, FrameLayout.LayoutParams(-1, -1))
        root.addView(contentSlot)

        setupTabs()
        syncDisplayMode()
        updateHeaderButtons()
        loadCacheOrFetch()
        return root
    }

    private fun isOverlayMode(): Boolean = searchQuery.isNotEmpty()

    private fun syncDisplayMode() {
        val overlay = isOverlayMode()
        val nextPagerVis = if (overlay) View.GONE else View.VISIBLE
        val nextOverlayVis = if (overlay) View.VISIBLE else View.GONE
        if (tabPager.visibility != nextPagerVis || overlayWrap.visibility != nextOverlayVis) {
            tabPager.visibility = nextPagerVis
            overlayWrap.visibility = nextOverlayVis
            val shown = if (overlay) overlayWrap else tabPager
            shown.animate().cancel()
            shown.alpha = 0f
            shown.animate().alpha(1f).setDuration(180L).setInterpolator(Anim.appleEase).withLayer().start()
        }
    }

    private fun packSubCode(pkg: JSONObject): String =
        pkg.optJSONObject("techInfo").str("subscriptionCode")
            .ifEmpty { pkg.firstStr("subscriptionCode", "productCode", "id") }

    private fun loadCacheOrFetch() {
        val number = app.store.activeMsisdnHint() ?: return
        val generation = fetchGeneration
        renderList()
        launch(
            work = {
                val cached = app.store.readCache(number, "plans_all")
                cached to !app.store.isFresh(number, "plans_all", cacheTtlMs)
            },
            onSuccess = { (data, stale) ->
                if (generation != fetchGeneration || number != app.store.activeMsisdnHint()) return@launch
                if (data != null) applyPlansJson(data)
                if (stale) fetchPlans(fromSwipe = false)
            },
            onError = { if (generation == fetchGeneration) fetchPlans(fromSwipe = false) },
        )
    }

    private fun finishAllSwipes() {
        overlaySwipeRefresh.finishRefresh()
        for (p in tabPages.values) p.swipeRefresh.finishRefresh()
    }

    private fun fetchPlans(fromSwipe: Boolean) {
        val acc = app.store.activeAccount()
        if (acc == null) {
            if (fromSwipe) finishAllSwipes()
            return
        }
        val gen = ++fetchGeneration
        val hasCachedContent = packagesByCategory.values.any { it.isNotEmpty() } || bestOffers.isNotEmpty()
        syncStrip.setSyncing(fromSwipe || hasCachedContent)
        if (fromSwipe || !hasCachedContent) {
            loadedTabs.clear()
        }
        var pendingStreams = 2 // 1 for Best Offer + 1 for queryCategories (expands when categories arrive)
        var anyError: Throwable? = null

        fun persistMergedCache() {
            // Responses are read-only after publication. Snapshot the category map before
            // encoding on IO, then commit only if this screen and refresh are still current.
            val groups = LinkedHashMap(packagesByCategory)
            val offers = bestOffers
            launch(
                work = {
                    val merged = JSONArray()
                    for (group in groups.values) for (pkg in group) merged.put(pkg)
                    JSONObject()
                        .put("bestOffers", JSONArray(offers))
                        .put("availablePackages", merged)
                        .put("categories", JSONArray(groups.keys))
                        .toString()
                },
                onSuccess = { json ->
                    if (gen == fetchGeneration && app.store.activeMsisdnHint() == acc.msisdn)
                        app.store.writeEncodedCache(acc.msisdn, "plans_all", json)
                },
                onError = { /* Keep the last usable cache. */ },
            )
        }

        fun onStreamFinished() {
            if (gen != fetchGeneration) return
            pendingStreams--
            if (pendingStreams <= 0) {
                syncStrip.setSyncing(false)
                if (fromSwipe) finishAllSwipes()
                if (packagesByCategory.values.any { it.isNotEmpty() } || bestOffers.isNotEmpty()) {
                    persistMergedCache()
                } else if (anyError != null) {
                    val targetBox = if (isOverlayMode()) overlayListBox else tabPages[selectedTab]?.listBox ?: overlayListBox
                    targetBox.removeAllViews()
                    targetBox.addView(Ui.errorCard(ctx, anyError?.message ?: "Failed to load packs") { fetchPlans(false) })
                }
            }
        }

        // Stream 1: Best Offers in parallel immediately (does not wait for queryCategories!)
        launch(
            work = {
                val raw = app.auth.authenticated { AccountApi.bestOffers(it) }
                val norm = ArrayList<JSONObject>(raw.length())
                for (i in 0 until raw.length()) {
                    raw.optJSONObject(i)?.let { norm.add(AccountApi.normalizeBestOffer(it)) }
                }
                norm
            },
            onSuccess = { list ->
                if (gen != fetchGeneration) return@launch
                bestOffers = list
                loadedTabs.add("Best Offer")
                invalidatePage("Best Offer")
                if (isOverlayMode()) renderOverlay()
                onStreamFinished()
            },
            onError = { err ->
                if (gen != fetchGeneration) return@launch
                anyError = err
                loadedTabs.add("Best Offer")
                if (bestOffers.isEmpty()) invalidatePage("Best Offer")
                onStreamFinished()
            },
        )

        // Stream 2: Fetch category IDs, then fan out DATA & VOICE, VOICE, SMS independently
        launch(
            work = {
                val cats = app.auth.authenticated { AccountApi.queryCategories(it) }
                data class CatTarget(val catId: Long, val tagId: Long, val displayName: String)
                val targets = ArrayList<CatTarget>()
                val seen = HashSet<Long>()
                for (i in 0 until cats.length()) {
                    val cat = cats.optJSONObject(i) ?: continue
                    val name = cat.optString("name")
                    if (name != "GSM_DATA" && name != "GSM_VOICE" && name != "GSM_SMS") continue
                    val catId = when (val rawId = cat.opt("id")) {
                        is Number -> rawId.toLong()
                        is String -> rawId.trim().toLongOrNull()
                        else -> null
                    } ?: continue
                    if (!seen.add(catId)) continue
                    val display = cat.optString("displayName").trim().ifEmpty { name }
                    val tags = cat.optJSONArray("tags") ?: JSONArray()
                    var tagId = catId
                    for (t in 0 until tags.length()) {
                        val tag = tags.optJSONObject(t) ?: continue
                        if (tag.optString("name").trim().equals("All Packs", ignoreCase = true)) {
                            val tid = when (val rawTid = tag.opt("id")) {
                                is Number -> rawTid.toLong()
                                is String -> rawTid.trim().toLongOrNull()
                                else -> null
                            }
                            if (tid != null) tagId = tid
                            break
                        }
                    }
                    targets.add(CatTarget(catId, tagId, display))
                }
                targets
            },
            onSuccess = { targets ->
                if (gen != fetchGeneration) return@launch
                if (targets.isNotEmpty()) {
                    val newCats = mutableListOf("Best Offer")
                    for (t in targets) if (!newCats.contains(t.displayName)) newCats.add(t.displayName)
                    newCats.sortBy(::categoryOrder)
                    if (newCats != categories) {
                        categories = newCats
                        if (selectedTab !in categories) selectedTab = categories.getOrElse(1) { "Best Offer" }
                        setupTabs()
                    }
                    // Prioritize currently selected tab first so its HTTP request hits the wire immediately!
                    val ordered = targets.sortedBy { if (it.displayName.equals(selectedTab, ignoreCase = true)) 0 else 1 }
                    pendingStreams += ordered.size
                    for (target in ordered) {
                        launch(
                            work = {
                                val arr = app.auth.authenticated { AccountApi.categoryPlans(it, target.catId, "") }
                                val list = ArrayList<JSONObject>(arr.length())
                                val seenIds = HashSet<String>()
                                for (j in 0 until arr.length()) {
                                    val pkg = arr.optJSONObject(j) ?: continue
                                    val idStr = pkg.opt("id")?.toString()?.trim().orEmpty()
                                    if (idStr.isNotEmpty() && !seenIds.add(idStr)) continue
                                    pkg.apply {
                                        put("categoryId", target.tagId)
                                        put("categoryName", target.displayName)
                                    }
                                    list.add(pkg)
                                }
                                list
                            },
                            onSuccess = { list ->
                                if (gen != fetchGeneration) return@launch
                                packagesByCategory[target.displayName] = list
                                loadedTabs.add(target.displayName)
                                invalidatePage(target.displayName)
                                if (isOverlayMode()) renderOverlay()
                                onStreamFinished()
                            },
                            onError = { err ->
                                if (gen != fetchGeneration) return@launch
                                anyError = err
                                loadedTabs.add(target.displayName)
                                if (currentCategoryPackages(target.displayName).isEmpty()) invalidatePage(target.displayName)
                                onStreamFinished()
                            },
                        )
                    }
                }
                onStreamFinished()
            },
            onError = { err ->
                if (gen != fetchGeneration) return@launch
                anyError = err
                for (c in categories) if (c != "Best Offer") loadedTabs.add(c)
                if (fromSwipe) Ui.toast(ctx, err.message ?: "Refresh failed")
                onStreamFinished()
            },
        )
    }

    private fun applyPlansJson(json: JSONObject) {
        bestOffers = jsonArrayToList(json.optJSONArray("bestOffers"))
        packagesByCategory.clear()
        jsonArrayToList(json.optJSONArray("availablePackages"))
            .groupByTo(packagesByCategory) { it.str("categoryName") }
        packagesByCategory.remove("")
        val cats = mutableListOf("Best Offer")
        val catArr = json.optJSONArray("categories")
        if (catArr != null && catArr.length() > 0) {
            for (i in 0 until catArr.length()) {
                val c = catArr.optString(i).trim()
                if (c.isNotEmpty() && !cats.contains(c)) cats.add(c)
            }
        } else {
            for (c in packagesByCategory.keys) if (!cats.contains(c)) cats.add(c)
        }
        if (cats.size > 1) categories = cats.sortedBy(::categoryOrder).distinct()
        loadedTabs.addAll(categories)
        if (selectedTab !in categories) selectedTab = categories.getOrElse(1) { "Best Offer" }
        setupTabs()
        markAllPagesDirty()
        renderCurrentView()
    }

    private fun createTabPage(category: String): TabPage {
        val scroll = ScrollView(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        val listBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 10f), Theme.dp(ctx, 15f), Theme.dp(ctx, 22f))
        }
        scroll.addView(listBox)
        val sr = SwipeRefreshView(ctx, scroll) { fetchPlans(fromSwipe = true) }
        return TabPage(category, sr, scroll, listBox, sr)
    }

    private fun setupTabs() {
        val idx = categories.indexOf(selectedTab).coerceAtLeast(0)
        val needsPagerRebuild = tabPages.keys.toList() != categories
        if (needsPagerRebuild) {
            val newPages = LinkedHashMap<String, TabPage>()
            for (cat in categories) {
                newPages[cat] = tabPages[cat] ?: createTabPage(cat)
            }
            tabPages.clear()
            tabPages.putAll(newPages)
            tabPager.setPages(categories.map { tabPages.getValue(it).root }, idx)
        }
        tabBar.setTabs(categories.map(::displayTabName), idx) { newIndex ->
            if (newIndex !in categories.indices) return@setTabs
            val targetCat = categories[newIndex]
            selectedTab = targetCat
            ensurePageRendered(targetCat)
            tabPager.setCurrentPage(newIndex, animate = true, notify = false)
            updateHeaderButtons()
        }
    }

    private fun markAllPagesDirty() {
        for (p in tabPages.values) p.dirty = true
    }

    private fun invalidatePage(category: String) {
        val page = tabPages[category] ?: return
        page.dirty = true
        if (!isOverlayMode() && selectedTab.equals(category, ignoreCase = true)) {
            renderPage(page)
        }
    }

    private fun ensurePageRendered(category: String) {
        val page = tabPages[category] ?: return
        if (page.dirty || page.listBox.childCount == 0) {
            renderPage(page)
        }
    }

    private fun renderCurrentView() {
        if (isOverlayMode()) {
            renderOverlay()
        } else {
            val page = tabPages[selectedTab] ?: return
            renderPage(page)
        }
    }

    private fun renderList() {
        markAllPagesDirty()
        renderCurrentView()
    }

    private fun currentCategoryPackages(tab: String = selectedTab): List<JSONObject> =
        if (tab == "Best Offer") bestOffers
        else packagesByCategory[tab] ?: packagesByCategory.entries
            .firstOrNull { it.key.equals(tab, ignoreCase = true) }?.value.orEmpty()

    private fun buildActiveFilterChips(forTab: String): List<Pair<String, () -> Unit>> {
        val activeChips = ArrayList<Pair<String, () -> Unit>>()
        if (sortMode != SortMode.DEFAULT) {
            activeChips.add("${sortMode.label}  ×" to {
                sortMode = SortMode.DEFAULT
                saveFilterPrefs()
                updateHeaderButtons()
                markAllPagesDirty()
                renderCurrentView()
            })
        }
        if (minPriceFilter != null || maxPriceFilter != null) {
            val lbl = when {
                minPriceFilter != null && maxPriceFilter != null -> "Rs.${minPriceFilter!!.toInt()}–${maxPriceFilter!!.toInt()}"
                minPriceFilter != null -> "Rs.${minPriceFilter!!.toInt()}+"
                else -> "Under Rs.${maxPriceFilter!!.toInt()}"
            }
            activeChips.add("$lbl  ×" to {
                minPriceFilter = null
                maxPriceFilter = null
                saveFilterPrefs()
                updateHeaderButtons()
                markAllPagesDirty()
                renderCurrentView()
            })
        }
        if (forTab.equals("VOICE", true) && voiceFilter != null) {
            val r = voiceFilter!!
            val lbl = if (r.last == Int.MAX_VALUE) "${r.first}+ mins" else "${r.first}–${r.last} mins"
            activeChips.add("$lbl  ×" to {
                voiceFilter = null
                saveFilterPrefs()
                updateHeaderButtons()
                markAllPagesDirty()
                renderCurrentView()
            })
        }
        return activeChips
    }

    private fun buildMetaRow(forTab: String, countLabel: String): View {
        val activeChips = buildActiveFilterChips(forTab)
        return Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setPadding(Theme.dp(ctx, 2f), 0, Theme.dp(ctx, 2f), Theme.dp(ctx, 8f))
            if (activeChips.isNotEmpty()) {
                val chipScroll = HorizontalScrollView(ctx).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = Theme.dp(ctx, 10f)
                    }
                }
                val chipRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
                for ((idx, pair) in activeChips.withIndex()) {
                    val (label, onRemove) = pair
                    val pill = Ui.tv(ctx, label, 12f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                        isSingleLine = true
                        background = Theme.ripple(Theme.roundRect(ctx, 0xFFEDE2F8.toInt(), 18f, 0xFFD9C2F2.toInt(), 1f))
                        setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 5f), Theme.dp(ctx, 11f), Theme.dp(ctx, 5f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { onRemove() }
                    }
                    chipRow.addView(pill)
                    if (idx < activeChips.size - 1) chipRow.addView(Ui.spacer(ctx, wDp = 6f))
                }
                chipScroll.addView(chipRow)
                addView(chipScroll)
            } else {
                addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    },
                )
            }
            addView(
                Ui.tv(ctx, countLabel, 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                    isSingleLine = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                },
            )
        }
    }

    private fun allLoadedPackagesDeduped(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val seen = HashSet<String>()
        fun addAll(items: List<JSONObject>) {
            for (pkg in items) {
                val key = packSubCode(pkg).ifEmpty { "${packTitle(pkg)}_${packPriceFormatted(pkg)}" }
                if (seen.add(key)) out.add(pkg)
            }
        }
        addAll(bestOffers)
        for (cat in categories) {
            if (cat != "Best Offer") addAll(currentCategoryPackages(cat))
        }
        return out
    }

    private fun filterPackages(
        source: List<JSONObject>,
        tab: String,
        sort: SortMode,
        voice: IntRange?,
        minP: Double?,
        maxP: Double?,
        query: String,
    ): List<JSONObject> {
        val filtered = source.filter { pkg ->
            if (tab.equals("VOICE", true) && query.isEmpty()) voice?.let { range ->
                if ((voiceMinutes(pkg) ?: return@filter false) !in range) return@filter false
            }
            val p = packPriceNum(pkg)
            if (minP != null && p < minP) return@filter false
            if (maxP != null && p > maxP) return@filter false
            if (query.isEmpty()) true else {
                val q = query.lowercase(Locale.US)
                packTitle(pkg).lowercase(Locale.US).contains(q) ||
                    packDesc(pkg).lowercase(Locale.US).contains(q) ||
                    packPriceFormatted(pkg).contains(q) ||
                    packValidity(pkg).lowercase(Locale.US).contains(q) ||
                    parseAccounts(pkg).any { "${it.amount} ${it.unit} ${it.label}".lowercase(Locale.US).contains(q) }
            }
        }
        return when (sort) {
            SortMode.DEFAULT -> filtered.sortedBy { packPrecedence(it) }
            SortMode.PRICE_ASC -> filtered.sortedWith(compareBy({ packPriceNum(it) }, { packPrecedence(it) }))
            SortMode.PRICE_DESC -> filtered.sortedWith(compareByDescending<JSONObject> { packPriceNum(it) }.thenBy { packPrecedence(it) })
            SortMode.VALIDITY_ASC -> filtered.sortedWith(compareBy({ packValidityHours(it) }, { packPriceNum(it) }))
            SortMode.VALIDITY_DESC -> filtered.sortedWith(compareByDescending<JSONObject> { packValidityHours(it) }.thenBy { packPriceNum(it) })
        }
    }

    private fun renderPage(page: TabPage) {
        page.dirty = false
        renderPageCards(page)
    }

    private fun renderPageCards(page: TabPage) {
        page.listBox.removeAllViews()
        page.scroll.setBackgroundColor(Theme.PAGE_BG)
        val source = currentCategoryPackages(page.category)
        if (source.isEmpty() && page.category !in loadedTabs) {
            page.listBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
            return
        }

        val sorted = filterPackages(
            source = source,
            tab = page.category,
            sort = sortMode,
            voice = voiceFilter,
            minP = minPriceFilter,
            maxP = maxPriceFilter,
            query = "",
        )

        if (sorted.isEmpty()) {
            val hasFilters = sortMode != SortMode.DEFAULT ||
                minPriceFilter != null || maxPriceFilter != null ||
                (page.category.equals("VOICE", true) && voiceFilter != null)
            if (hasFilters) {
                page.listBox.addView(buildMetaRow(page.category, "0 of ${source.size} pack${if (source.size == 1) "" else "s"}"))
                page.listBox.addView(Ui.emptyView(ctx, "No packs match your filters", "Reset Filters") {
                    voiceFilter = null
                    minPriceFilter = null
                    maxPriceFilter = null
                    sortMode = SortMode.DEFAULT
                    saveFilterPrefs()
                    updateHeaderButtons()
                    markAllPagesDirty()
                    renderCurrentView()
                })
            } else {
                page.listBox.addView(Ui.emptyView(ctx, "No packs found in ${displayTabName(page.category)}"))
            }
            return
        }

        val shownCount = sorted.size
        val totalCount = source.size
        val countLabel = if (shownCount < totalCount) {
            "$shownCount of $totalCount pack${if (totalCount == 1) "" else "s"}"
        } else {
            "$totalCount pack${if (totalCount == 1) "" else "s"}"
        }
        page.listBox.addView(buildMetaRow(page.category, countLabel))
        page.listBox.addCards(sorted, 10f, ::buildPackCard)
    }

    private fun renderOverlay() {
        overlayListBox.removeAllViews()
        overlayScroll.setBackgroundColor(Theme.PAGE_BG)
        val source = allLoadedPackagesDeduped()
        val sorted = filterPackages(
            source = source,
            tab = selectedTab,
            sort = sortMode,
            voice = voiceFilter,
            minP = minPriceFilter,
            maxP = maxPriceFilter,
            query = searchQuery,
        )
        if (sorted.isEmpty()) {
            val hasFilters = sortMode != SortMode.DEFAULT ||
                minPriceFilter != null || maxPriceFilter != null || voiceFilter != null
            if (hasFilters) {
                overlayListBox.addView(buildMetaRow(selectedTab, "0 results"))
                overlayListBox.addView(Ui.emptyView(ctx, "No packs match your filters", "Reset Filters") {
                    voiceFilter = null
                    minPriceFilter = null
                    maxPriceFilter = null
                    sortMode = SortMode.DEFAULT
                    saveFilterPrefs()
                    updateHeaderButtons()
                    markAllPagesDirty()
                    renderCurrentView()
                })
            } else {
                overlayListBox.addView(Ui.emptyView(ctx, "No packs matching \"$searchQuery\""))
            }
            return
        }
        val count = sorted.size
        val label = "$count result${if (count == 1) "" else "s"}"
        overlayListBox.addView(buildMetaRow(selectedTab, label))
        overlayListBox.addCards(sorted, 10f, ::buildPackCard)
    }

    private fun hasActiveFilterOrSort(): Boolean =
        (selectedTab.equals("VOICE", true) && voiceFilter != null) ||
            sortMode != SortMode.DEFAULT || minPriceFilter != null || maxPriceFilter != null

    private fun updateHeaderButtons() {
        val filterActive = hasActiveFilterOrSort()
        sortBtn.background = Theme.ripple(Theme.circle(ctx, if (filterActive) 0xFFEDE2F8.toInt() else Ui.HEADER_CIRCLE))
        sortIconView.setImageDrawable(
            com.ncell.mod.ui.IconDrawables.get(ctx, IconType.SLIDERS, if (filterActive) Theme.PURPLE else Theme.TEXT_PRIMARY),
        )
    }

    private fun packValidityHours(pkg: JSONObject): Double {
        val raw = packValidity(pkg).lowercase(Locale.US)
        val num = Regex("(\\d+(?:\\.\\d+)?)").find(raw)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return Double.MAX_VALUE
        return when {
            raw.contains("hour") || raw.contains("hr") -> num
            raw.contains("month") -> num * 30.0 * 24.0
            raw.contains("year") -> num * 365.0 * 24.0
            else -> num * 24.0
        }
    }

    override fun onDestroy() {
        if (::searchInput.isInitialized) searchInput.removeCallbacks(updateSearch)
        super.onDestroy()
    }

    /** Clean, compact, zero-redundancy Pack Card: whole card opens details, crisp Buy CTA. */
    private fun buildPackCard(pkg: JSONObject): View {
        val title = cleanPackTitle(pkg)
        val rawBadge = pkg.optJSONObject("displayInfo").str("offerName")
            .takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) && !it.equals("Best Offer", ignoreCase = true) }
        val offerBadge = rawBadge ?: bestOfferHighlightBadge(pkg)
        val price = packPriceFormatted(pkg)
        val origPrice = pkg.str("originalPrice").toDoubleOrNull()?.takeIf { it > packPriceNum(pkg) }
        val validity = packValidity(pkg)
        val desc = packDesc(pkg)
        val accounts = parseDisplayMetrics(pkg)

        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { showPackDetailSheet(pkg) }
        }

        // Row 1: Offer badge (if any) + Pack title
        val longBadge = !offerBadge.isNullOrEmpty() && (offerBadge.length > 20 || offerBadge.length + title.length > 42)
        fun makeBadgeView(badge: String): TextView {
            val isCashback = badge.contains("cash", true) || badge.contains("फिर्ता")
            val badgeBg = if (isCashback) 0xFFFCE8F2.toInt() else 0xFFF2E9FB.toInt()
            val badgeFg = if (isCashback) 0xFFD81B60.toInt() else Theme.PURPLE
            return Ui.tv(ctx, badge, 11f, badgeFg, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                background = Theme.roundRect(ctx, badgeBg, 6f)
                setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f))
            }
        }
        if (longBadge) {
            card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                addView(makeBadgeView(offerBadge!!))
            })
            card.addView(Ui.spacer(ctx, 5f))
            card.addView(Ui.tv(ctx, title, 13.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1))
        } else {
            val topRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                if (!offerBadge.isNullOrEmpty()) {
                    addView(makeBadgeView(offerBadge))
                    addView(Ui.spacer(ctx, wDp = 7f))
                }
                addView(Ui.tv(ctx, title, 13.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            card.addView(topRow)
        }
        card.addView(Ui.spacer(ctx, 8f))

        // Row 2: Hero Price + Validity pill | Clean Purple "Buy" CTA
        val midRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val priceCol = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, "Rs. $price", 20.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                if (origPrice != null) {
                    val origText = if (origPrice == origPrice.toLong().toDouble()) origPrice.toLong().toString()
                    else String.format(Locale.US, "%.0f", origPrice)
                    addView(Ui.spacer(ctx, wDp = 6f))
                    addView(Ui.tv(ctx, "Rs.$origText", 13f, Theme.TEXT_MUTED).apply {
                        paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    })
                }
                if (validity.isNotEmpty()) {
                    addView(Ui.spacer(ctx, wDp = 8f))
                    addView(Ui.tv(ctx, validity, 11.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                        background = Theme.roundRect(ctx, 0xFFF3F1F7.toInt(), 8f)
                        setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f))
                    })
                }
            }
            addView(priceCol)
            addView(
                Ui.primaryButton(ctx, "Buy", Theme.PURPLE, radiusDp = 10f, heightDp = 36f) {
                    val bal = app.store.activeMsisdnHint()?.let { app.store.readCache(it, "balance") }
                    app.push(ConfirmPurchaseScreen(app, pkg, bal))
                }.apply {
                    textSize = 13.5f
                    setPadding(Theme.dp(ctx, 18f), 0, Theme.dp(ctx, 18f), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 36f))
                    minimumWidth = Theme.dp(ctx, 72f)
                },
            )
        }
        card.addView(midRow)

        // Row 3: Soft tinted unified resource strip (consistent with Home Active Packs)
        if (accounts.isNotEmpty()) {
            card.addView(Ui.spacer(ctx, 10f))
            card.addView(buildCompactResourceStrip(accounts))
        } else if (desc.isNotEmpty()) {
            card.addView(Ui.spacer(ctx, 8f))
            card.addView(Ui.tv(ctx, desc, 12.5f, Theme.TEXT_SECONDARY, maxLines = 2))
        }

        return card
    }

    private fun buildCompactResourceStrip(accounts: List<MetricCol>): LinearLayout =
        buildResourceStrip(
            ctx, accounts,
            dividerHeightDp = 26f, dividerColor = 0xFFE8E2F0.toInt(),
            iconSizeDp = 13f, iconStrokeDp = 1.6f,
            valueSizeSp = 13f, unitSizeSp = 10, labelSizeSp = 10.5f,
            tinted = true, labelGapDp = 2f,
        ).apply {
            background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 10f)
            setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 8f), Theme.dp(ctx, 10f), Theme.dp(ctx, 8f))
        }

    data class MetricCol(val icon: IconType, val amount: String, val unit: String, val label: String)

    private fun parseAccounts(pkg: JSONObject): List<MetricCol> = Companion.parseAccounts(pkg)

    private fun showPackDetailSheet(pkg: JSONObject) = Companion.showPackDetailSheet(app, pkg)

    private fun packPrecedence(pkg: JSONObject): Int {
        val catId = pkg.optLong("categoryId", -1L)
        val arr = pkg.optJSONArray("productTagprecedence") ?: return Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optLong("tagId", -2L) == catId) {
                return item.optInt("precedence", Int.MAX_VALUE)
            }
        }
        return Int.MAX_VALUE
    }

    /** Streamlined Filter & Sort sheet — persisted across restarts. */
    private fun showPackFilterSheet() {
        var tempSort = sortMode
        var tempVoice = voiceFilter
        var tempMin = minPriceFilter
        var tempMax = maxPriceFilter

        app.showBottomSheet("Sort & Filter") { dismiss ->
            ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addView(
                    Ui.vBox(ctx).apply {
                        val hp = Theme.dp(ctx, 20f)
                        setPadding(hp, Theme.dp(ctx, 8f), hp, Theme.dp(ctx, 18f))

                        fun pillView(label: String, active: Boolean, onClick: () -> Unit): TextView =
                            Ui.tv(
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
                                setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 8f), Theme.dp(ctx, 14f), Theme.dp(ctx, 8f))
                                isClickable = true
                                Ui.attachPressScale(this)
                                setOnClickListener { onClick() }
                            }

                        addView(Ui.tv(ctx, "Sort By", 14f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                        addView(Ui.spacer(ctx, 10f))
                        val sortFlow = FlowLayout(ctx, 8f, 8f)
                        fun renderSort() {
                            sortFlow.removeAllViews()
                            for (m in SortMode.entries) {
                                sortFlow.addView(pillView(m.label, m == tempSort) {
                                    tempSort = m
                                    renderSort()
                                })
                            }
                        }
                        addView(sortFlow)
                        addView(Ui.spacer(ctx, 18f))

                        addView(Ui.tv(ctx, "Price (Rs.)", 14f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                        addView(Ui.spacer(ctx, 10f))
                        val minIn = Ui.outlinedInput(ctx, "Min", InputType.TYPE_CLASS_NUMBER, 6).apply {
                            textSize = 14f
                            minHeight = Theme.dp(ctx, 40f)
                            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 10f)
                            tempMin?.let { setText(it.toInt().toString()) }
                            layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 40f), 1f)
                        }
                        val maxIn = Ui.outlinedInput(ctx, "Max", InputType.TYPE_CLASS_NUMBER, 6).apply {
                            textSize = 14f
                            minHeight = Theme.dp(ctx, 40f)
                            background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 10f)
                            tempMax?.let { setText(it.toInt().toString()) }
                            layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 40f), 1f)
                        }
                        val pricePresetsFlow = FlowLayout(ctx, 8f, 8f)
                        val pricePresets = listOf(
                            Triple("Under Rs.50", null as Double?, 50.0 as Double?),
                            Triple("Rs.50 – 200", 50.0 as Double?, 200.0 as Double?),
                            Triple("Rs.200+", 200.0 as Double?, null as Double?),
                        )
                        var syncingPriceInputs = false
                        fun renderPricePresets() {
                            pricePresetsFlow.removeAllViews()
                            for ((lbl, lo, hi) in pricePresets) {
                                val active = tempMin == lo && tempMax == hi
                                pricePresetsFlow.addView(pillView(lbl, active) {
                                    syncingPriceInputs = true
                                    if (active) {
                                        tempMin = null; tempMax = null
                                        minIn.setText(""); maxIn.setText("")
                                    } else {
                                        tempMin = lo; tempMax = hi
                                        minIn.setText(lo?.toInt()?.toString().orEmpty())
                                        maxIn.setText(hi?.toInt()?.toString().orEmpty())
                                    }
                                    syncingPriceInputs = false
                                    renderPricePresets()
                                })
                            }
                        }
                        val priceWatcher = object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                            override fun afterTextChanged(s: Editable?) {
                                if (syncingPriceInputs) return
                                tempMin = minIn.text.toString().trim().toDoubleOrNull()
                                tempMax = maxIn.text.toString().trim().toDoubleOrNull()
                                renderPricePresets()
                            }
                        }
                        minIn.addTextChangedListener(priceWatcher)
                        maxIn.addTextChangedListener(priceWatcher)

                        addView(pricePresetsFlow)
                        addView(Ui.spacer(ctx, 10f))
                        addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                            addView(minIn)
                            addView(Ui.tv(ctx, "–", 15f, Theme.TEXT_MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(Theme.dp(ctx, 24f), -2))
                            addView(maxIn)
                        })

                        if (selectedTab.equals("VOICE", true)) {
                            val levels = currentCategoryPackages("VOICE").mapNotNull(::voiceMinutes).distinct().sorted()
                            if (levels.size > 1) {
                                addView(Ui.spacer(ctx, 18f))
                                addView(Ui.tv(ctx, "Voice (mins)", 14f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                                addView(com.ncell.mod.ui.VoiceRange(ctx, levels, tempVoice, Theme.PURPLE) {
                                    tempVoice = it
                                }, LinearLayout.LayoutParams(-1, Theme.dp(ctx, 70f)))
                            }
                        }

                        addView(Ui.spacer(ctx, 24f))
                        val btnRow = Ui.hBox(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            val resetBtn = Ui.tv(ctx, "Reset", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                                gravity = Gravity.CENTER
                                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 12f, Theme.DIVIDER, 1f))
                                layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 0.7f)
                                isClickable = true
                                Ui.attachPressScale(this)
                                setOnClickListener {
                                    voiceFilter = null
                                    minPriceFilter = null
                                    maxPriceFilter = null
                                    sortMode = SortMode.DEFAULT
                                    saveFilterPrefs()
                                    dismiss()
                                    updateHeaderButtons()
                                    renderList()
                                }
                            }
                            val applyBtn = Ui.primaryButton(ctx, "Apply", Theme.PURPLE, 12f, 46f) {
                                minPriceFilter = tempMin
                                maxPriceFilter = tempMax
                                voiceFilter = tempVoice
                                sortMode = tempSort
                                saveFilterPrefs()
                                dismiss()
                                updateHeaderButtons()
                                renderList()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1.3f)
                            }
                            addView(resetBtn)
                            addView(Ui.spacer(ctx, wDp = 10f))
                            addView(applyBtn)
                        }
                        addView(btnRow)

                        renderSort()
                        renderPricePresets()
                    },
                )
            }
        }
    }

    private fun jsonArrayToList(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    companion object {
        internal fun showPackDetailSheet(app: AppNavigator, pkg: JSONObject) {
            val ctx = app.ctx
            val title = cleanPackTitle(pkg)
            val priceText = packPriceFormatted(pkg)
            val origPrice = pkg.str("originalPrice").toDoubleOrNull()?.takeIf { it > packPriceNum(pkg) }
            val validity = packValidity(pkg)
            val accounts = parseDisplayMetrics(pkg)
            val rawBadge = pkg.optJSONObject("displayInfo").str("offerName")
                .takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) && !it.equals("Best Offer", ignoreCase = true) }
            val offerBadge = rawBadge ?: bestOfferHighlightBadge(pkg)
            val cleanedLines = packDescLines(pkg)
                .map { it.replace(Regex("^(?:Benefit|Volume)\\s*:\\s*", RegexOption.IGNORE_CASE), "").trim() }
                .filter { line ->
                    val l = line.lowercase(Locale.US)
                    line.isNotEmpty() &&
                        !l.matches(Regex("^price\\s*:\\s*\\d+(?:\\.\\d+)?.*$")) &&
                        !l.matches(Regex("^validity\\s*:\\s*.+$"))
                }
                .distinct()
            val bullets = cleanedLines.filter { it.length <= 72 && !it.contains("bonus balance is valid", true) }
            val notes = cleanedLines.filter { it.length > 72 || it.contains("bonus balance is valid", true) }

            app.showBottomSheet(title) { dismiss ->
                ScrollView(ctx).apply {
                    isVerticalScrollBarEnabled = false
                    addView(
                        Ui.vBox(ctx).apply {
                            val hp = Theme.dp(ctx, 20f)
                            setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 20f))

                            // Unified Hero Summary Card (price + validity + badge + colored resource strip)
                            val hero = Ui.vBox(ctx).apply {
                                background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 14f, 0xFFEAE3F5.toInt(), 1f)
                                setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 14f), Theme.dp(ctx, 14f), Theme.dp(ctx, 14f))
                                if (!offerBadge.isNullOrEmpty()) {
                                    val isCashback = offerBadge.contains("cash", true) || offerBadge.contains("फिर्ता")
                                    val badgeBg = if (isCashback) 0xFFFCE8F2.toInt() else 0xFFEDE2F8.toInt()
                                    val badgeFg = if (isCashback) 0xFFD81B60.toInt() else Theme.PURPLE
                                    addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                        addView(Ui.tv(ctx, offerBadge, 11.5f, badgeFg, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                                            background = Theme.roundRect(ctx, badgeBg, 6f)
                                            setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3f))
                                        })
                                    })
                                    addView(Ui.spacer(ctx, 8f))
                                }
                                addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                    addView(Ui.tv(ctx, "Rs. $priceText", 24f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                                    if (origPrice != null) {
                                        val origText = if (origPrice == origPrice.toLong().toDouble()) origPrice.toLong().toString()
                                        else String.format(Locale.US, "%.0f", origPrice)
                                        addView(Ui.spacer(ctx, wDp = 7f))
                                        addView(Ui.tv(ctx, "Rs.$origText", 14f, Theme.TEXT_MUTED).apply {
                                            paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                                        })
                                    }
                                    if (validity.isNotEmpty()) {
                                        addView(Ui.spacer(ctx, wDp = 10f))
                                        addView(Ui.tv(ctx, validity, 12f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                                            background = Theme.roundRect(ctx, Theme.WHITE, 8f, 0xFFE6E0F0.toInt(), 1f)
                                            setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 4f), Theme.dp(ctx, 9f), Theme.dp(ctx, 4f))
                                        })
                                    }
                                })
                                if (accounts.isNotEmpty()) {
                                    addView(Ui.spacer(ctx, 12f))
                                    addView(Ui.hDivider(ctx, 0xFFEAE3F5.toInt()))
                                    addView(Ui.spacer(ctx, 12f))
                                    addView(buildColoredMetricsStrip(ctx, accounts))
                                }
                            }
                            addView(hero)

                            if (bullets.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 18f))
                                addView(Ui.tv(ctx, "What's Included", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                                addView(Ui.spacer(ctx, 10f))
                                for ((idx, line) in bullets.withIndex()) {
                                    addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                        val dotSz = Theme.dp(ctx, 18f)
                                        addView(FrameLayout(ctx).apply {
                                            layoutParams = LinearLayout.LayoutParams(dotSz, dotSz)
                                            background = Theme.circle(ctx, 0xFFF2E9FB.toInt())
                                            addView(
                                                Ui.iconView(ctx, IconType.CHECK, Theme.PURPLE, 11f, 2f),
                                                FrameLayout.LayoutParams(Theme.dp(ctx, 11f), Theme.dp(ctx, 11f), Gravity.CENTER),
                                            )
                                        })
                                        addView(Ui.spacer(ctx, wDp = 10f))
                                        addView(Ui.tv(ctx, line, 14f, Theme.TEXT_PRIMARY).apply {
                                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                            setLineSpacing(Theme.dpF(ctx, 1.5f), 1f)
                                        })
                                    })
                                    if (idx < bullets.size - 1) addView(Ui.spacer(ctx, 9f))
                                }
                            }

                            if (notes.isNotEmpty()) {
                                addView(Ui.spacer(ctx, 14f))
                                addView(Ui.vBox(ctx).apply {
                                    background = Theme.roundRect(ctx, 0xFFF5F6F9.toInt(), 10f)
                                    setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 10f), Theme.dp(ctx, 12f), Theme.dp(ctx, 10f))
                                    for ((idx, note) in notes.withIndex()) {
                                        addView(Ui.tv(ctx, note, 12.5f, Theme.TEXT_SECONDARY).apply {
                                            setLineSpacing(Theme.dpF(ctx, 2f), 1f)
                                        })
                                        if (idx < notes.size - 1) addView(Ui.spacer(ctx, 6f))
                                    }
                                })
                            }

                            addView(Ui.spacer(ctx, 22f))
                            addView(Ui.primaryButton(ctx, "Buy for Rs. $priceText", Theme.PURPLE, 12f, 48f) {
                                dismiss()
                                val bal = app.store.activeMsisdnHint()?.let { app.store.readCache(it, "balance") }
                                app.push(ConfirmPurchaseScreen(app, pkg, bal))
                            }.apply { textSize = 15.5f })
                        },
                    )
                }
            }
        }

        private fun buildColoredMetricsStrip(ctx: android.content.Context, accounts: List<MetricCol>): LinearLayout =
            buildResourceStrip(
                ctx, accounts,
                dividerHeightDp = 28f, dividerColor = 0xFFE5DDF0.toInt(),
                iconSizeDp = 13.5f, iconStrokeDp = 1.6f,
                valueSizeSp = 13.5f, unitSizeSp = 10, labelSizeSp = 10.5f,
                tinted = true, labelGapDp = 2f,
            )

        /** Extract exact cashback percentage (e.g. "20%", "15%", "10%") when offer is a Cashback/Cash Firta pack. */
        fun extractCashbackPct(offerBadge: String): String? {
            if (!offerBadge.contains("Cash", true) && !offerBadge.contains("फिर्ता")) return null
            return Regex("(\\d+%)").find(offerBadge)?.value ?: "20%"
        }

        /** Authentic notched purple->pink "20% | Cash Back" ticket badge matching 08_recharge_tab.png & 09_help_tab.png. */
        fun buildCashbackTicket(ctx: android.content.Context, pct: String = "20%"): LinearLayout {
            val notchR = Theme.dpF(ctx, 3.2f)
            val cornerR = Theme.dpF(ctx, 3.5f)
            val bg = object : android.graphics.drawable.Drawable() {
                private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
                private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x88FFFFFF.toInt()
                    strokeWidth = Theme.dpF(ctx, 0.9f)
                    style = Paint.Style.STROKE
                    pathEffect = android.graphics.DashPathEffect(
                        floatArrayOf(Theme.dpF(ctx, 2f), Theme.dpF(ctx, 2f)),
                        0f,
                    )
                }
                override fun draw(canvas: android.graphics.Canvas) {
                    val b = bounds
                    val w = b.width().toFloat()
                    val h = b.height().toFloat()
                    if (w <= 0f || h <= 0f) return
                    fillPaint.shader = android.graphics.LinearGradient(
                        0f, 0f, w, 0f, Theme.PURPLE_DARK, Theme.PINK, android.graphics.Shader.TileMode.CLAMP,
                    )
                    val path = android.graphics.Path().apply {
                        addRoundRect(0f, 0f, w, h, cornerR, cornerR, android.graphics.Path.Direction.CW)
                    }
                    val cutouts = android.graphics.Path().apply {
                        addCircle(0f, h / 2f, notchR, android.graphics.Path.Direction.CW)
                        addCircle(w, h / 2f, notchR, android.graphics.Path.Direction.CW)
                    }
                    path.op(cutouts, android.graphics.Path.Op.DIFFERENCE)
                    canvas.drawPath(path, fillPaint)
                    val splitX = w * 0.56f
                    canvas.drawLine(splitX, Theme.dpF(ctx, 3f), splitX, h - Theme.dpF(ctx, 3f), dashPaint)
                }
                override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
                override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillPaint.colorFilter = cf }
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
            }
            return Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = bg
                setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3.5f))
                addView(Ui.tv(ctx, pct, 11.5f, Theme.WHITE, weight = FontWeight.BOLD))
                addView(Ui.spacer(ctx, wDp = 7f))
                addView(Ui.tv(ctx, "Cash\nBack", 7.5f, Theme.WHITE, weight = FontWeight.MEDIUM))
            }
        }

        fun parseAccounts(pkg: JSONObject): List<MetricCol> {
            val arr = pkg.optJSONArray("accounts") ?: return emptyList()
            val out = mutableListOf<MetricCol>()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                if (a.has("isDisplay") && !a.optBoolean("isDisplay", true)) continue
                val type = a.str("accountType").uppercase(Locale.US)
                val amt = a.str("amount")
                if (amt.isEmpty()) continue
                val rawUom = a.str("amountUom")
                val unit = when (rawUom.uppercase(Locale.US)) {
                    "MINUTES", "MINUTE", "MINS" -> "mins"
                    "ITEMS", "ITEM", "SMS", "SMS-ITEMS" -> ""
                    else -> NcellFormat.normalizeUom(rawUom)
                }
                val (icon, defaultLabel) = when {
                    type.contains("DATA") -> IconType.DATA to "DATA"
                    type.contains("VOICE") -> IconType.PHONE to "VOICE"
                    type.contains("SMS") -> IconType.SMS to "SMS"
                    else -> IconType.PACKS to type
                }
                val name = a.str("name").ifEmpty { defaultLabel }
                val shortLabel = when {
                    type.contains("DATA") -> "DATA"
                    type.contains("VOICE") -> "VOICE"
                    type.contains("SMS") -> if (name.contains("day", true)) "PER DAY SMS" else "SMS"
                    else -> name
                }
                out.add(MetricCol(icon, amt, unit, shortLabel))
            }
            return out.sortedBy {
                when (it.icon) {
                    IconType.DATA -> 0
                    IconType.PHONE -> 1
                    IconType.SMS -> 2
                    else -> 3
                }
            }
        }

        fun buildMetricsStrip(ctx: android.content.Context, accounts: List<MetricCol>): LinearLayout =
            buildResourceStrip(
                ctx, accounts,
                dividerHeightDp = 38f, dividerColor = Theme.DIVIDER,
                iconSizeDp = 13.5f, iconStrokeDp = 1.45f,
                valueSizeSp = 13.5f, unitSizeSp = 11, labelSizeSp = 11f,
                tinted = false, labelGapDp = 4f,
                valueWeight = FontWeight.MEDIUM, uppercaseLabel = true,
                phoneWeight = 1.24f, smsWeight = 0.82f, rightPadDp = 4f,
                topGravity = true,
            )

        /**
         * Single implementation of the pack resource strip (data/voice/SMS
         * columns) shared by the pack card, pack detail sheet and confirm
         * screen; the wrappers above only pass their visual differences.
         */
        private fun buildResourceStrip(
            ctx: android.content.Context,
            accounts: List<MetricCol>,
            dividerHeightDp: Float,
            dividerColor: Int,
            iconSizeDp: Float,
            iconStrokeDp: Float,
            valueSizeSp: Float,
            unitSizeSp: Int,
            labelSizeSp: Float,
            tinted: Boolean,
            labelGapDp: Float,
            valueWeight: FontWeight = FontWeight.SEMIBOLD,
            uppercaseLabel: Boolean = false,
            phoneWeight: Float = 1.26f,
            smsWeight: Float = 0.78f,
            rightPadDp: Float = 6f,
            topGravity: Boolean = false,
        ): LinearLayout {
            val items = accounts.take(3)
            return Ui.hBox(ctx, if (topGravity) Gravity.TOP else Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                for ((k, m) in items.withIndex()) {
                    if (k > 0) addView(Ui.vDivider(ctx, dividerHeightDp, dividerColor))
                    val tint = if (!tinted) Theme.TEXT_SECONDARY else when (m.icon) {
                        IconType.DATA -> Theme.PURPLE
                        IconType.PHONE, IconType.SHIELD -> 0xFF00838F.toInt()
                        IconType.SMS -> 0xFFD81B60.toInt()
                        IconType.GIFT -> Theme.PURPLE
                        else -> Theme.TEXT_SECONDARY
                    }
                    val weight = when {
                        items.size == 3 && m.icon == IconType.DATA -> 1.08f
                        items.size == 3 && m.icon == IconType.PHONE -> phoneWeight
                        items.size == 3 && m.icon == IconType.SMS -> smsWeight
                        else -> 1f
                    }
                    val col = Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                        val leftPad = if (k > 0) Theme.dp(ctx, 8f) else 0
                        val rightPad = if (k < items.size - 1) Theme.dp(ctx, rightPadDp) else 0
                        setPadding(leftPad, 0, rightPad, 0)
                        val valRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                            addView(Ui.iconView(ctx, m.icon, tint, iconSizeDp, iconStrokeDp))
                            addView(Ui.spacer(ctx, wDp = 4f))
                            val combined = if (m.unit.isNotEmpty()) "${m.amount} ${m.unit}" else m.amount
                            val span = SpannableString(combined).apply {
                                if (m.unit.isNotEmpty()) {
                                    val start = m.amount.length
                                    setSpan(ForegroundColorSpan(Theme.TEXT_SECONDARY), start, combined.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    setSpan(AbsoluteSizeSpan(unitSizeSp, true), start, combined.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                            }
                            addView(Ui.tv(ctx, span, valueSizeSp, Theme.TEXT_PRIMARY, weight = valueWeight, maxLines = 1))
                        }
                        addView(valRow)
                        addView(Ui.spacer(ctx, labelGapDp))
                        val label = if (uppercaseLabel) m.label.uppercase(Locale.US) else m.label
                        addView(Ui.tv(ctx, label, labelSizeSp, Theme.TEXT_SECONDARY, maxLines = 1))
                    }
                    addView(col)
                }
            }
        }

        fun packTitle(pkg: JSONObject): String =
            pkg.optJSONObject("displayInfo").str("displayName")
                .ifEmpty { pkg.str("ncellName") }
                .ifEmpty { "Ncell Pack" }

        /** Human-friendly title: strips redundant "Rs.99=" prefixes and "-7D" suffixes from Best Offers. */
        fun cleanPackTitle(pkg: JSONObject): String {
            val raw = packTitle(pkg).trim()
            if (!pkg.str("categoryName").equals("Best Offer", ignoreCase = true) && !raw.startsWith("Rs", ignoreCase = true)) {
                return raw
            }
            var s = raw
                .replace(Regex("^Rs\\.?\\s*\\d+(?:\\.\\d+)?\\s*=\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*-\\s*\\d+\\s*[DdHhMm]\\b"), "")
                .replace(Regex("\\bUL\\s+Mins\\b", RegexOption.IGNORE_CASE), "Unlimited Mins")
                .replace(Regex("\\bUL\\s+FUP\\b", RegexOption.IGNORE_CASE), "Unlimited FUP")
                .replace(Regex("\\bUL\\b"), "Unlimited")
                .replace(Regex("(\\d+)\\s*SMS\\b", RegexOption.IGNORE_CASE), "$1 SMS")
                .replace(Regex("\\s*per\\s+day\\b", RegexOption.IGNORE_CASE), "/day")
                .replace(Regex("\\bworth\\s+Rs\\.?\\s*(\\d{4,})", RegexOption.IGNORE_CASE)) { m ->
                    val n = m.groupValues[1].toLongOrNull()
                    if (n != null) "(Rs. ${String.format(Locale.US, "%,d", n)})" else m.value
                }
                .replace(Regex("\\s*\\+\\s*"), " + ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return s.ifEmpty { raw }
        }

        /** Extracts a real highlight badge (e.g. "FREE Rs. 10 Cashback", "Unlimited Combo") from Best Offer text. */
        fun bestOfferHighlightBadge(pkg: JSONObject): String? {
            if (!pkg.str("categoryName").equals("Best Offer", ignoreCase = true)) return null
            val rawDesc = pkg.optJSONObject("displayInfo").str("description")
            val cb = Regex("(?:FREE\\s+)?Rs\\.?\\s*(\\d+(?:\\.\\d+)?)\\s*Cash\\s*back", RegexOption.IGNORE_CASE).find(rawDesc)
            if (cb != null) {
                val amt = cb.groupValues[1]
                return "FREE Rs. $amt Cashback"
            }
            if (rawDesc.contains("Unlimited Combo", ignoreCase = true)) return "Unlimited Combo"
            return null
        }

        /** Structured metrics for all packs, including synthesized resource strips for Best Offers. */
        fun parseDisplayMetrics(pkg: JSONObject): List<MetricCol> {
            val std = parseAccounts(pkg)
            if (std.isNotEmpty()) return std

            val rawDesc = pkg.optJSONObject("displayInfo").str("description")
            val text = "${cleanPackTitle(pkg)}\n$rawDesc"
            val out = ArrayList<MetricCol>(3)

            // 1. Data (e.g., "10GB HighSpeed thereafter Unlimited Data at 256Kbps")
            val dataMatch = Regex("(\\d+(?:\\.\\d+)?)\\s*(GB|MB)\\b", RegexOption.IGNORE_CASE).find(text)
            if (dataMatch != null) {
                val amt = dataMatch.groupValues[1]
                val uom = dataMatch.groupValues[2].uppercase(Locale.US)
                val hasFup = text.contains("FUP", true) || text.contains("Unlimited Data", true)
                out.add(MetricCol(IconType.DATA, amt, uom, if (hasFup) "HIGH SPEED + FUP" else "DATA"))
            }

            // 2. Voice (e.g., "Unlimited Min All Nepal" or "75 Mins")
            val ulVoice = Regex("Unlimited\\s+Min", RegexOption.IGNORE_CASE).containsMatchIn(text)
            if (ulVoice) {
                val lbl = if (text.contains("All Nepal", true)) "ALL NEPAL VOICE" else "VOICE"
                out.add(MetricCol(IconType.PHONE, "Unlimited", "mins", lbl))
            } else {
                val minMatch = Regex("(\\d+)\\s*(?:Mins?|Minutes)\\b", RegexOption.IGNORE_CASE).find(text)
                if (minMatch != null) {
                    out.add(MetricCol(IconType.PHONE, minMatch.groupValues[1], "mins", "VOICE"))
                }
            }

            // 3. SMS (e.g., "100SMS Per Day")
            val smsMatch = Regex("(\\d+)\\s*SMS\\b", RegexOption.IGNORE_CASE).find(text)
            if (smsMatch != null) {
                val perDay = text.contains("Per Day", true) || text.contains("/day", true)
                out.add(MetricCol(IconType.SMS, smsMatch.groupValues[1], "", if (perDay) "PER DAY SMS" else "SMS"))
            }

            if (out.isNotEmpty()) return out

            // 4. Insurance / Beema Best Offers
            if (text.contains("Beema", true) || text.contains("Insurance", true)) {
                val cover = Regex("Rs\\.?\\s*(\\d{3,})", RegexOption.IGNORE_CASE).find(rawDesc)
                    ?: Regex("Rs\\.?\\s*(\\d{3,})", RegexOption.IGNORE_CASE).find(text)
                val amtStr = cover?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?.let { "Rs. ${String.format(Locale.US, "%,d", it)}" } ?: "Included"
                val lbl = if (text.contains("Aspatal", true)) "HOSPITALIZATION COVER" else "INSURANCE COVER"
                return listOf(MetricCol(IconType.SHIELD, amtStr, "", lbl))
            }

            // 5. Subscription Best Offers (Hungama, Magic Tone, SMS Guru, etc.)
            if (text.contains("Subscription", true)) {
                val durMatch = Regex("(\\d+\\s*(?:Month|Week|Day)s?)", RegexOption.IGNORE_CASE).find(rawDesc)
                val dur = durMatch?.groupValues?.getOrNull(1) ?: packValidity(pkg).ifEmpty { "Active" }
                val serviceName = cleanPackTitle(pkg)
                    .replace(Regex("\\s*Subscription\\s*", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .uppercase(Locale.US)
                    .ifEmpty { "SUBSCRIPTION" }
                return listOf(MetricCol(IconType.GIFT, dur, "", "$serviceName ACCESS"))
            }

            return emptyList()
        }

        fun packDesc(pkg: JSONObject): String =
            pkg.optJSONObject("displayInfo").str("description")
                .replace(Regex("<[^>]*>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        /** Clean multi-line benefits matching original Pack Info bottom sheet (02_pack_info.png). */
        fun packDescLines(pkg: JSONObject): List<String> {
            val raw = pkg.optJSONObject("displayInfo").str("description")
            if (raw.isEmpty()) return emptyList()
            val normalized = raw
                .replace(Regex("(?i)<br\\s*/?>|</p>|</li>"), "\n")
                .replace(Regex("<[^>]*>"), "")
                .replace("&amp;", "&")
                .replace("&nbsp;", " ")
                .replace("•", "\n")
            return normalized.lines()
                .map { it.trim().trimStart('-', '*', '•', ' ') }
                .filter { it.isNotEmpty() }
        }

        fun packPriceNum(pkg: JSONObject): Double =
            pkg.optJSONObject("productOfferingPrice")?.opt("price")?.toString()?.toDoubleOrNull() ?: 0.0

        fun packPriceFormatted(pkg: JSONObject): String {
            val n = packPriceNum(pkg)
            return if (n == n.toLong().toDouble()) n.toLong().toString()
            else String.format(Locale.US, "%.2f", n)
        }

        fun packValidity(pkg: JSONObject): String {
            val tech = pkg.optJSONObject("techInfo") ?: return ""
            val v = tech.str("validity")
            val rawU = tech.str("validityUom")
            val u = when {
                rawU.equals("DAY", true) && v == "1" -> "Day"
                rawU.equals("DAY", true) || rawU.equals("DAYS", true) -> "Days"
                else -> rawU
            }
            return "$v $u".trim()
        }

        /**
         * The daily free 100MB pack, matched conservatively in this one place.
         * Adjust here if Ncell renames/reprices it. A pack only qualifies when
         * ALL of these hold, so a missing price field (which [packPriceNum]
         * reads as 0) can never pin the wrong pack:
         *  - an explicit price field is present and parses to exactly 0
         *  - validity is exactly 1 day (or 24 hours)
         *  - data is exactly 100 MB (structured account, else title/description)
         *  - subscription code and name are present (subscribe needs both)
         * If two different packs tie for best match, returns null rather than
         * guessing: Home then simply does not show the card.
         */
        fun findFreeDailyDataPack(plans: JSONObject): JSONObject? {
            val byCode = LinkedHashMap<String, Pair<JSONObject, Int>>()
            fun consider(pkg: JSONObject) {
                val score = freeDailyDataPackScore(pkg) ?: return
                val code = pkg.optJSONObject("techInfo").str("subscriptionCode")
                    .ifEmpty { pkg.str("subscriptionCode") }
                val prev = byCode[code]
                if (prev == null || score > prev.second) byCode[code] = pkg to score
            }
            for (key in arrayOf("availablePackages", "bestOffers")) {
                val arr = plans.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::consider)
            }
            val ranked = byCode.values.sortedByDescending { it.second }
            if (ranked.isEmpty()) return null
            if (ranked.size > 1 && ranked[0].second == ranked[1].second) return null
            return ranked[0].first
        }

        /** True when [pkg] alone passes every free-daily-pack check above. */
        fun isFreeDailyDataPack(pkg: JSONObject): Boolean = freeDailyDataPackScore(pkg) != null

        private fun freeDailyDataPackScore(pkg: JSONObject): Int? {
            // Explicit zero price only: absent/blank/unparseable never qualifies.
            val priceRaw = pkg.optJSONObject("productOfferingPrice")?.opt("price")
                ?: pkg.optJSONArray("productOfferingPriceList")?.optJSONObject(0)?.opt("price")
                ?: return null
            if (priceRaw === JSONObject.NULL) return null
            val price = priceRaw.toString().trim().toDoubleOrNull() ?: return null
            if (price != 0.0) return null

            val code = pkg.optJSONObject("techInfo").str("subscriptionCode")
                .ifEmpty { pkg.str("subscriptionCode") }
            if (code.isEmpty() || packTitle(pkg) == "Ncell Pack") return null

            if (!isExactlyOneDay(pkg)) return null

            var score = 0
            when (structuredDataMb(pkg)) {
                100.0 -> score += 4
                null -> {
                    val text = "${packTitle(pkg)}\n${packDesc(pkg)}"
                    if (!Regex("(?<!\\d)100\\s*MB\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                        return null
                    }
                    score += 2
                }
                else -> return null
            }
            val category = pkg.str("categoryName")
            if (category.contains("DATA", true) || category.equals("Best Offer", true)) score += 1
            if (category.equals("VOICE", true) || category.equals("SMS", true)) return null
            val title = packTitle(pkg)
            if (title.contains("free", true) || title.contains("daily", true)) score += 1
            if (pkg.optInt("dailyLimit", 0) == 1) score += 1
            return score
        }

        private fun isExactlyOneDay(pkg: JSONObject): Boolean {
            val tech = pkg.optJSONObject("techInfo") ?: return false
            val value = tech.str("validity")
            val uom = tech.str("validityUom")
            val num = value.toDoubleOrNull()
            if (num != null) {
                return when {
                    uom.equals("DAY", true) || uom.equals("DAYS", true) -> num == 1.0
                    uom.equals("HOUR", true) || uom.equals("HOURS", true) ||
                        uom.equals("HR", true) || uom.equals("HRS", true) -> num == 24.0
                    else -> false
                }
            }
            // Normalized Best Offers carry e.g. validity="1 DAY", validityUom="".
            val m = Regex("^(\\d+(?:\\.\\d+)?)\\s*([A-Za-z]+)$").matchEntire(value.trim()) ?: return false
            val n = m.groupValues[1].toDoubleOrNull() ?: return false
            return when (m.groupValues[2].uppercase(Locale.US)) {
                "DAY", "DAYS" -> n == 1.0
                "HOUR", "HOURS", "HR", "HRS" -> n == 24.0
                else -> false
            }
        }

        /** Structured DATA account size in MB, or null when the pack has none. */
        private fun structuredDataMb(pkg: JSONObject): Double? {
            val arr = pkg.optJSONArray("accounts") ?: return null
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                if (!a.str("accountType").contains("DATA", true)) continue
                val amount = a.str("amount").replace(",", "").toDoubleOrNull() ?: continue
                return when (a.str("amountUom").uppercase(Locale.US)) {
                    "MB" -> amount
                    "GB" -> amount * 1024.0
                    "KB" -> amount / 1024.0
                    "" -> amount // data accounts default to MB elsewhere in the app
                    else -> null
                }
            }
            return null
        }
    }
}

/** 1:1 visual replica of com.mventus.ncell.activity Confirm Purchase screen (09_help_tab.png). */
class ConfirmPurchaseScreen(
    app: AppNavigator,
    private val plan: JSONObject,
    private val cachedBalance: JSONObject?,
) : Screen(app) {

    private var busy = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Confirm Purchase", onBack = { app.pop() }))
        root.addView(Ui.hDivider(ctx))

        val priceNum = PacksScreen.packPriceNum(plan)
        val priceText = PacksScreen.packPriceFormatted(plan)
        val title = PacksScreen.cleanPackTitle(plan)
        val validity = PacksScreen.packValidity(plan)
        val desc = PacksScreen.packDesc(plan)
        val currentBal = cachedBalance?.optJSONObject("creditBalanceDetail")
            ?.opt("balance")?.toString()?.toDoubleOrNull()
        val insufficient = currentBal != null && currentBal < priceNum

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = Ui.vBox(ctx).apply {
            val p = Theme.dp(ctx, 16f)
            setPadding(p, p, p, p)
        }

        val accounts = PacksScreen.parseDisplayMetrics(plan)
        val offerBadge = plan.optJSONObject("displayInfo").str("offerName")
        val cashbackPct = PacksScreen.extractCashbackPct(offerBadge)
        lateinit var summaryCard: LinearLayout
        summaryCard = Ui.card(ctx, elevationDp = 2f).apply {
            val top = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(Ui.tv(ctx, "Rs. $priceText", 22f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                if (validity.isNotEmpty()) {
                    addView(Ui.spacer(ctx, wDp = 10f))
                    addView(Ui.vDivider(ctx, 18f, Theme.DIVIDER))
                    addView(Ui.spacer(ctx, wDp = 10f))
                    addView(
                        Ui.tv(ctx, "$validity validity", 14.5f, Theme.TEXT_SECONDARY, maxLines = 1).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                } else {
                    addView(Ui.weightSpacer(ctx))
                }
                if (cashbackPct != null) {
                    addView(PacksScreen.buildCashbackTicket(ctx, cashbackPct))
                }
            }
            addView(top)
            if (accounts.isNotEmpty()) {
                addView(Ui.spacer(ctx, 14f))
                addView(PacksScreen.buildMetricsStrip(ctx, accounts))
            } else {
                addView(Ui.spacer(ctx, 8f))
                addView(Ui.tv(ctx, title, 15f, Theme.PURPLE, weight = FontWeight.MEDIUM))
            }
            if (desc.isNotEmpty()) {
                addView(Ui.spacer(ctx, 12f))
                val cleanDesc = desc.trimStart('•', ' ').let { "• $it" }
                var expanded = false
                val descTv = Ui.tv(ctx, cleanDesc, 13.5f, Theme.TEXT_SECONDARY, maxLines = 2).apply {
                    setLineSpacing(Theme.dpF(ctx, 2.5f), 1f)
                }
                addView(descTv)
                if (cleanDesc.length > 75) {
                    val moreTv = Ui.tv(ctx, "more", 13.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                        setPadding(0, Theme.dp(ctx, 4f), Theme.dp(ctx, 8f), 0)
                        setOnClickListener {
                            expanded = !expanded
                            Anim.animateHeightChange(summaryCard, 240L) {
                                descTv.maxLines = if (expanded) Int.MAX_VALUE else 2
                                text = if (expanded) "less" else "more"
                            }
                        }
                    }
                    addView(moreTv)
                }
            }
        }
        body.addView(summaryCard)
        body.addView(Ui.spacer(ctx, 14f))

        val balBar = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.gradientRect(
                ctx,
                Theme.LAVENDER_BG,
                Theme.PINK_SOFT,
                14f,
                GradientDrawable.Orientation.LEFT_RIGHT,
            )
            setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 16f), Theme.dp(ctx, 12f))
            val iconSq = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 36f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                background = Theme.roundRect(ctx, 0xFFE6D5F7.toInt(), 8f)
                addView(
                    Ui.iconView(ctx, IconType.WALLET, Theme.PURPLE, 18f, 1.6f),
                    FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                )
            }
            addView(iconSq)
            addView(
                Ui.tv(ctx, "Total Balance", 15f, Theme.TEXT_PRIMARY).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            val balStr = currentBal?.let { String.format(Locale.US, "Rs. %.2f", it) } ?: "Rs. --"
            addView(Ui.tv(ctx, balStr, 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
            addView(Ui.spacer(ctx, wDp = 6f))
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_PRIMARY, 16f, 1.7f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { app.openMainTab(MainTab.RECHARGE) }
        }
        body.addView(balBar)
        body.addView(Ui.spacer(ctx, 18f))

        body.addView(Ui.tv(ctx, "Payment Method", 16f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        body.addView(Ui.spacer(ctx, 10f))

        val payCard = Ui.card(ctx, elevationDp = 2f).apply {
            addView(Ui.tv(ctx, "Pay by Balance", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, 10f))
            val inner = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, Theme.WHITE, 12f, if (insufficient) Theme.DIVIDER else Theme.PURPLE, 1.2f)
                setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 12f), Theme.dp(ctx, 14f), Theme.dp(ctx, 12f))
                val sq = FrameLayout(ctx).apply {
                    val sz = Theme.dp(ctx, 38f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                    background = Theme.roundRect(ctx, Theme.LAVENDER_BG, 8f)
                    addView(
                        Ui.iconView(ctx, IconType.WALLET, Theme.PURPLE, 18f, 1.6f),
                        FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                    )
                }
                addView(sq)
                val col = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, "Balance", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                    if (insufficient) {
                        addView(Ui.tv(ctx, "Insufficient balance", 13f, Theme.RED))
                    } else {
                        addView(Ui.tv(ctx, "Main account balance", 12.5f, Theme.TEXT_SECONDARY))
                    }
                }
                addView(col)
                val radio = FrameLayout(ctx).apply {
                    val sz = Theme.dp(ctx, 22f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    background = Theme.circle(
                        ctx,
                        if (insufficient) Theme.WHITE else Theme.PURPLE,
                        if (insufficient) Theme.INPUT_BORDER else Theme.PURPLE,
                        1.5f,
                    )
                    if (!insufficient) {
                        addView(
                            Ui.iconView(ctx, IconType.CHECK, Theme.WHITE, 13f, 2f),
                            FrameLayout.LayoutParams(Theme.dp(ctx, 13f), Theme.dp(ctx, 13f), Gravity.CENTER),
                        )
                    }
                }
                addView(radio)
            }
            addView(inner)
        }
        body.addView(payCard)
        body.addView(Ui.spacer(ctx, 14f))

        val paySummary = Ui.card(ctx, elevationDp = 1f).apply {
            addView(Ui.tv(ctx, "Payment Summary", 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, 12f))
            addView(kvRow("Original Price", "Rs. $priceText", boldVal = false))
            addView(Ui.spacer(ctx, 10f))
            addView(Ui.dashedDivider(ctx))
            addView(Ui.spacer(ctx, 10f))
            addView(kvRow("Subtotal", "Rs. $priceText", boldVal = true))
        }
        body.addView(paySummary)
        Anim.animateList(body)

        scroll.addView(body)
        root.addView(scroll)

        val footer = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 12f), Theme.dp(ctx, 16f), Theme.dp(ctx, 14f))
        }
        lateinit var payBtn: TextView
        payBtn = Ui.primaryButton(
            ctx,
            if (insufficient) "Recharge Now" else "Pay Rs. $priceText",
            bgColor = if (insufficient) Theme.PINK else Theme.PURPLE,
            radiusDp = 12f,
            heightDp = 50f,
        ) {
            if (busy) return@primaryButton
            if (insufficient) {
                app.openMainTab(MainTab.RECHARGE)
                return@primaryButton
            }
            app.showDialog(
                title = "Confirm Subscription",
                message = "Subscribe to $title for Rs. $priceText using your main balance?",
                negativeLabel = "NO",
                positiveLabel = "YES",
            ) {
                busy = true
                launchWithLoader(
                    work = { app.auth.authenticated { AccountApi.subscribe(it, plan) } },
                    onSuccess = {
                        busy = false
                        app.showDialog(
                            title = "Subscribed!",
                            message = "$title has been activated successfully.",
                            negativeLabel = "",
                            positiveLabel = "OK",
                            onPositive = { app.pop() },
                        )
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("Subscription Failed", err.message ?: "Unable to subscribe", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            }
        }
        footer.addView(payBtn)
        root.addView(Ui.hDivider(ctx))
        root.addView(footer)
        return root
    }

    private fun kvRow(k: String, v: String, boldVal: Boolean): LinearLayout = Ui.hBox(ctx).apply {
        addView(
            Ui.tv(ctx, k, 15f, Theme.TEXT_PRIMARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        addView(Ui.tv(ctx, v, 15f, Theme.TEXT_PRIMARY, weight = if (boldVal) FontWeight.SEMIBOLD else FontWeight.REGULAR))
    }
}
