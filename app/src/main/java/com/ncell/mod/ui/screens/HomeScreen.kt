package com.ncell.mod.ui.screens

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.LoyaltyApi
import com.ncell.mod.core.NcellFormat
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.AppUpdater
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconDrawables
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SyncStrip
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONObject
import java.util.Locale

/** Account and Quick Access dashboard. */
class HomeScreen(app: AppNavigator) : Screen(app) {

    private lateinit var greetingTv: TextView
    private lateinit var nameTv: TextView
    private lateinit var balanceTv: TextView
    private lateinit var expiryTv: TextView
    private lateinit var statusBadge: TextView
    private lateinit var paidBadge: TextView
    private lateinit var tierTv: TextView
    private lateinit var swipeRefresh: SwipeRefreshView
    private lateinit var syncStrip: SyncStrip
    private lateinit var syncBadge: LinearLayout
    private lateinit var syncDot: View
    private lateinit var syncLabel: TextView
    private var dotPulse: android.animation.ObjectAnimator? = null
    private lateinit var quickAccess: LinearLayout
    private lateinit var accountCard: LinearLayout
    private lateinit var updateBannerSlot: FrameLayout
    private lateinit var packsPanel: LinearLayout
    private lateinit var freePackSlot: FrameLayout
    private lateinit var shakeWin: ShakeWinController
    private var freePack: JSONObject? = null
    private var freePackClaimedToday = false
    private var freePackClaiming = false
    private var freePackCatalogLoading = false
    private var freePackError: String? = null
    private var lastFreePackCheckMs = 0L
    private var refreshing = false
    private var cacheLoaded = false
    private var updateCheckedThisSession = false
    private val refreshAfterDraw = Runnable {
        refreshAll()
        checkForAppUpdate()
    }
    private var lastRefreshStartedAtMs = 0L

