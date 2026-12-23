package com.ncell.mod.ui.screens

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.R
import com.ncell.mod.api.LoyaltyApi
import com.ncell.mod.core.LoyaltyTokens
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.SwipeTabPager
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconDrawables
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 1:1 visual replica of com.mventus.ncell.activity Ncell Rewardz (Home, Rewards, Tier, Activity). */
class RewardzScreen(app: AppNavigator) : Screen(app) {

    private lateinit var rewardHost: FrameLayout
    private lateinit var rewardContent: LinearLayout
    private var pointsOverlay: FrameLayout? = null
    private var activeTab = 0 // 0=Home, 1=Rewards, 2=Tier, 3=Activity
    private var loyaltySession: LoyaltyTokens? = null
    private var cardDetails: JSONObject? = null
    private var memberDetails: JSONObject? = null
    private var allOffers: List<JSONObject> = emptyList()
    private var allTransactions: List<JSONObject> = emptyList()
    private var allExpiring: List<JSONObject> = emptyList()

    private var enrolled = false
    private var currentTier = ""
    private var userPoints = 0.0
    private var nextTierName = "SILVER"
    private var remainingSpend = 0.0
    private var progressRatio = 0.55f

    private var rewardsFilter = "All"
    private var rewardsSearch = ""
    private var activityMode = 0 // 0=Point History, 1=Point Expiry
    private var activityType = 0 // 0=Earned, 1=Spent
    private var activityRange = "All"