    private var lastBalance: JSONObject? = null
    private var lastProfile: JSONObject? = null
    private var lastLoyaltyCard: JSONObject? = null

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(0xFFFAFAFA.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Seamless White Top Header (exact compact density matching 04_home_top.png / 06_my_packs_expanded.png)
        val header = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 7f), Theme.dp(ctx, 16f), Theme.dp(ctx, 8f))
        }
        val topRow = Ui.brandRow(app, home = true)
        topRow.setPadding(0, 0, 0, 0)
        header.addView(topRow)
        header.addView(Ui.spacer(ctx, 6f))

        val subRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            greetingTv = Ui.tv(ctx, "Hi!", 18f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            addView(greetingTv)
            syncDot = View(ctx).apply {
                val sz = Theme.dp(ctx, 6.5f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 5.5f) }
                background = Theme.circle(ctx, Theme.PURPLE)
            }
            syncLabel = Ui.tv(ctx, "", 11.5f, Theme.PURPLE, weight = FontWeight.MEDIUM, maxLines = 1)
            syncBadge = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                visibility = View.INVISIBLE
                setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 4f), Theme.dp(ctx, 9.5f), Theme.dp(ctx, 4f))
                background = Theme.ripple(Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 12f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener { refreshAll(fromSwipe = false, force = true) }
                addView(syncDot)
                addView(syncLabel)
            }
            addView(syncBadge)
        }
        header.addView(subRow)
        root.addView(header)
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        val bodyContainer = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 15f), Theme.dp(ctx, 16f), Theme.dp(ctx, 36f))
        }

        bodyContainer.addView(buildAccountCard())
        updateBannerSlot = FrameLayout(ctx).apply { visibility = View.GONE }
        bodyContainer.addView(updateBannerSlot, LinearLayout.LayoutParams(-1, -2))
        quickAccess = buildQuickAccessSection()
        bodyContainer.addView(quickAccess, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Theme.dp(ctx, 16f)
        })
        // Daily free 100MB pack, pinned above Shake & Win so it is visible
        // and claimable on one screen. Hidden until a pack is matched.
        freePackSlot = FrameLayout(ctx).apply { visibility = View.GONE }
        bodyContainer.addView(freePackSlot, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Theme.dp(ctx, 12f)
        })
        shakeWin = ShakeWinController(this, app) { refreshAll(force = true) }
        bodyContainer.addView(buildShakeWinBanner(), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Theme.dp(ctx, 12f)
        })
        scroll.addView(bodyContainer)
        swipeRefresh = SwipeRefreshView(ctx, scroll) {
            refreshAll(fromSwipe = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(swipeRefresh)
        // Instant frame-1 render from local cache (zero wait on Keystore vault decryption)
        loadCachedAndRender()
        cacheLoaded = true
        return root
    }

    override fun onAppear() {
        if (!cacheLoaded) {
            loadCachedAndRender()
            cacheLoaded = true
        }
        // Startup posts to a detached root. Android drains its queue after attachment,
        // letting the first traversal finish before starting the three live requests.
        swipeRefresh.removeCallbacks(refreshAfterDraw)
        swipeRefresh.post(refreshAfterDraw)
    }

    override fun onDisappear() {
        swipeRefresh.removeCallbacks(refreshAfterDraw)
        dotPulse?.cancel()
        if (::shakeWin.isInitialized) shakeWin.stop()
    }

    override fun onDestroy() {
        onDisappear()
        dotPulse = null
        super.onDestroy()
    }

    private fun setSyncState(mode: Int, msisdn: String? = null) {
        // mode: 0=syncing, 1=live, 2=cached/error
        dotPulse?.cancel()
        syncDot.alpha = 1f
        syncBadge.visibility = View.VISIBLE
        when (mode) {
            0 -> {
                syncStrip.setSyncing(true)
                syncBadge.background = Theme.ripple(Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 12f))
                syncDot.background = Theme.circle(ctx, Theme.PURPLE)
                syncLabel.setTextColor(Theme.PURPLE)
                syncLabel.text = "Updating…"
                dotPulse = android.animation.ObjectAnimator.ofFloat(syncDot, View.ALPHA, 1f, 0.25f).apply {
                    duration = 650L
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    start()
                }
            }
            1 -> {
                syncStrip.setSyncing(false)
                syncBadge.background = Theme.ripple(Theme.roundRect(ctx, 0xFFECF8F0.toInt(), 12f))
                syncDot.background = Theme.circle(ctx, 0xFF28A745.toInt())
                syncLabel.setTextColor(0xFF1E7E46.toInt())
                syncLabel.text = "Live"
            }
            else -> {
                syncStrip.setSyncing(false)
                syncBadge.background = Theme.ripple(Theme.roundRect(ctx, 0xFFFFF3E6.toInt(), 12f))
                syncDot.background = Theme.circle(ctx, 0xFFD97706.toInt())
                syncLabel.setTextColor(0xFFB45309.toInt())
                val age = msisdn?.let { formatCacheAge(app.store.cacheTimestamp(it, "balance")) }.orEmpty()
                syncLabel.text = if (age.isNotEmpty()) "Cached $age · Retry" else "Offline · Retry"
            }
        }
    }

    private fun formatCacheAge(tsMs: Long): String {
        if (tsMs <= 0L) return ""
        val mins = ((System.currentTimeMillis() - tsMs).coerceAtLeast(0L)) / 60_000L
        return when {
            mins < 1L -> ""
            mins < 60L -> "${mins}m ago"
            mins < 24L * 60L -> "${mins / 60L}h ago"
            else -> "${mins / (24L * 60L)}d ago"
        }
    }

    private fun TextView.mark(type: IconType, color: Int, size: Float, gap: Float, end: Boolean = false) {
        val px = Theme.dp(ctx, size)
        val icon = IconDrawables.get(ctx, type, color)
        icon?.setBounds(0, 0, px, px)
        compoundDrawablePadding = Theme.dp(ctx, gap)
        if (end) setCompoundDrawablesRelative(null, null, icon, null)
        else setCompoundDrawablesRelative(icon, null, null, null)
    }

    private fun buildAccountCard(): View {
        accountCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 20f, borderColor = 0xFFEDE2F4.toInt(), padDp = 12f, elevationDp = 0f)
        val card = accountCard

        // Row 1: Name + Pencil + MSISDN | Wallet + Rs. Balance + Expiry
        val row1 = Ui.hBox(ctx, Gravity.TOP).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val leftCol = Ui.vBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            nameTv = Ui.tv(ctx, "Subscriber", 16.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                mark(IconType.PENCIL, Theme.TEXT_SECONDARY, 20f, 8f, end = true)
                setOnClickListener {
                    val cur = nameTv.text.toString().takeIf { it != "Subscriber" }.orEmpty()
                    app.openEditAccountNameSheet(cur) { updated ->
                        nameTv.text = updated
                        greetingTv.text = "Hi, ${updated.substringBefore(' ')}!"
                    }
                }
            }
            val numberTv = Ui.tv(ctx, app.store.activeMsisdnHint().orEmpty(), 14.1f, Theme.TEXT_SECONDARY)
            addView(nameTv, LinearLayout.LayoutParams(-2, -2))
            addView(Ui.spacer(ctx, 5f))
            addView(numberTv)
        }
        val rightCol = Ui.vBox(ctx).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            balanceTv = Ui.tv(ctx, "Rs. --", 17f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                mark(IconType.WALLET, Theme.TEXT_SECONDARY, 19f, 6f)
            }
            addView(balanceTv, LinearLayout.LayoutParams(-2, -2))
            addView(Ui.spacer(ctx, 5f))
            expiryTv = Ui.tv(ctx, "", 13.5f, Theme.TEXT_SECONDARY).apply {
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            addView(expiryTv)
        }
        row1.addView(leftCol)
        row1.addView(rightCol)
        card.addView(row1)
        card.addView(Ui.spacer(ctx, 11.5f))

        // Row 2: Active + Prepaid pills | BRONZE gradient pill
        val row2 = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            statusBadge = Ui.badge(ctx, "Active", Theme.GREEN_BG, Theme.GREEN_BORDER, Theme.GREEN_TEXT)
            paidBadge = Ui.badge(ctx, "Prepaid", Theme.CREAM_BG, Theme.CREAM_BORDER, Theme.CREAM_TEXT)
            addView(statusBadge)
            addView(Ui.spacer(ctx, wDp = 6f))
            addView(paidBadge)
            addView(Ui.weightSpacer(ctx))

            tierTv = Ui.tv(ctx, "", 12f, Theme.WHITE, weight = FontWeight.MEDIUM).apply {
                visibility = View.GONE
                mark(IconType.TIER_EMBLEM, 0xFF7D450F.toInt(), 15f, 6f)
                letterSpacing = 0.04f
                setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 4.5f), Theme.dp(ctx, 13f), Theme.dp(ctx, 4.5f))
                Ui.attachPressScale(this)
                setOnClickListener { app.push(RewardzScreen(app)) }
            }
            addView(tierTv)
        }
        card.addView(row2)
        card.addView(Ui.spacer(ctx, 16f))

        // Always-visible redesigned Active Packs panel
        packsPanel = Ui.vBox(ctx).apply {
            background = Theme.ripple(Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 14f, 0xFFECE3F5.toInt(), 1f))
            val hp = Theme.dp(ctx, 13f)
            val vp = Theme.dp(ctx, 11f)
            setPadding(hp, vp, hp, vp)
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener {
                val bal = lastBalance
                if (bal != null && collectActivePacks(bal).isNotEmpty()) {
                    showActivePacksSheet(bal)
                } else {
                    app.openMainTab(MainTab.PACKS)
                }
            }
        }
        renderEmptyPacksPlaceholder()
        card.addView(packsPanel)

        return card
    }

    private data class ActivePackItem(
        val kind: String,
        val name: String,
        val remainingText: String,
        val initialText: String,
        val progress: Float?,
        val expRaw: String,
        val shortExp: String,
        val urgent: Boolean,
    )

    private fun renderEmptyPacksPlaceholder() {
        packsPanel.removeAllViews()
        packsPanel.minimumHeight = Theme.dp(ctx, 82f)
        packsPanel.gravity = Gravity.CENTER_VERTICAL
        packsPanel.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(Ui.tv(ctx, "Active Packs", 13.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Ui.tv(ctx, "Updating…", 12.5f, Theme.TEXT_MUTED))
        })
    }

    private fun buildQuickAccessSection(): LinearLayout {
        val sec = Ui.vBox(ctx)
        sec.addView(Ui.tv(ctx, "Quick Access", 17f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
        sec.addView(Ui.spacer(ctx, 12f))

        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.DIVIDER, padDp = 6f, elevationDp = 2f)
        card.setPadding(Theme.dp(ctx, 6f), Theme.dp(ctx, 12f), Theme.dp(ctx, 6f), Theme.dp(ctx, 12f))
        class QaItem(val icon: IconType, val label: String, val glyph: QuickGlyph? = null, val onClick: () -> Unit)
        // Zero redundancy with Bottom Bar (Home, Packs, Recharge, Play&Win, Help):
        // every major non-tab feature is 1 tap away from Home.
        val row1Items = listOf(
            QaItem(IconType.QUICK_SIM, "Ncell\nServices") { app.push(ServicesScreen(app)) },
            QaItem(IconType.BUBBLE, "Free SMS") { app.push(FreeSmsScreen(app)) },
            QaItem(IconType.TRANSFER, "Transfer &\nRequest", QuickGlyph.BALANCE) { app.push(TransferScreen(app)) },
            QaItem(IconType.LOAN, "Take\nSaapati", QuickGlyph.SAAPATI) { app.push(SaapatiScreen(app)) },
        )
        val row2Items = listOf(
            QaItem(IconType.GIFT_COLOR, "Gift a Pack") { app.push(GiftScreen(app)) },
            QaItem(IconType.CROWN, "Ncell\nRewardz", QuickGlyph.REWARDS) { app.push(RewardzScreen(app)) },
            QaItem(IconType.HISTORY, "Usage &\nHistory") { app.push(UsageHistoryScreen(app, initialTab = 0)) },
            QaItem(IconType.PLANE, "Roaming") { app.push(RoamingScreen(app)) },
        )

        fun makeRow(items: List<QaItem>): LinearLayout = object : LinearLayout(ctx) {
            override fun hasOverlappingRendering(): Boolean = false
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            for (item in items) {
                val cell = Ui.vBox(ctx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    background = Theme.ripple(Theme.roundRect(ctx, Color.TRANSPARENT, 12f))
                    setPadding(Theme.dp(ctx, 4f), Theme.dp(ctx, 10f), Theme.dp(ctx, 4f), Theme.dp(ctx, 10f))
                    isClickable = true
                    Ui.attachPressScale(this)
                    setOnClickListener { item.onClick() }
                    val badgeSz = Theme.dp(ctx, 44f)
                    val iconSz = Theme.dp(ctx, 22f)
                    val badge = FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                        background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 13f)
                        val glyph = item.glyph
                        val innerView: View = if (glyph != null) {
                            QuickGlyphView(ctx, glyph)
                        } else {
                            Ui.iconView(ctx, item.icon, Theme.PURPLE, 22f, 1.6f)
                        }
                        addView(innerView, FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                    }
                    addView(badge)
                    addView(Ui.spacer(ctx, 7f))
                    addView(
                        Ui.tv(ctx, item.label, 11.8f, 0xFF1E2531.toInt(), weight = FontWeight.MEDIUM).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            setLineSpacing(Theme.dpF(ctx, 1f), 1f)
                            maxLines = 2
                        },
                    )
                }
                addView(cell)
            }
        }

        card.addView(makeRow(row1Items))
        card.addView(Ui.spacer(ctx, 5f))
        card.addView(makeRow(row2Items))
        sec.addView(card)
        return sec
    }

    private fun buildShakeWinBanner(): View =
        Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, 0xFFEDE2F4.toInt(), 1f))
            elevation = Theme.dpF(ctx, 1f)
            val hp = Theme.dp(ctx, 14f)
            val vp = Theme.dp(ctx, 12f)
            setPadding(hp, vp, hp, vp)
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { shakeWin.openSheet() }

            val badgeSz = Theme.dp(ctx, 40f)
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                    background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 12f)
                    val isz = Theme.dp(ctx, 22f)
                    addView(
                        ShakeWinController.createIconView(ctx, Theme.PURPLE),
                        FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                    )
                },
            )
            addView(Ui.spacer(ctx, wDp = 12f))
            addView(
                Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, "Shake & Win", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                    addView(Ui.spacer(ctx, 2f))
                    addView(Ui.tv(ctx, "Tap to unlock surprise offers", 12f, Theme.TEXT_SECONDARY, maxLines = 1))
                },
            )
            addView(Ui.spacer(ctx, wDp = 8f))
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.PURPLE, 16f, 1.8f))
        }

    /**
     * Finds the daily Rs. 0 / 100MB pack (see PacksScreen.findFreeDailyDataPack)
     * from the cached catalog first, refreshing the catalog in the background
     * only when it is stale. Never blocks the Home refresh or its sync state.
     */
    private fun refreshFreePack() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        if (freePackCatalogLoading || freePackClaiming) return
        val now = android.os.SystemClock.elapsedRealtime()
        val recheckAfterMs = if (freePack != null) 30 * 60_000L else 5 * 60_000L
        if (lastFreePackCheckMs != 0L && now - lastFreePackCheckMs < recheckAfterMs) {
            renderFreePack()
            return
        }
        lastFreePackCheckMs = now
        freePackCatalogLoading = true
        launch(
            work = {
                val today = NepalTime.dateBounds(1).endDate
                val claimed = app.store.readCache(msisdn, "free_daily_pack")
                    ?.optString("date") == today
                val cached = app.store.readCache(msisdn, "plans_all")
                val cachedPack = cached?.let { PacksScreen.findFreeDailyDataPack(it) }
                val ageMs = System.currentTimeMillis() -
                    app.store.cacheTimestamp(msisdn, "plans_all")
                val freshEnough = cached != null &&
                    ageMs in 0..(if (cachedPack != null) 6 * 60 * 60_000L else 30 * 60_000L)
                if (freshEnough) {
                    cachedPack to claimed
                } else {
                    try {
                        val plans = app.auth.authenticated { AccountApi.fetchAllPlans(it) }
                        app.store.writeEncodedCache(msisdn, "plans_all", plans.toString())
                        PacksScreen.findFreeDailyDataPack(plans) to claimed
                    } catch (t: Throwable) {
                        // Keep showing the cached pack offline; only surface
                        // the failure when there is nothing cached to show.
                        if (cachedPack != null || claimed) cachedPack to claimed else throw t
                    }
                }
            },
            onSuccess = { (pack, claimed) ->
                freePackCatalogLoading = false
                if (msisdn != app.store.activeMsisdnHint()) return@launch
                freePack = pack
                freePackClaimedToday = claimed
                renderFreePack()
            },
            onError = {
                freePackCatalogLoading = false
                renderFreePack()
            },
        )
    }

    private fun renderFreePack() {
        if (!::freePackSlot.isInitialized) return
        val pack = freePack
        if (pack == null && !freePackClaimedToday) {
            freePackSlot.visibility = View.GONE
            freePackSlot.removeAllViews()
            return
        }
        val title = pack?.let { PacksScreen.cleanPackTitle(it) } ?: "Daily free 100MB"
        val subtitle = when {
            freePackClaimedToday -> "Claimed today · back tomorrow"
            freePackError != null -> freePackError.orEmpty()
            else -> "Rs. 0 · 100 MB data · valid 1 day"
        }
        val buttonLabel = when {
            freePackClaiming -> "Claiming…"
            freePackClaimedToday -> "Claimed"
            freePackError != null -> "Retry"
            else -> "Claim"
        }
        freePackSlot.removeAllViews()
        freePackSlot.addView(
            Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, 0xFFEDE2F4.toInt(), 1f))
                elevation = Theme.dpF(ctx, 1f)
                val hp = Theme.dp(ctx, 14f)
                val vp = Theme.dp(ctx, 12f)
                setPadding(hp, vp, hp, vp)
                isClickable = pack != null
                if (pack != null) {
                    Ui.attachPressScale(this)
                    setOnClickListener { PacksScreen.showPackDetailSheet(app, pack) }
                }
                val badgeSz = Theme.dp(ctx, 40f)
                addView(
                    FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                        background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 12f)
                        val isz = Theme.dp(ctx, 22f)
                        addView(
                            Ui.iconView(ctx, IconType.GIFT_COLOR, Theme.PURPLE, 22f, 1.6f),
                            FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                        )
                    },
                )
                addView(Ui.spacer(ctx, wDp = 12f))
                addView(
                    Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(Ui.tv(ctx, title, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                        addView(Ui.spacer(ctx, 2f))
                        addView(Ui.tv(ctx, subtitle, 12f, Theme.TEXT_SECONDARY, maxLines = 2))
                    },
                )
                addView(Ui.spacer(ctx, wDp = 8f))
                addView(
                    Ui.primaryButton(ctx, buttonLabel, Theme.PURPLE, radiusDp = 10f, heightDp = 36f) {
                        claimFreePack()
                    }.apply {
                        textSize = 13.5f
                        setPadding(Theme.dp(ctx, 16f), 0, Theme.dp(ctx, 16f), 0)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Theme.dp(ctx, 36f),
                        )
                        minimumWidth = Theme.dp(ctx, 76f)
                        isEnabled = !freePackClaiming && !freePackClaimedToday
                        alpha = if (isEnabled) 1f else 0.65f
                    },
                )
            },
            FrameLayout.LayoutParams(-1, -2),
        )
        freePackSlot.visibility = View.VISIBLE
    }

    private fun claimFreePack() {
        val pack = freePack ?: return
        val msisdn = app.store.activeMsisdnHint() ?: return
        if (freePackClaiming || freePackClaimedToday) return
        // Re-verify at tap time: never subscribe to anything that is not
        // still an explicit Rs. 0, 1-day, 100MB pack.
        if (!PacksScreen.isFreeDailyDataPack(pack)) {
            freePackError = "This pack changed. Open Packs to check it first."
            renderFreePack()
            return
        }
        freePackClaiming = true
        freePackError = null
        renderFreePack()
        launch(
            work = { app.auth.authenticated { AccountApi.subscribe(it, pack) } },
            onSuccess = {
                freePackClaiming = false
                if (msisdn != app.store.activeMsisdnHint()) return@launch
                freePackClaimedToday = true
                app.store.writeCache(
                    msisdn,
                    "free_daily_pack",
                    JSONObject()
                        .put("date", NepalTime.dateBounds(1).endDate)
                        .put(
                            "code",
                            pack.optJSONObject("techInfo")?.optString("subscriptionCode").orEmpty(),
                        ),
                )
                renderFreePack()
                Ui.toast(ctx, "Free 100MB pack claimed")
                refreshAll(force = true)
            },
            onError = { err ->
                freePackClaiming = false
                freePackError = err.message ?: "Could not claim this pack"
                renderFreePack()
                Ui.toast(ctx, freePackError.orEmpty())
            },
        )
    }

    private fun loadCachedAndRender() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        // Read the encrypted cache immediately for zero-flash frame-1 startup.
        if (lastBalance == null) {
            app.store.readCache(msisdn, "balance")?.let {
                lastBalance = it
                renderBalance()
                setSyncState(0, msisdn)
            }
        }
        if (lastProfile == null) {
            app.store.readCache(msisdn, "profile")?.let {
                lastProfile = it
                renderProfile()
            }
        }
        if (lastLoyaltyCard == null) {
            app.store.readCache(msisdn, "loyalty_card")?.let {
                lastLoyaltyCard = it
                renderTier()
            }
        }
        refreshFreePack()
    }

    private fun refreshAll(fromSwipe: Boolean = false, force: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val now = android.os.SystemClock.elapsedRealtime()
        if (msisdn == null || refreshing ||
            (!fromSwipe && !force && lastRefreshStartedAtMs != 0L && now - lastRefreshStartedAtMs < 15_000L)) {
            if (fromSwipe) swipeRefresh.finishRefresh()
            return
        }
        refreshing = true
        lastRefreshStartedAtMs = now
        setSyncState(0, msisdn)
        refreshFreePack()
        var pending = 3
        var balanceFailed = false
        fun markOneDone() {
            if (--pending == 0) {
                refreshing = false
                if (fromSwipe) swipeRefresh.finishRefresh()
                setSyncState(if (balanceFailed) 2 else 1, msisdn)
            }
        }
        launch(
            work = {
                val value = app.auth.authenticated { AccountApi.balance(it) }
                value to value.toString()
            },
            onSuccess = { (bal, encoded) ->
                lastBalance = bal
                app.store.writeEncodedCache(msisdn, "balance", encoded)
                renderBalance()
                markOneDone()
            },
            onError = { err ->
                balanceFailed = true
                if (fromSwipe || force) Ui.toast(ctx, err.message ?: "Refresh failed")
                markOneDone()
            },
        )
        launch(
            work = {
                val value = app.auth.authenticated { AccountApi.profile(it) }
                value to value.toString()
            },
            onSuccess = { (prof, encoded) ->
                lastProfile = prof
                app.store.writeEncodedCache(msisdn, "profile", encoded)
                val sub = prof.optJSONObject("subscriberDetail")
                val first = sub.str("firstName")
                val last = sub.str("lastName")
                val full = "$first $last".trim()
                val mode = prof.optJSONObject("paymentDetail").str("paidMode")
                if (full.isNotEmpty() || mode.isNotEmpty()) {
                    app.store.updateMeta(msisdn, full, mode.replaceFirstChar { it.uppercase() })
                }
                app.store.syncLinkedAccounts(msisdn, mode, prof.optJSONArray("supplementaryNumberList"))
                renderProfile()
                markOneDone()
            },
            onError = {
                markOneDone()
            },
        )
        launch(
            work = {
                val value = app.auth.authenticated { LoyaltyApi.cardDetails(it) }
                value to (value?.toString() ?: "{\"enrolled\":false}")
            },
            onSuccess = { (card, encoded) ->
                lastLoyaltyCard = card
                app.store.writeEncodedCache(msisdn, "loyalty_card", encoded)
                renderTier()
                markOneDone()
            },
            onError = {
                renderTier()
                markOneDone()
            },
        )
    }

    private fun renderProfile() {
        val prof = lastProfile
        if (prof != null) {
            val sub = prof.optJSONObject("subscriberDetail")
            val first = sub.str("firstName")
            if (first.isNotEmpty()) {
                greetingTv.text = "Hi, $first!"
                nameTv.text = first
            }
            val mode = prof.optJSONObject("paymentDetail").str("paidMode")
            if (mode.isNotEmpty()) paidBadge.text = mode.replaceFirstChar { it.uppercase() }
            val status = prof.str("status")
            if (status.isNotEmpty()) statusBadge.text = NcellFormat.subscriberStatus(status)
        }

    }

    private fun renderBalance() {
        val bal = lastBalance ?: return
        val credit = bal.optJSONObject("creditBalanceDetail")
        val amountVal = credit?.opt("balance")?.toString()?.toDoubleOrNull()
        balanceTv.text = if (amountVal != null) {
            String.format(Locale.US, "Rs. %.2f", amountVal)
        } else {
            "Rs. ${credit.str("balance").ifEmpty { "--" }}"
        }
        val expFriendly = NepalTime.formatFriendlyDate(credit.str("expiryDate"))
        expiryTv.text = if (expFriendly.isNotEmpty()) "Expires $expFriendly" else ""
        renderActivePacksPanel(bal)
    }

    private fun checkForAppUpdate() {
        if (updateCheckedThisSession) return
        updateCheckedThisSession = true
        AppUpdater.check(ctx, force = false) { res ->
            if (!::updateBannerSlot.isInitialized) return@check
            if (res is AppUpdater.CheckResult.UpdateAvailable && !AppUpdater.isDismissed(ctx, res.release.tag)) {
                showUpdateBanner(res.release)
            }
        }
    }

    private fun showUpdateBanner(info: AppUpdater.ReleaseInfo) {
        updateBannerSlot.removeAllViews()
        val card = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.ripple(Theme.roundRect(ctx, 0xFFFAF6FE.toInt(), 14f, 0xFFDCC7F5.toInt(), 1f))
            val hp = Theme.dp(ctx, 12f)
            val vp = Theme.dp(ctx, 10f)
            setPadding(hp, vp, Theme.dp(ctx, 8f), vp)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = Theme.dp(ctx, 12f)
            }
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener {
                AppUpdater.showUpdateSheet(app, info) {
                    updateBannerSlot.visibility = View.GONE
                }
            }

            val badgeSz = Theme.dp(ctx, 36f)
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
                    background = Theme.roundRect(ctx, Theme.LAVENDER_BG, 10f)
                    val isz = Theme.dp(ctx, 18f)
                    addView(
                        AppUpdater.createIconView(ctx, Theme.PURPLE),
                        FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                    )
                },
            )
            addView(Ui.spacer(ctx, wDp = 10f))
            addView(
                Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(
                        Ui.tv(
                            ctx,
                            "Update ${info.displayVersion} available",
                            13.8f,
                            Theme.TEXT_PRIMARY,
                            weight = FontWeight.SEMIBOLD,
                            maxLines = 1,
                        ),
                    )
                    addView(Ui.spacer(ctx, 1.5f))
                    val sub = if (info.formattedSize.isNotEmpty()) "${info.formattedSize} · Tap to view changes"
                    else "Tap to view changes"
                    addView(Ui.tv(ctx, sub, 11.8f, Theme.TEXT_SECONDARY, maxLines = 1))
                },
            )
            addView(Ui.spacer(ctx, wDp = 8f))
            addView(
                Ui.tv(ctx, "Update", 12f, Theme.WHITE, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                    background = Theme.roundRect(ctx, Theme.PURPLE, 10f)
                    setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 5.5f), Theme.dp(ctx, 11f), Theme.dp(ctx, 5.5f))
                },
            )
            val closeSz = Theme.dp(ctx, 30f)
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(closeSz, closeSz).apply {
                        marginStart = Theme.dp(ctx, 4f)
                    }
                    background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
                    isClickable = true
                    setOnClickListener {
                        AppUpdater.dismissTag(ctx, info.tag)
                        updateBannerSlot.visibility = View.GONE
                    }
                    val csz = Theme.dp(ctx, 14f)
                    addView(
                        Ui.iconView(ctx, IconType.CLOSE, Theme.TEXT_MUTED, 14f),
                        FrameLayout.LayoutParams(csz, csz, Gravity.CENTER),
                    )
                },
            )
        }
        updateBannerSlot.addView(card)
        updateBannerSlot.visibility = View.VISIBLE
        card.alpha = 0f
        card.translationY = -Theme.dpF(ctx, 6f)
        card.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(com.ncell.mod.ui.Anim.appleEase).start()
    }

    private fun renderTier() {
        val card = lastLoyaltyCard
        val rawTier = card?.firstStr("loyalty", "loyaltyTier", "tierName", "tier").orEmpty()
        if (!LoyaltyApi.isValidTier(rawTier)) {
            tierTv.visibility = View.GONE
            tierTv.tag = null
            return
        }
        tierTv.visibility = View.VISIBLE
        val label = rawTier.uppercase(Locale.US)
        val startHex = card?.str("pillGradientStart").orEmpty()
        val endHex = card?.str("pillGradientEnd").orEmpty()
        val style = Triple(label, startHex, endHex)
        if (tierTv.tag == style) return
        tierTv.tag = style
        tierTv.text = label
        val bg = try {
            if (startHex.startsWith("#") && endHex.startsWith("#")) {
                Theme.gradientRect(
                    ctx,
                    Color.parseColor(startHex),
                    Color.parseColor(endHex),
                    20f,
                    GradientDrawable.Orientation.LEFT_RIGHT,
                )
            } else Theme.tierGradient(ctx, rawTier)
        } catch (_: Throwable) {
            Theme.tierGradient(ctx, rawTier)
        }
        tierTv.background = Theme.ripple(bg, 0x33FFFFFF)
    }

    private fun formatNum(value: Double): String {
        val rounded = kotlin.math.round(value * 100.0) / 100.0
        return when {
            rounded == rounded.toLong().toDouble() -> rounded.toLong().toString()
            kotlin.math.round(rounded * 10.0) / 10.0 == rounded -> String.format(Locale.US, "%.1f", rounded)
            else -> String.format(Locale.US, "%.2f", rounded)
        }
    }

    private fun formatShortExpiry(raw: String?): Pair<String, Boolean> {
        val parsed = NepalTime.parseDate(raw) ?: return "" to false
        val diffMs = parsed.time - System.currentTimeMillis()
        if (diffMs <= 0L) return "Expired" to true
        val totalMins = diffMs / (60L * 1000L)
        val days = totalMins / (24L * 60L)
        val hours = (totalMins % (24L * 60L)) / 60L
        val mins = totalMins % 60L
        val label = when {
            days > 0L -> if (hours > 0L) "${days}d ${hours}h left" else "${days}d left"
            hours > 0L -> if (mins > 0L) "${hours}h ${mins}m left" else "${hours}h left"
            else -> "${mins.coerceAtLeast(1L)}m left"
        }
        return label to (days == 0L)
    }

    private fun collectActivePacks(bal: JSONObject): List<ActivePackItem> {
        val out = ArrayList<ActivePackItem>()
        val defs = arrayOf(
            Triple("Data", "dataBalanceList", "MB" to "aggregateDataBalance"),
            Triple("Voice", "voiceBalanceList", "mins" to "aggregateVoiceBalance"),
            Triple("SMS", "smsBalanceList", "SMS" to "aggregateSmsBalance"),
            Triple("Bonus", "bonusBalanceList", "" to ""),
        )
        for ((kind, listKey, meta) in defs) {
            val (fallbackUnit, aggKey) = meta
            val arr = bal.optJSONArray(listKey) ?: continue
            val agg = if (aggKey.isNotEmpty()) bal.optJSONObject(aggKey) else null
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val unlimited = p.optBoolean("hasUnlimitedResource", false) ||
                    (arr.length() == 1 && agg?.optBoolean("hasUnlimitedResource", false) == true)
                val balNum = p.opt("balance")?.toString()?.trim()?.toDoubleOrNull()
                    ?: p.opt("freeSms")?.toString()?.trim()?.toDoubleOrNull()
                    ?: if (arr.length() == 1) agg?.opt("balance")?.toString()?.trim()?.toDoubleOrNull() else null
                if (!unlimited && (balNum == null || balNum <= 0.0)) continue
                val initNum = p.opt("initialAmount")?.toString()?.trim()?.toDoubleOrNull()
                    ?: if (arr.length() == 1) agg?.opt("initialAmount")?.toString()?.trim()?.toDoubleOrNull() else null
                val rawUnit = p.firstStr("uom", "smsUom")
                    .ifEmpty { if (arr.length() == 1) agg?.str("uom").orEmpty() else "" }
                val unit = NcellFormat.normalizeUom(rawUnit).ifEmpty { fallbackUnit }
                val remText = if (unlimited) "Unlimited" else {
                    val v = formatNum(balNum ?: 0.0)
                    if (unit.isEmpty()) v else "$v $unit"
                }
                val initText = if (!unlimited && initNum != null && initNum >= (balNum ?: 0.0) && initNum > 0.0) {
                    val v = formatNum(initNum)
                    if (unit.isEmpty()) v else "$v $unit"
                } else ""
                val prog = when {
                    unlimited -> 1f
                    initNum != null && balNum != null && initNum >= balNum && initNum > 0.0 ->
                        (balNum / initNum).toFloat().coerceIn(0.04f, 1f)
                    else -> null
                }
                val expRaw = p.firstStr("expDate", "expiryDate")
                val (shortExp, urgent) = formatShortExpiry(expRaw)
                val name = p.firstStr("accName", "ncellName").ifEmpty { "$kind Pack" }
                out.add(ActivePackItem(kind, name, remText, initText, prog, expRaw, shortExp, urgent))
            }
        }
        return out
    }

    private fun packStyle(kind: String): Triple<IconType, Int, Int> = when (kind) {
        "Voice" -> Triple(IconType.PHONE, 0xFF00838F.toInt(), 0xFFE3F4F5.toInt())
        "SMS" -> Triple(IconType.SMS, 0xFFD81B60.toInt(), 0xFFFCE6EE.toInt())
        "Bonus" -> Triple(IconType.GIFT, 0xFFE67E22.toInt(), 0xFFFFF4E5.toInt())
        else -> Triple(IconType.DATA, Theme.PURPLE, 0xFFEEE3FA.toInt())
    }

    private fun renderActivePacksPanel(bal: JSONObject) {
        packsPanel.removeAllViews()
        packsPanel.minimumHeight = 0
        packsPanel.gravity = Gravity.TOP
        val activePacks = collectActivePacks(bal)

        if (activePacks.isEmpty()) {
            packsPanel.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                addView(Ui.tv(ctx, "No active packs", 14f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(Ui.tv(ctx, "Buy Pack", 13f, Theme.PURPLE, weight = FontWeight.SEMIBOLD).apply {
                    background = Theme.ripple(Theme.roundRect(ctx, 0xFFEDE2F8.toInt(), 18f))
                    setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 6f), Theme.dp(ctx, 14f), Theme.dp(ctx, 6f))
                    isClickable = true
                    Ui.attachPressScale(this)
                    setOnClickListener { app.openMainTab(MainTab.PACKS) }
                })
            })
            return
        }

        // Clean header: "Active Packs [3]" | "Details >"
        val hdr = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(Ui.tv(ctx, "Active Packs", 13f, 0xFF4B505E.toInt(), weight = FontWeight.SEMIBOLD))
            addView(Ui.spacer(ctx, wDp = 6f))
            addView(Ui.tv(ctx, activePacks.size.toString(), 11f, Theme.PURPLE, weight = FontWeight.SEMIBOLD).apply {
                background = Theme.roundRect(ctx, 0xFFECE0F8.toInt(), 10f)
                setPadding(Theme.dp(ctx, 6.5f), Theme.dp(ctx, 1f), Theme.dp(ctx, 6.5f), Theme.dp(ctx, 1.5f))
            })
            addView(Ui.weightSpacer(ctx))
            addView(Ui.tv(ctx, "Details", 12.5f, Theme.PURPLE, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, wDp = 2f))
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.PURPLE, 14f, 1.8f))
        }
        packsPanel.addView(hdr)
        packsPanel.addView(Ui.spacer(ctx, 10f))

        for ((idx, pack) in activePacks.withIndex()) {
            if (idx > 0) packsPanel.addView(Ui.spacer(ctx, 10f))
            packsPanel.addView(buildActivePackRow(pack))
        }
    }

    private fun buildActivePackRow(pack: ActivePackItem): LinearLayout {
        val (icon, accent, iconBg) = packStyle(pack.kind)
        return Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            val iconBox = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 30f)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = Theme.dp(ctx, 10f) }
                background = Theme.roundRect(ctx, iconBg, 9f)
                val isz = Theme.dp(ctx, 16f)
                addView(
                    Ui.iconView(ctx, icon, accent, 16f, 1.7f),
                    FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                )
            }
            addView(iconBox)

            val right = Ui.vBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                val topLine = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    addView(Ui.tv(ctx, pack.remainingText, 15f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                    if (pack.initialText.isNotEmpty()) {
                        addView(Ui.tv(ctx, " / ${pack.initialText}", 12f, Theme.TEXT_MUTED, maxLines = 1))
                    }
                    addView(Ui.tv(ctx, " · ${pack.kind}", 12f, accent, weight = FontWeight.MEDIUM, maxLines = 1))
                    addView(Ui.weightSpacer(ctx))
                    if (pack.shortExp.isNotEmpty()) {
                        val expColor = if (pack.urgent) 0xFFC75B00.toInt() else Theme.TEXT_SECONDARY
                        val expBg = if (pack.urgent) 0xFFFFF1E6.toInt() else 0xFFEFEBF5.toInt()
                        addView(Ui.tv(ctx, pack.shortExp, 11f, expColor, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                            background = Theme.roundRect(ctx, expBg, 8f)
                            setPadding(Theme.dp(ctx, 7f), Theme.dp(ctx, 2f), Theme.dp(ctx, 7f), Theme.dp(ctx, 2f))
                        })
                    }
                }
                addView(topLine)

                if (pack.progress != null) {
                    addView(Ui.spacer(ctx, 5f))
                    addView(buildMiniProgressBar(pack.progress, accent))
                }
            }
            addView(right)
        }
    }

    private fun buildMiniProgressBar(fraction: Float, fillColor: Int): LinearLayout {
        val f = fraction.coerceIn(0.04f, 1f)
        val h = Theme.dp(ctx, 4.5f).coerceAtLeast(4)
        return Ui.hBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
            background = Theme.roundRect(ctx, 0xFFE6DFEF.toInt(), 4f)
            addView(View(ctx).apply {
                background = Theme.roundRect(ctx, fillColor, 4f)
                layoutParams = LinearLayout.LayoutParams(0, h, f)
            })
            if (f < 1f) {
                addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, h, 1f - f)
                })
            }
        }
    }

    private fun showActivePacksSheet(bal: JSONObject) {
        val items = collectActivePacks(bal)
        app.showBottomSheet("My Active Packs") { dismiss ->
            ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addView(Ui.vBox(ctx).apply {
                    val hp = Theme.dp(ctx, 18f)
                    setPadding(hp, Theme.dp(ctx, 12f), hp, Theme.dp(ctx, 22f))
                    if (items.isEmpty()) {
                        addView(Ui.emptyView(ctx, "No active packs right now."))
                    } else {
                        for ((i, p) in items.withIndex()) {
                            if (i > 0) addView(Ui.spacer(ctx, 10f))
                            val accent = when (p.kind) {
                                "Voice" -> 0xFF00838F.toInt()
                                "SMS" -> 0xFFD81B60.toInt()
                                "Bonus" -> 0xFFE67E22.toInt()
                                else -> Theme.PURPLE
                            }
                            val pillBg = when (p.kind) {
                                "Voice" -> 0xFFE3F4F5.toInt()
                                "SMS" -> 0xFFFCE6EE.toInt()
                                "Bonus" -> 0xFFFFF4E5.toInt()
                                else -> 0xFFEEE3FA.toInt()
                            }
                            val card = Ui.card(ctx, fill = 0xFFFAFAFC.toInt(), radiusDp = 12f, borderColor = Theme.DIVIDER, padDp = 12f, elevationDp = 0f).apply {
                                addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                    addView(Ui.tv(ctx, p.kind, 11f, accent, weight = FontWeight.SEMIBOLD).apply {
                                        background = Theme.roundRect(ctx, pillBg, 8f)
                                        setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 2.5f), Theme.dp(ctx, 8f), Theme.dp(ctx, 2.5f))
                                    })
                                    addView(Ui.spacer(ctx, wDp = 8f))
                                    addView(Ui.tv(ctx, p.name, 14f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                    })
                                })
                                addView(Ui.spacer(ctx, 8f))
                                addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                    addView(Ui.tv(ctx, p.remainingText, 16f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                                    if (p.initialText.isNotEmpty()) {
                                        addView(Ui.tv(ctx, " of ${p.initialText}", 13f, Theme.TEXT_SECONDARY))
                                    }
                                    addView(Ui.weightSpacer(ctx))
                                    if (p.shortExp.isNotEmpty()) {
                                        addView(Ui.tv(ctx, p.shortExp, 12f, if (p.urgent) 0xFFC75B00.toInt() else Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM))
                                    }
                                })
                                if (p.progress != null) {
                                    addView(Ui.spacer(ctx, 6f))
                                    addView(buildMiniProgressBar(p.progress, accent))
                                }
                                val exact = NepalTime.formatFriendlyDateTime(p.expRaw)
                                if (exact.isNotEmpty()) {
                                    addView(Ui.spacer(ctx, 6f))
                                    addView(Ui.tv(ctx, "Valid till $exact", 12f, Theme.TEXT_MUTED))
                                }
                            }
                            addView(card)
                        }
                    }
                    addView(Ui.spacer(ctx, 16f))
                    addView(Ui.primaryButton(ctx, "Buy More Packs", Theme.PURPLE, 12f, 46f) {
                        dismiss()
                        app.openMainTab(MainTab.PACKS)
                    })
                })
            }
        }
    }
}