    private lateinit var topBarTitle: TextView
    private lateinit var syncStrip: com.ncell.mod.ui.SyncStrip
    private lateinit var swipeRefresh: SwipeRefreshView
    private lateinit var contentScroll: ScrollView
    private lateinit var bodyBox: LinearLayout
    private lateinit var bottomBar: LinearLayout

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(0xFFF7F7FC.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top bar matching rz_home_clean.png: "< Ncell Rewardz" + circled (i) button on right
        val topBar = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(0xFFF7F7FC.toInt())
            setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 8f), Theme.dp(ctx, 16f), Theme.dp(ctx, 8f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 62.5f))
            val backBtn = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 36f)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
                isClickable = true
                setOnClickListener {
                    if (activeTab != 0) {
                        selectTab(0)
                    } else {
                        app.pop()
                    }
                }
                addView(
                    Ui.iconView(ctx, IconType.CHEVRON_LEFT, Theme.TEXT_PRIMARY, 23f).apply { translationX = -Theme.dpF(ctx, 2.5f) },
                    FrameLayout.LayoutParams(Theme.dp(ctx, 23f), Theme.dp(ctx, 23f), Gravity.CENTER),
                )
            }
            topBarTitle = Ui.tv(ctx, "Ncell Rewardz", 16f, 0xFF1E2531.toInt(), weight = FontWeight.MEDIUM).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val infoBtn = Ui.circleIconBtn(ctx, IconType.INFO, 0xFF5B616D.toInt(), 0xFFE6E6F0.toInt(), 40f, 23.5f) {
                showRewardzInfoSheet()
            }
            addView(backBtn)
            addView(topBarTitle)
            addView(infoBtn)
        }
        rewardHost = FrameLayout(ctx)
        root.addView(rewardHost, LinearLayout.LayoutParams(-1, 0, 1f))
        rewardContent = Ui.vBox(ctx)
        rewardHost.addView(rewardContent, FrameLayout.LayoutParams(-1, -1))
        rewardContent.addView(topBar)
        syncStrip = Ui.syncStrip(ctx)
        rewardContent.addView(syncStrip)

        contentScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        bodyBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            val p = Theme.dp(ctx, 16f)
            setPadding(p, Theme.dp(ctx, 16.8f), p, Theme.dp(ctx, 24f))
        }
        contentScroll.addView(bodyBox)
        swipeRefresh = SwipeRefreshView(ctx, contentScroll) {
            loadAllRewardzData(fromSwipe = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        rewardContent.addView(swipeRefresh)

        // Exact 4-tab Rewardz bottom bar: Home | Rewards | Tier | Activity
        rewardContent.addView(Ui.hDivider(ctx))
        bottomBar = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            elevation = Theme.dpF(ctx, 6f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 62f))
        }
        rewardContent.addView(bottomBar)

        renderBottomBar()
        loadAllRewardzData()
        return root
    }

    override fun onBackPressed(): Boolean {
        if (pointsOverlay == null) return false
        hidePointsSheet()
        return true
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        topBarTitle.text = when (idx) {
            0 -> "Ncell Rewardz"
            1 -> "All Rewards"
            2 -> "Tier Benefits"
            else -> "Points Activity"
        }
        renderBottomBar()
        contentScroll.scrollTo(0, 0)
        renderCurrentTab()
    }

    private fun renderBottomBar() {
        bottomBar.removeAllViews()
        data class TabItem(val label: String, val icon: IconType)
        val items = listOf(
            TabItem("Home", IconType.HOME_FILLED),
            TabItem("Rewards", IconType.GIFT),
            TabItem("Tier", IconType.CROWN),
            TabItem("Activity", IconType.HISTORY),
        )
        for ((i, item) in items.withIndex()) {
            val active = i == activeTab
            val color = if (active) Theme.PURPLE else 0xFF6E717C.toInt()
            val cell = Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 0f))
                isClickable = true
                val iconView = ImageView(ctx).apply {
                    val sz = Theme.dp(ctx, 22f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(IconDrawables.get(ctx, item.icon, color))
                }
                addView(iconView)
                addView(Ui.spacer(ctx, 4f))
                addView(
                    Ui.tv(
                        ctx,
                        item.label,
                        12f,
                        color,
                        weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR,
                    ).apply { gravity = Gravity.CENTER },
                )
                setOnClickListener {
                    if (activeTab != i) {
                        selectTab(i)
                        Anim.pop(iconView, 0.85f)
                    }
                }
            }
            bottomBar.addView(cell)
        }
    }

    private fun loadAllRewardzData(fromSwipe: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        var hasCachedFull = allOffers.isNotEmpty() || memberDetails != null || enrolled
        if (!fromSwipe && !hasCachedFull && msisdn != null) {
            val fullCache = app.store.readCache(msisdn, "rewardz_full")
            if (fullCache != null) {
                cardDetails = fullCache.optJSONObject("card")
                memberDetails = fullCache.optJSONObject("details")
                val balance = applyCardAndMember(cardDetails, memberDetails)
                if (fullCache.has("enrolled") && !fullCache.optBoolean("enrolled", false)) {
                    enrolled = false
                }
                val cachedOffers = jsonArrayToObjects(fullCache.optJSONArray("offers"))
                allOffers = if (enrolled && cachedOffers.isEmpty() && balance != null && balance < 250) defaultLockedCatalog() else cachedOffers
                allTransactions = jsonArrayToObjects(fullCache.optJSONArray("transactions"))
                allExpiring = jsonArrayToObjects(fullCache.optJSONArray("expiring"))
                hasCachedFull = true
                renderCurrentTab()
                if (app.store.isFresh(msisdn, "rewardz_full", 60_000L)) {
                    syncStrip.setSyncing(false)
                    return
                }
            }
        }
        if (!fromSwipe && !hasCachedFull) {
            // Hydrate tier & points instantly from cached loyalty_card only if enrolled
            msisdn?.let { num ->
                app.store.readCache(num, "loyalty_card")?.let { cached ->
                    cardDetails = cached
                    applyCardAndMember(cached, null)
                }
            }
            bodyBox.removeAllViews()
            if (enrolled && currentTier.isNotEmpty()) {
                bodyBox.addView(buildTierHeroCard(currentTier, showCurrentBadge = false))
                bodyBox.addView(Ui.spacer(ctx, 16f))
            }
            bodyBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }

        // Show hairline SyncStrip when refreshing cached data or triggered by pull-to-refresh
        syncStrip.setSyncing(fromSwipe || hasCachedFull)
        launch(
            work = {
                app.auth.authenticated { acc ->
                    val card = try { LoyaltyApi.cardDetails(acc) } catch (_: Throwable) { null }
                    val session = try {
                        LoyaltyApi.ensureSession(acc, app.store)
                    } catch (e: com.ncell.mod.core.NcellException.Api) {
                        if (card == null) null else throw e
                    }
                    val details = if (session != null) try { LoyaltyApi.details(session) } catch (_: Throwable) { null } else null
                    val offersResp = if (session != null) try { LoyaltyApi.offers(session) } catch (_: Throwable) { null } else null
                    val histResp = if (session != null) try { LoyaltyApi.history(session, "ALL") } catch (_: Throwable) { null } else null
                    val expResp = if (session != null) try { LoyaltyApi.expiring(session) } catch (_: Throwable) { null } else null
                    arrayOf(card, session, details, offersResp, histResp, expResp)
                }
            },
            onSuccess = { arr ->
                val card = arr[0] as? JSONObject
                val session = arr[1] as? LoyaltyTokens
                val details = arr[2] as? JSONObject
                val offersResp = arr[3] as? JSONObject
                val histResp = arr[4] as? JSONObject
                val expResp = arr[5] as? JSONObject

                loyaltySession = session
                cardDetails = card
                memberDetails = details
                val balance = applyCardAndMember(cardDetails, memberDetails)
                val liveOffers = extractArray(offersResp, "items", "redemptionProducts", "offers", "offerList", "products", "data")
                // Only use locked previews when enrolled and balance cannot redeem them.
                allOffers = if (enrolled && liveOffers.isEmpty() && balance != null && balance < 250) defaultLockedCatalog() else liveOffers
                allTransactions = extractArray(histResp, "items", "transactions", "history", "data")
                allExpiring = extractArray(expResp, "items", "expiryPoints", "data")
                if (msisdn != null) {
                    app.store.writeCache(msisdn, "loyalty_card", card ?: JSONObject().put("enrolled", false))
                    val snap = JSONObject().apply {
                        put("enrolled", enrolled)
                        cardDetails?.let { put("card", it) }
                        memberDetails?.let { put("details", it) }
                        put("offers", JSONArray(liveOffers))
                        put("transactions", JSONArray(allTransactions))
                        put("expiring", JSONArray(allExpiring))
                    }
                    app.store.writeCache(msisdn, "rewardz_full", snap)
                }
                renderCurrentTab()
                syncStrip.setSyncing(false)
                if (fromSwipe) swipeRefresh.finishRefresh()
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (fromSwipe || hasCachedFull) {
                    if (fromSwipe) swipeRefresh.finishRefresh()
                    Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    bodyBox.removeAllViews()
                    if (enrolled && currentTier.isNotEmpty()) {
                        bodyBox.addView(buildTierHeroCard(currentTier, showCurrentBadge = false))
                        bodyBox.addView(Ui.spacer(ctx, 16f))
                    }
                    bodyBox.addView(Ui.errorCard(ctx, err.message ?: "Unable to load Ncell Rewardz") { loadAllRewardzData(false) })
                }
            },
        )
    }

    private fun jsonArrayToObjects(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun applyCardAndMember(card: JSONObject?, details: JSONObject?): Double? {
        val member = details?.optJSONObject("loyaltyDetails") ?: details?.optJSONObject("data") ?: details
        val rawTier = card?.firstStr("loyalty", "loyaltyTier", "tierName", "tier").orEmpty()
            .ifEmpty { member?.optJSONObject("currentTier")?.firstStr("tierName", "name").orEmpty() }
            .ifEmpty { member?.firstStr("tierName", "tier").orEmpty() }
            .trim()
        val hasValidTier = LoyaltyApi.isValidTier(rawTier)

        val ptsStr = card?.str("loyaltyPoints").orEmpty()
            .ifEmpty { member?.firstStr("currentPoints", "availablePoints", "totalPoints", "pointsBalance", "points").orEmpty() }
        val points = ptsStr.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        userPoints = points ?: 0.0

        val explicitFlag = when {
            card?.has("enrolled") == true -> card.optBoolean("enrolled", false)
            member?.has("isEnrolled") == true -> member.optBoolean("isEnrolled", false)
            member?.has("enrolled") == true -> member.optBoolean("enrolled", false)
            else -> null
        }
        enrolled = explicitFlag ?: (hasValidTier || (points != null && points > 0.0))
        currentTier = if (hasValidTier) rawTier.uppercase(Locale.US) else ""

        val nextObj = member?.optJSONArray("nextTier")?.optJSONObject(0)
        nextTierName = nextObj?.firstStr("tierName", "name").orEmpty().ifEmpty {
            when (currentTier) {
                "BRONZE" -> "SILVER"
                "SILVER" -> "GOLD"
                "GOLD" -> "PLATINUM"
                else -> "BRONZE"
            }
        }.uppercase(Locale.US)

        val rem = nextObj?.optDouble("remainingValue", Double.NaN)?.takeIf { !it.isNaN() }
            ?: member?.optJSONObject("progress")?.optDouble("remainingValue", Double.NaN)?.takeIf { !it.isNaN() }
        if (rem != null && rem >= 0.0) {
            remainingSpend = rem
            val threshold = when (currentTier) {
                "BRONZE" -> 150.0
                "SILVER" -> 350.0
                "GOLD" -> 700.0
                else -> 700.0
            }
            progressRatio = ((threshold - rem) / threshold).toFloat().coerceIn(0.08f, 1f)
        }
        return points
    }

    /** Clean not-enrolled state matching Ncell Club (original app screenshot). */
    private fun renderNotEnrolledState() {
        val statusBanner = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, Theme.WHITE, 12f, 0xFFE6E6EE.toInt(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 14f), Theme.dp(ctx, 14f), Theme.dp(ctx, 14f))
            addView(
                Ui.iconView(ctx, IconType.CROWN, 0xFF7B7F8A.toInt(), 20f).apply {
                    layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 20f), Theme.dp(ctx, 20f))
                },
            )
            addView(Ui.spacer(ctx, wDp = 10f))
            addView(
                Ui.tv(ctx, "You are not enrolled for the Ncell Club", 14f, 0xFF5A5E6B.toInt(), weight = FontWeight.REGULAR).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
        }
        bodyBox.addView(statusBanner)
        bodyBox.addView(Ui.spacer(ctx, 16f))

        val infoCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 16f, borderColor = 0xFFEAEAF2.toInt(), padDp = 0f, elevationDp = 1.5f).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Theme.dp(ctx, 22f), Theme.dp(ctx, 26f), Theme.dp(ctx, 22f), Theme.dp(ctx, 26f))

            val circleSz = Theme.dp(ctx, 56f)
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(circleSz, circleSz)
                    background = Theme.circle(ctx, 0xFFEEE6F7.toInt())
                    val iconSz = Theme.dp(ctx, 26f)
                    addView(
                        Ui.iconView(ctx, IconType.GIFT, Theme.PURPLE, 26f),
                        FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER),
                    )
                },
            )
            addView(Ui.spacer(ctx, 18f))

            val rawText = "Spend NPR 50 or more within 30 days to get enrolled into the Ncell Club."
            val span = SpannableString(rawText).apply {
                val start = rawText.indexOf("NPR 50 or more")
                if (start >= 0) {
                    setSpan(
                        android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        start,
                        start + "NPR 50 or more".length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            addView(
                Ui.tv(ctx, "", 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.REGULAR).apply {
                    text = span
                    gravity = Gravity.CENTER_HORIZONTAL
                    setLineSpacing(Theme.dpF(ctx, 3f), 1f)
                },
            )
            addView(Ui.spacer(ctx, 10f))
            addView(
                Ui.tv(ctx, "Note: Recharge is excluded.", 13.5f, 0xFF6B6E78.toInt()).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
        }
        bodyBox.addView(infoCard)
        Anim.animateList(bodyBox)
    }

    private fun renderCurrentTab() {
        bodyBox.removeAllViews()
        when (activeTab) {
            0 -> renderHomeTab()
            1 -> renderRewardsTab()
            2 -> renderTierTab()
            else -> renderActivityTab()
        }
    }

    /** Rewardz Home tab (shows Ncell Club enrollment prompt if not enrolled). */
    private fun renderHomeTab() {
        if (!enrolled || currentTier.isEmpty()) {
            renderNotEnrolledState()
            return
        }
        bodyBox.addView(buildTierHeroCard(currentTier, showCurrentBadge = false))
        bodyBox.addView(Ui.spacer(ctx, 23f))

        bodyBox.addView(Ui.tv(ctx, "Unlock More", 16f, 0xFF1E2531.toInt(), weight = FontWeight.MEDIUM))
        bodyBox.addView(Ui.spacer(ctx, 27.3f))

        if (allOffers.isEmpty()) {
            bodyBox.addView(Ui.emptyView(ctx, "No Rewardz offers available right now."))
        } else {
            bodyBox.addView(buildRewardCarousel(allOffers))
        }

        bodyBox.addView(Ui.spacer(ctx, 18f))
        bodyBox.addView(buildNextTierBanner())
        Anim.animateList(bodyBox)
    }

    /** All Rewards tab. */
    private fun renderRewardsTab() {
        if (!enrolled || currentTier.isEmpty()) {
            renderNotEnrolledState()
            return
        }
        bodyBox.addView(buildTierHeroCard(currentTier, showCurrentBadge = false))
        bodyBox.addView(Ui.spacer(ctx, 14f))

        // Search... bar with search icon
        val searchBox = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, Theme.WHITE, 12f, 0xFFE6E6EE.toInt(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 44f))
            setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 12f), 0)
            addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 18f))
            addView(Ui.spacer(ctx, wDp = 8f))
        }
        val listHolder = Ui.vBox(ctx)
        val searchIn = EditText(ctx).apply {
            hint = "Search..."
            setText(rewardsSearch)
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 14.5f
            typeface = Theme.font(ctx, FontWeight.REGULAR)
            setTextColor(Theme.TEXT_PRIMARY)
            setHintTextColor(Theme.TEXT_MUTED)
            background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    rewardsSearch = s?.toString()?.trim().orEmpty()
                    populateFilteredRewards(listHolder)
                }
            })
        }
        searchBox.addView(searchIn)
        bodyBox.addView(searchBox)
        bodyBox.addView(Ui.spacer(ctx, 12f))

        // Filter pills: All (pink) | Data | Voice | SMS | Bonus
        val hScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
        fun renderFilterPills() {
            chipRow.removeAllViews()
            val cats = listOf("All", "Data", "Voice", "SMS", "Bonus")
            for ((i, c) in cats.withIndex()) {
                val active = c == rewardsFilter
                chipRow.addView(
                    Ui.tv(
                        ctx,
                        c,
                        13.5f,
                        if (active) Theme.WHITE else Theme.TEXT_PRIMARY,
                        weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR,
                    ).apply {
                        background = Theme.ripple(
                            Theme.roundRect(ctx, if (active) Theme.PINK else Theme.WHITE, 20f, if (active) Theme.PINK else Theme.DIVIDER, 1f),
                        )
                        setPadding(Theme.dp(ctx, 18f), Theme.dp(ctx, 8f), Theme.dp(ctx, 18f), Theme.dp(ctx, 8f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener {
                            rewardsFilter = c
                            renderFilterPills()
                            populateFilteredRewards(listHolder)
                        }
                    },
                )
                if (i < cats.size - 1) chipRow.addView(Ui.spacer(ctx, wDp = 8f))
            }
        }
        renderFilterPills()
        hScroll.addView(chipRow)
        bodyBox.addView(hScroll)
        bodyBox.addView(Ui.spacer(ctx, 16f))

        bodyBox.addView(Ui.tv(ctx, "More Rewards", 18f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
        bodyBox.addView(Ui.spacer(ctx, 12f))
        bodyBox.addView(listHolder)
        populateFilteredRewards(listHolder)
        bodyBox.addView(Ui.spacer(ctx, 18f))
        bodyBox.addView(buildNextTierBanner())
    }

    private fun populateFilteredRewards(holder: LinearLayout) {
        holder.removeAllViews()
        val q = rewardsSearch.lowercase(Locale.US)
        val filtered = allOffers.filter { o ->
            val hay = "${o.firstStr("offerName", "name")} ${o.firstStr("offerDescription", "description", "subOfferTypeName", "offerTypeName")}".lowercase(Locale.US)
            val matchCat = when (rewardsFilter) {
                "All" -> true
                "Data" -> hay.contains("gb") || hay.contains("mb") || hay.contains("data")
                "Voice" -> hay.contains("min") || hay.contains("voice") || hay.contains("call")
                "SMS" -> hay.contains("sms")
                "Bonus" -> hay.contains("bonus") || hay.contains("rs")
                else -> true
            }
            matchCat && (q.isEmpty() || hay.contains(q))
        }
        if (filtered.isEmpty()) {
            holder.addView(Ui.emptyView(ctx, "No matching rewards found."))
        } else {
            holder.addView(buildRewardCarousel(filtered))
        }
    }

    /** 1:1 replica of Tier Benefits tab (rz_tier.png). */
    private fun renderTierTab() {
        val tiers = listOf("BRONZE", "SILVER", "GOLD", "PLATINUM")
        val hScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val cardRow = Ui.hBox(ctx, Gravity.TOP)
        val cardWidth = (ctx.resources.displayMetrics.widthPixels - Theme.dp(ctx, 56f)).coerceAtLeast(Theme.dp(ctx, 280f))
        for ((i, t) in tiers.withIndex()) {
            val isCurr = enrolled && t == currentTier
            val c = buildTierHeroCard(t, showCurrentBadge = isCurr).apply {
                layoutParams = LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            cardRow.addView(c)
            if (i < tiers.size - 1) cardRow.addView(Ui.spacer(ctx, wDp = 12f))
        }
        hScroll.addView(cardRow)
        bodyBox.addView(hScroll)
        bodyBox.addView(Ui.spacer(ctx, 18f))

        // Benefits card
        val benTitle = if (enrolled && currentTier.isNotEmpty()) "Benefits at $currentTier Tier" else "Ncell Club Benefits"
        val benTierLabel = if (enrolled && currentTier.isNotEmpty()) currentTier else "All Tiers"
        val benCard = Ui.card(ctx, radiusDp = 16f, padDp = 16f, elevationDp = 1.5f).apply {
            addView(Ui.tv(ctx, benTitle, 16.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
            addView(Ui.spacer(ctx, 14f))
            val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
            val chkWrap = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 32f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                background = Theme.circle(ctx, Theme.LAVENDER_BG)
                addView(
                    FrameLayout(ctx).apply {
                        val inSz = Theme.dp(ctx, 20f)
                        layoutParams = FrameLayout.LayoutParams(inSz, inSz, Gravity.CENTER)
                        background = Theme.circle(ctx, Theme.PURPLE)
                        addView(
                            Ui.iconView(ctx, IconType.CHECK, Theme.WHITE, 11f),
                            FrameLayout.LayoutParams(Theme.dp(ctx, 11f), Theme.dp(ctx, 11f), Gravity.CENTER),
                        )
                    },
                )
            }
            val col = Ui.vBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, benTierLabel, 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                addView(Ui.spacer(ctx, 3f))
                addView(Ui.tv(ctx, "Redeem telco rewards using Ncell Points.", 14f, Theme.TEXT_SECONDARY))
            }
            row.addView(chkWrap)
            row.addView(col)
            addView(row)
        }
        bodyBox.addView(benCard)
        bodyBox.addView(Ui.spacer(ctx, 18f))

        // Tier-wise Spending & Points table (exact match to rz_tier.png)
        bodyBox.addView(Ui.tv(ctx, "Tier-wise Spending & Points", 17f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
        bodyBox.addView(Ui.spacer(ctx, 12f))

        val tableCard = Ui.card(ctx, radiusDp = 16f, padDp = 0f, elevationDp = 1.5f).apply {
            clipToOutline = true
            val header = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                setBackgroundColor(Theme.LAVENDER_BG)
                setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 14f), Theme.dp(ctx, 16f), Theme.dp(ctx, 14f))
                addView(Ui.tv(ctx, "Tier", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f)
                })
                addView(Ui.tv(ctx, "Spending (NPR)", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f)
                })
                addView(Ui.tv(ctx, "Points Earned", 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f)
                })
            }
            addView(header)

            val rows = listOf(
                Triple("Bronze", "NPR 50 - 150", "100 - 300"),
                Triple("Silver", "Above NPR 150 - 350", "Above 300 - 700"),
                Triple("Gold", "Above NPR 350 - 700", "Above 700 - 1400"),
                Triple("Platinum", "Above NPR 700", "Above 1400"),
            )
            for ((idx, r) in rows.withIndex()) {
                if (idx > 0) addView(Ui.hDivider(ctx))
                val tr = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 15f), Theme.dp(ctx, 16f), Theme.dp(ctx, 15f))
                    addView(Ui.tv(ctx, r.first, 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f)
                    })
                    addView(Ui.tv(ctx, r.second, 13.5f, Theme.TEXT_SECONDARY).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f)
                    })
                    addView(Ui.tv(ctx, r.third, 13.5f, Theme.TEXT_SECONDARY).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f)
                    })
                }
                addView(tr)
            }
        }
        bodyBox.addView(tableCard)
        Anim.animateList(bodyBox)
    }

    /** 1:1 replica of Points Activity tab (rz_activity.png). */
    private fun renderActivityTab() {
        // Segmented toggle: Point History | Point Expiry
        val segWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.roundRect(ctx, 0xFFF0F0F5.toInt(), 12f)
            setPadding(Theme.dp(ctx, 4f), Theme.dp(ctx, 4f), Theme.dp(ctx, 4f), Theme.dp(ctx, 4f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 46f))
        }
        for ((i, label) in listOf("Point History", "Point Expiry").withIndex()) {
            val active = i == activityMode
            segWrap.addView(
                Ui.tv(
                    ctx,
                    label,
                    14.5f,
                    if (active) Theme.PURPLE else Theme.TEXT_SECONDARY,
                    weight = if (active) FontWeight.SEMIBOLD else FontWeight.MEDIUM,
                ).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    background = if (active) Theme.roundRect(ctx, Theme.WHITE, 9f) else null
                    if (active) elevation = Theme.dpF(ctx, 1.5f)
                    isClickable = true
                    setOnClickListener {
                        if (activityMode != i) {
                            activityMode = i
                            renderCurrentTab()
                        }
                    }
                },
            )
        }
        bodyBox.addView(segWrap)
        bodyBox.addView(Ui.spacer(ctx, 12f))

        if (activityMode == 1) {
            // Point Expiry list
            if (allExpiring.isEmpty()) {
                bodyBox.addView(Ui.emptyView(ctx, "No expiring Rewardz points."))
            } else {
                val card = Ui.card(ctx, radiusDp = 16f, padDp = 14f, elevationDp = 1.5f)
                for ((i, item) in allExpiring.withIndex()) {
                    if (i > 0) card.addView(Ui.hDivider(ctx))
                    val pts = item.firstStr("points", "expiringPoints").ifEmpty { "--" }
                    val dt = NepalTime.formatFriendlyDate(item.firstStr("expiryDate", "date"))
                    card.addView(
                        Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                            setPadding(0, Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 12f))
                            addView(Ui.tv(ctx, "Expiring ${dt.ifEmpty { "soon" }}", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            addView(Ui.tv(ctx, "$pts pts", 15f, Theme.PINK, weight = FontWeight.SEMIBOLD))
                        },
                    )
                }
                bodyBox.addView(card)
            }
            return
        }

        // Gliding Earned | Spent tabs with 1:1 full-width SwipeTabPager
        val subTabs = AnimatedTabBar(ctx, scrollable = false).apply {
            setBackgroundColor(0xFFF7F7FC.toInt())
        }
        val earnedHolder = Ui.vBox(ctx)
        val spentHolder = Ui.vBox(ctx)
        val actPager = SwipeTabPager(ctx, matchHeight = false).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            minimumHeight = Theme.dp(ctx, 220f)
            linkedTabBar = subTabs
            setPages(listOf(earnedHolder, spentHolder), activityType)
            onPageSelected = { idx -> activityType = idx }
        }
        subTabs.setTabs(listOf("Earned", "Spent"), activityType) { idx ->
            activityType = idx
            actPager.setCurrentPage(idx, animate = true, notify = false)
        }
        bodyBox.addView(subTabs)
        bodyBox.addView(Ui.hDivider(ctx))
        bodyBox.addView(Ui.spacer(ctx, 12f))

        // Filter pills: All (pink) | Last 3 Months
        val fRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
        for ((i, label) in listOf("All", "Last 3 Months").withIndex()) {
            val active = label == activityRange
            fRow.addView(
                Ui.tv(ctx, label, 13.5f, if (active) Theme.WHITE else Theme.TEXT_PRIMARY, weight = if (active) FontWeight.MEDIUM else FontWeight.REGULAR).apply {
                    background = Theme.ripple(
                        Theme.roundRect(ctx, if (active) Theme.PINK else 0xFFF0F0F5.toInt(), 10f),
                    )
                    setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 9f), Theme.dp(ctx, 16f), Theme.dp(ctx, 9f))
                    isClickable = true
                    setOnClickListener {
                        activityRange = label
                        renderCurrentTab()
                    }
                },
            )
            if (i == 0) fRow.addView(Ui.spacer(ctx, wDp = 10f))
        }
        bodyBox.addView(fRow)
        bodyBox.addView(Ui.spacer(ctx, 14f))

        bodyBox.addView(actPager)
        populateTransactions(earnedHolder, 0)
        populateTransactions(spentHolder, 1)
    }

    private fun populateTransactions(holder: LinearLayout, type: Int = activityType) {
        holder.removeAllViews()
        val filtered = allTransactions.filter { h ->
            val t = h.firstStr("activity", "transactionType", "type", "action").lowercase(Locale.US)
            val isSpent = t.contains("burn") || t.contains("redeem") || t.contains("spent") || t.contains("debit")
            if (type == 0) !isSpent else isSpent
        }
        if (filtered.isEmpty()) {
            holder.addView(Ui.emptyView(ctx, if (type == 0) "No earned points yet." else "No redeemed points yet."))
            return
        }
        val listCard = Ui.card(ctx, radiusDp = 16f, padDp = 14f, elevationDp = 1.5f)
        for ((i, h) in filtered.withIndex()) {
            if (i > 0) listCard.addView(Ui.hDivider(ctx))
            val desc = h.firstStr("productname", "productName", "description", "remarks", "offerName", "eventName", "activity", "transactionType").ifEmpty { "Points Activity" }
            val rawPts = h.firstStr("rewardPoints", "points", "transactionPoints", "earnedPoints", "burnPoints")
            val ptsClean = rawPts.toDoubleOrNull()?.let {
                if (it == it.toLong().toDouble()) it.toLong().toString() else String.format(Locale.US, "%.1f", it)
            } ?: rawPts
            val rawDt = h.firstStr("date", "transactionDate", "createdDate", "eventDate")
            val dt = NepalTime.formatFriendlyDateTime(rawDt).ifEmpty { rawDt }
            val isEarned = activityType == 0

            val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                setPadding(0, Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 12f))
                val sq = FrameLayout(ctx).apply {
                    val sz = Theme.dp(ctx, 40f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 12f) }
                    background = Theme.roundRect(ctx, Theme.LAVENDER_BG, 10f)
                    addView(
                        Ui.iconView(ctx, IconType.DATA, Theme.PURPLE, 18f),
                        FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                    )
                }
                val mid = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, desc, 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1))
                    if (dt.isNotEmpty()) {
                        addView(Ui.spacer(ctx, 3f))
                        addView(Ui.tv(ctx, dt, 12.5f, Theme.TEXT_SECONDARY, maxLines = 1))
                    }
                }
                val right = Ui.vBox(ctx).apply {
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = Theme.dp(ctx, 10f) }
                    val sign = if (isEarned) "+" else "-"
                    val clr = if (isEarned) Theme.GREEN_TEXT else Theme.PINK
                    addView(
                        Ui.tv(ctx, "$sign$ptsClean pts", 15f, clr, weight = FontWeight.SEMIBOLD).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                        },
                    )
                    addView(Ui.spacer(ctx, 2f))
                    addView(
                        Ui.tv(ctx, if (isEarned) "Earned" else "Spent", 12.5f, clr).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                        },
                    )
                }
                addView(sq)
                addView(mid)
                addView(right)
            }
            listCard.addView(row)
        }
        holder.addView(listCard)
        Anim.animateList(holder)
    }

    /** Exact Bronze/Silver/Gold/Platinum winged-emblem hero card with progress bar (rz_home_clean.png). */
    private fun bronzeEmblem() = object : View(ctx) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
        }
        private val wing = Path().apply {
            moveTo(23f, 2f)
            quadTo(14f, 10f, 1f, 11f)
            quadTo(1f, 1f, 4f, -3f)
            quadTo(4f, -14f, 8f, -17f)
            quadTo(8f, -27f, 23f, -29f)
            close()
        }
        private val shield = Path().apply {
            moveTo(0f, -38f)
            lineTo(33f, -19f); lineTo(33f, 19f); lineTo(0f, 38f)
            lineTo(-33f, 19f); lineTo(-33f, -19f); close()
        }
        private val star = Path().apply {
            moveTo(0f,-12f); lineTo(4f,-4f); lineTo(12f,-3f); lineTo(6f,3f)
            lineTo(7f,11f); lineTo(0f,7f); lineTo(-7f,11f); lineTo(-6f,3f)
            lineTo(-12f,-3f); lineTo(-4f,-4f); close()
        }
        init {
            scaleX = 1.25f
            scaleY = 1.04f
            translationX = -Theme.dpF(ctx, 2.7f)
            translationY = -Theme.dpF(ctx, 1.3f)
        }
        override fun onDraw(c: Canvas) {
            c.scale(width / 110f, height / 80f)
            val edge = 0xFF77420F.toInt()
            val rim = 0xFFA6794D.toInt()
            repeat(2) {
                c.save()
                if (it == 1) { c.translate(110f,0f); c.scale(-1f,1f) }
                c.translate(0f, 27f)
                c.scale(1f,-1f)
                ink.style = Paint.Style.FILL
                ink.color = rim
                c.drawPath(wing, ink)
                ink.color = edge
                ink.style = Paint.Style.STROKE
                ink.strokeWidth = 2f
                c.drawPath(wing, ink)
                c.drawLine(4f,-3f,23f,-10f,ink)
                c.drawLine(8f,-17f,23f,-22f,ink)
                c.restore()
            }
            c.translate(55f,40f)
            ink.pathEffect = soft
            ink.style = Paint.Style.FILL_AND_STROKE
            ink.strokeWidth = 4f
            ink.color = edge
            c.drawPath(shield, ink)
            ink.style = Paint.Style.FILL
            ink.color = rim
            c.drawPath(shield, ink)
            c.save()
            c.scale(.8f,.8f)
            ink.color = 0xFF936331.toInt()
            c.drawPath(shield, ink)
            c.restore()
            ink.pathEffect = null
            ink.color = 0xFF89380A.toInt()
            c.drawPath(star, ink)
        }
        private val soft = android.graphics.CornerPathEffect(6f)
    }

    private fun rewardLock() = object : View(ctx) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF5B616D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            strokeCap = Paint.Cap.ROUND
        }
        override fun onDraw(c: Canvas) {
            c.scale(width / 24f, height / 24f)
            c.drawRoundRect(4.3f,9.3f,19.7f,20.5f,.65f,.65f,ink)
            c.drawArc(8.5f,3f,15.5f,10f,180f,180f,false,ink)
            c.drawLine(8.5f,6.5f,8.5f,9f,ink)
            c.drawLine(15.5f,6.5f,15.5f,9f,ink)
            c.drawCircle(12f,13.8f,1.75f,ink)
            c.drawLine(12f,15.6f,12f,17.8f,ink)
        }
    }

    private fun buildTierHeroCard(tier: String, showCurrentBadge: Boolean): LinearLayout {
        val msisdn = app.store.activeMsisdnHint().orEmpty()
        val ptsFmt = if (userPoints == userPoints.toLong().toDouble()) userPoints.toLong().toString()
        else String.format(Locale.US, "%.0f", userPoints)
        val isOwnTier = enrolled && tier == currentTier

        val bronze = tier.equals("BRONZE", true)
        return object : LinearLayout(ctx) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val band = Path().apply {
                moveTo(695f, 0f)
                lineTo(1091f, 0f)
                lineTo(744f, 364f)
                lineTo(347f, 364f)
                close()
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.save()
                canvas.scale(width / 992f, height / 364f)
                paint.color = 0x14FFFFFF
                canvas.drawPath(band, paint)
                for (x in 0..14) {
                    paint.alpha = 30 - x * 2
                    for (y in 0..21) canvas.drawCircle(8f + x * 16f, 8f + y * 16f, 3.5f, paint)
                }
                canvas.restore()
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            clipChildren = false
            clipToPadding = false
            background = if (bronze) Theme.roundRect(ctx, 0xFFB7732B.toInt(), 12f)
                else Theme.tierGradient(ctx, tier).apply { cornerRadius = Theme.dpF(ctx, 12f) }
            val pad = Theme.dp(ctx, 16f)
            setPadding(pad, pad, pad, Theme.dp(ctx, 18f))

            val topRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                clipChildren = false
                val emblem = if (bronze) bronzeEmblem() else ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_orig_tier_winged)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                addView(emblem, LinearLayout.LayoutParams(Theme.dp(ctx, 64f), Theme.dp(ctx, 56f)).apply {
                    marginEnd = Theme.dp(ctx, 18f)
                })
                val mid = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    translationY = -Theme.dpF(ctx, 1.9f)
                    val tRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                        addView(Ui.tv(ctx, tier, 16f, Theme.WHITE, weight = FontWeight.MEDIUM))
                        addView(Ui.spacer(ctx, wDp = 6f))
                        addView(Ui.iconView(ctx, IconType.INFO, Theme.WHITE, 16f))
                    }
                    addView(tRow)
                    addView(Ui.spacer(ctx, 4f))
                    val ptsText = if (isOwnTier) "$ptsFmt pts" else "Tier"
                    val span = SpannableString(ptsText).apply {
                        val sp = ptsText.indexOf(' ')
                        if (sp > 0) setSpan(AbsoluteSizeSpan(14, true), sp, ptsText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    addView(Ui.tv(ctx, span, 20f, Theme.WHITE, weight = FontWeight.MEDIUM))
                }
                val right = Ui.vBox(ctx).apply {
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    addView(
                        Ui.tv(ctx, msisdn, 12f, Theme.WHITE).apply {
                            translationY = Theme.dpF(ctx, 5f)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                        },
                    )
                    if (showCurrentBadge) {
                        addView(Ui.spacer(ctx, 6f))
                        addView(
                            Ui.tv(ctx, "Current Tier", 12f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                                background = Theme.roundRect(ctx, 0xEEFFFFFF.toInt(), 6f)
                                setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 4f), Theme.dp(ctx, 10f), Theme.dp(ctx, 4f))
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                )
                            },
                        )
                    }
                }
                addView(mid)
                addView(right)
                (right.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.TOP
            }
            addView(topRow)
            addView(Ui.spacer(ctx, 14f))

            // Rounded progress bar track matching rz_home_clean.png
            val track = FrameLayout(ctx).apply {
                translationY = Theme.dpF(ctx, .35f)
                background = Theme.roundRect(ctx, Theme.WHITE, 6f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 8f))
            }
            val fillRatio = if (isOwnTier) progressRatio else 0.12f
            val fillBar = View(ctx).apply {
                background = Theme.roundRect(ctx, 0xFFD9A066.toInt(), 6f)
            }
            track.addView(fillBar, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            track.post {
                val w = (track.width * fillRatio).toInt().coerceAtLeast(Theme.dp(ctx, 16f))
                fillBar.layoutParams.width = w
                fillBar.requestLayout()
            }
            addView(track)
            addView(Ui.spacer(ctx, 5.5f))

            val spendMsg = if (isOwnTier && remainingSpend > 0.0) {
                "Spend Rs. ${formatSpend(remainingSpend)} more to reach $nextTierName"
            } else if (isOwnTier) {
                "You're enjoying $tier tier rewards"
            } else {
                "Unlock exclusive $tier tier rewards"
            }
            addView(Ui.tv(ctx, spendMsg, 12f, Theme.WHITE))
        }
    }

    /** Horizontal carousel of exact square reward cards (rz_home_clean.png & rz_rewards.png). */
    private fun buildRewardCarousel(offers: List<JSONObject>): HorizontalScrollView {
        val hScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        val row = Ui.hBox(ctx, Gravity.TOP)
        for ((i, offer) in offers.withIndex()) {
            row.addView(buildRewardCard(offer))
            if (i < offers.size - 1) row.addView(Ui.spacer(ctx, wDp = 12f))
        }
        hScroll.addView(row)
        return hScroll
    }

    private fun buildRewardCard(offer: JSONObject): View {
        val name = offer.firstStr("offerName", "name").ifEmpty { "Rewardz Offer" }
        val ptsRaw = offer.firstStr("points", "pointsRequired", "loyaltyPoints", "burnPoints").ifEmpty { "0" }
        val ptsNum = ptsRaw.toDoubleOrNull() ?: 0.0
        val ptsClean = if (ptsNum == ptsNum.toLong().toDouble()) ptsNum.toLong().toString() else ptsRaw
        val validity = offer.firstStr("validity", "validityText").let { v ->
            if (v.isNotEmpty()) (if (v.startsWith("Valid", true)) v else "Valid for $v")
            else offer.firstStr("offerDescription", "description", "subOfferTypeName").ifEmpty { "Valid for 1 day" }
        }
        val locked = userPoints < ptsNum
        val hay = "$name $validity".lowercase(Locale.US)
        val icon = when {
            hay.contains("min") || hay.contains("voice") || hay.contains("call") -> IconType.PHONE
            hay.contains("sms") -> IconType.SMS
            hay.contains("gb") || hay.contains("mb") || hay.contains("data") -> IconType.BUY_DATA
            else -> IconType.GIFT
        }

        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 160f), ViewGroup.LayoutParams.WRAP_CONTENT)
            background = Theme.roundRect(ctx, if (locked) 0xFFEDEDF3.toInt() else Theme.WHITE, 12f, 0xFFD9D9E2.toInt(), 1f)
            elevation = 0f

            if (locked) {
                addView(
                    rewardLock(),
                    FrameLayout.LayoutParams(Theme.dp(ctx, 28f), Theme.dp(ctx, 28f), Gravity.TOP or Gravity.END).apply {
                        topMargin = Theme.dp(ctx, 10f)
                        marginEnd = Theme.dp(ctx, 10f)
                    },
                )
            }

            val col = Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 16.4f), Theme.dp(ctx, 12f), Theme.dp(ctx, 14f))
                val circle = FrameLayout(ctx).apply {
                    val sz = Theme.dp(ctx, 48f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    background = Theme.circle(ctx, if (locked) 0xFFE5E6EB.toInt() else Theme.LAVENDER_BG)
                    addView(
                        Ui.iconView(ctx, icon, if (locked) 0xFF7A7E87.toInt() else Theme.PURPLE, 22f),
                        FrameLayout.LayoutParams(Theme.dp(ctx, 26f), Theme.dp(ctx, 26f), Gravity.CENTER),
                    )
                }
                addView(circle)
                addView(Ui.spacer(ctx, 10f))
                addView(
                    Ui.tv(ctx, name, 14f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                        gravity = Gravity.CENTER
                    },
                )
                addView(Ui.spacer(ctx, 4.7f))
                addView(
                    Ui.tv(ctx, validity, 12.5f, Theme.TEXT_SECONDARY, maxLines = 1).apply {
                        gravity = Gravity.CENTER
                    },
                )
                addView(Ui.spacer(ctx, 10.8f))
                addView(
                    Ui.tv(ctx, "$ptsClean pts", 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        background = Theme.roundRect(ctx, Color.TRANSPARENT, 14f, 0xFF5B616D.toInt(), 1f)
                        setPadding(Theme.dp(ctx, 6.9f), Theme.dp(ctx, 1.5f), Theme.dp(ctx, 6.9f), Theme.dp(ctx, 1.5f))
                    },
                )
                addView(Ui.spacer(ctx, 17f))
                addView(
                    Ui.primaryButton(
                        ctx,
                        "Redeem",
                        if (locked) 0xFF5D626E.toInt() else Theme.PURPLE,
                        radiusDp = 6f,
                        heightDp = 36f,
                    ) {
                        if (locked) {
                            showNotEnoughPointsSheet(ptsClean)
                        } else {
                            loyaltySession?.let { confirmRedeem(it, offer, name, ptsClean) }
                        }
                    }.apply { textSize = 13.5f },
                )
            }
            addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /** Exact lavender next-tier bar ("You're Rs. 61.9 away from SILVER tier  View Benefits"). */
    private fun buildNextTierBanner(): LinearLayout = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        background = Theme.roundRect(ctx, 0xFFF6EEFC.toInt(), 10f, 0xFFE3CDF7.toInt(), 1f)
        setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 11f), Theme.dp(ctx, 12f), Theme.dp(ctx, 11f))
        addView(Ui.iconView(ctx, IconType.CROWN, Theme.PURPLE, 18f))
        addView(Ui.spacer(ctx, wDp = 8f))
        val msg = if (remainingSpend > 0.0) {
            "You're Rs. ${formatSpend(remainingSpend)} away from $nextTierName tier"
        } else {
            "Explore your $currentTier tier benefits"
        }
        addView(
            Ui.tv(ctx, msg, 12.5f, Theme.TEXT_PRIMARY, maxLines = 1).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        addView(Ui.spacer(ctx, wDp = 8f))
        addView(
            Ui.tv(ctx, "View Benefits", 12.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                isClickable = true
                setOnClickListener { selectTab(2) }
            },
        )
    }

    /** 1:1 replica of "Not Enough Points" bottom sheet (rz_01_home.png). */
    // The carrier sheet covers only the embedded Rewardz page, leaving the app header clear.
    private fun showNotEnoughPointsSheet(neededPts: String) {
        if (pointsOverlay != null || !rewardHost.isAttachedToWindow) return
        fun dp(value: Int) = Theme.dp(ctx, value.toFloat())
        val layer = FrameLayout(ctx).apply {
            setBackgroundColor(0x6C000000)
            setOnClickListener { hidePointsSheet() }
        }
        val panel = Ui.vBox(ctx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = Theme.topRoundRect(ctx, Theme.WHITE, 24f)
            elevation = Theme.dpF(ctx, 14f)
            isClickable = true
            setPadding(dp(16), dp(15), dp(16), dp(20))
            addView(rewardLock().apply { translationY = Theme.dpF(ctx, 1.5f) },
                LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(Ui.spacer(ctx, 16f))
            addView(Ui.tv(ctx, "Not Enough Points", 25.6f, Color.BLACK, weight = FontWeight.SEMIBOLD).apply {
                translationY = -Theme.dpF(ctx, .8f)
                gravity = Gravity.CENTER
            })
            addView(Ui.spacer(ctx, 4f))
            addView(Ui.tv(ctx, "You’re Almost There! You need at least $neededPts Ncell Points to redeem your first telco reward.",
                14.2f, 0xFF5B616D.toInt()).apply {
                textScaleX = .935f
                translationY = Theme.dpF(ctx, 1.7f)
                gravity = Gravity.CENTER
                setLineSpacing(Theme.dpF(ctx, 7f), 1f)
            })
            addView(Ui.spacer(ctx, 25.5f))
            addView(Ui.primaryButton(ctx, "Earn Points", 0xFF692C91.toInt(), 12f, 52f) {
                hidePointsSheet()
                app.openMainTab(MainTab.PACKS)
            }.apply { textSize = 16f })
        }
        val scroller = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(panel)
        }
        layer.addView(scroller, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        rewardContent.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        pointsOverlay = layer
        rewardHost.addView(layer, FrameLayout.LayoutParams(-1, -1))
        layer.alpha = 0f
        layer.animate().alpha(1f).setDuration(180).start()
        scroller.translationY = dp(270).toFloat()
        scroller.animate().translationY(0f).setDuration(270)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun hidePointsSheet() {
        val layer = pointsOverlay ?: return
        pointsOverlay = null
        rewardContent.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        layer.animate().alpha(0f).setDuration(160).withEndAction { rewardHost.removeView(layer) }.start()
    }

    private fun showRewardzInfoSheet() {
        app.showBottomSheet("About Ncell Rewardz") { _ ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 22f))
                addView(
                    Ui.tv(
                        ctx,
                        "Earn Ncell Points every time you buy packs, make calls, or use data. Redeem your points for free Data, Voice, and SMS packs and unlock higher tiers (Silver, Gold, Platinum).",
                        14.5f,
                        Theme.TEXT_SECONDARY,
                    ).apply { setLineSpacing(Theme.dpF(ctx, 3f), 1f) },
                )
            }
        }
    }

    private fun confirmRedeem(session: LoyaltyTokens, offer: JSONObject, name: String, pts: String) {
        app.showDialog(
            title = "Redeem Rewardz Offer",
            message = "Redeem \"$name\" for $pts points?",
            negativeLabel = "NO",
            positiveLabel = "YES",
        ) {
            launchWithLoader(
                work = { LoyaltyApi.redeem(session, offer) },
                onSuccess = {
                    app.showDialog("Redeemed!", "$name has been redeemed.", positiveLabel = "OK")
                    loadAllRewardzData()
                },
                onError = { err -> app.showDialog("Redemption Failed", err.message ?: "Unable to redeem", positiveLabel = "OK") },
            )
        }
    }

    private fun extractArray(resp: JSONObject?, vararg keys: String): List<JSONObject> {
        if (resp == null) return emptyList()
        var arr: JSONArray? = null
        for (k in keys) {
            arr = resp.optJSONArray(k) ?: resp.optJSONObject("data")?.optJSONArray(k)
            if (arr != null) break
        }
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun formatSpend(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format(Locale.US, "%.1f", v)

    /** Fallback locked catalogue shown when API gates redemption products below 250 pts (matches rz_home_clean.png). */
    private fun defaultLockedCatalog(): List<JSONObject> = listOf(
        JSONObject().put("offerName", "25 mins on-net").put("validity", "Valid for 1 day").put("points", "3800"),
        JSONObject().put("offerName", "1GB").put("validity", "Valid for 1 day").put("points", "2800"),
        JSONObject().put("offerName", "50 SMS on-net").put("validity", "Valid for 1 day").put("points", "1500"),
        JSONObject().put("offerName", "2GB Data").put("validity", "Valid for 3 days").put("points", "4800"),
    )
}
