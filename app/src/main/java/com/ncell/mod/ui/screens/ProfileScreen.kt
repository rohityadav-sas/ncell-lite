package com.ncell.mod.ui.screens

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.LoyaltyApi
import com.ncell.mod.api.SimApi
import com.ncell.mod.core.NcellFormat
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.AppUpdater
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONObject
import java.util.Locale

private class AccountAvatar(ctx: android.content.Context) : View(ctx) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.WHITE }
    private val shoulders = Path().apply {
        moveTo(12f, 48f)
        cubicTo(17f, 30f, 43f, 30f, 48f, 48f)
        cubicTo(38f, 60f, 22f, 60f, 12f, 48f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / 60f, height / 60f)
        canvas.drawCircle(30f, 23f, 10f, ink)
        canvas.drawPath(shoulders, ink)
        canvas.restore()
    }
    init {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF8A5DAF.toInt(), 0xFF663490.toInt())).apply { shape = GradientDrawable.OVAL }
    }
}

/** Account overview, usage, support, and settings. */
class ProfileScreen(app: AppNavigator) : Screen(app) {

    private lateinit var swipeRefresh: SwipeRefreshView
    private lateinit var syncStrip: com.ncell.mod.ui.SyncStrip
    private lateinit var contentBox: LinearLayout
    private var lastProfile: JSONObject? = null
    private var lastBalance: JSONObject? = null
    private var lastLoyalty: JSONObject? = null
    private var dndEnabled: Boolean = false
    private var dndLoaded: Boolean = false
    private var dndThumbView: View? = null
    private var dndTrackBg: GradientDrawable? = null
    private var dndOnLabel: android.widget.TextView? = null
    private var dndOffLabel: android.widget.TextView? = null
    private var updateSubtitleTv: android.widget.TextView? = null
    private var updateBadgeTv: android.widget.TextView? = null
    private var checkingUpdate = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(0xFFF9F9FA.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "My Account", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        contentBox = Ui.vBox(ctx).apply {
            clipChildren = false
            clipToPadding = false
            val hp = Theme.dp(ctx, 12f)
            setPadding(hp, Theme.dp(ctx, 15f), hp, Theme.dp(ctx, 28f))
        }
        scroll.addView(contentBox)

        swipeRefresh = SwipeRefreshView(ctx, scroll) { fetchAll(fromPull = true) }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(swipeRefresh)

        val msisdn = app.store.activeMsisdnHint()
        if (msisdn != null) {
            lastProfile = app.store.readCache(msisdn, "profile")
            lastProfile?.let { prof ->
                app.store.syncLinkedAccounts(
                    msisdn,
                    prof.optJSONObject("paymentDetail").str("paidMode"),
                    prof.optJSONArray("supplementaryNumberList"),
                )
            }
            lastBalance = app.store.readCache(msisdn, "balance")
            lastLoyalty = app.store.readCache(msisdn, "loyalty_card")
            app.store.readCache(msisdn, "dnd_status")?.let {
                dndEnabled = it.optBoolean("enabled", false)
                dndLoaded = true
            }
        }
        if (lastProfile != null) render(animate = true) else contentBox.addView(Ui.spinnerView(ctx, minHeightDp = 240f))
        fetchAll(fromPull = false)
        return root
    }

    private fun fetchAll(fromPull: Boolean) {
        val msisdn = app.store.activeMsisdnHint() ?: run {
            swipeRefresh.finishRefresh()
            return
        }
        fun fresh(key: String) = !fromPull && app.store.isFresh(msisdn, key, 15_000L)
        // Fetch DND status independently so it never blocks profile/loyalty and updates toggle in-place.
        if (!dndLoaded || !fresh("dnd_status")) launch(
            work = { app.auth.authenticated { SimApi.dndStatus(it) } },
            onSuccess = { enabled ->
                dndEnabled = enabled
                dndLoaded = true
                app.store.writeCache(msisdn, "dnd_status", JSONObject().put("enabled", enabled))
                updateDndToggleUi(animate = true)
            },
            onError = { /* keep cached/default state silently */ },
        )
        val loyaltyResolved = lastLoyalty != null && (
            lastLoyalty?.optBoolean("enrolled", true) == false ||
                !lastLoyalty?.firstStr("loyaltyPoints", "currentPoints", "availablePoints", "points", "totalPoints").isNullOrEmpty()
            )
        if (lastProfile != null && lastBalance != null && loyaltyResolved &&
            fresh("profile") && fresh("balance") && fresh("loyalty_card")) return

        syncStrip.setSyncing(fromPull || lastProfile != null)
        launch(
            work = {
                val prof = app.auth.authenticated { AccountApi.profile(it) }
                val bal = try {
                    app.auth.authenticated { AccountApi.balance(it) }
                } catch (_: Throwable) {
                    null
                }
                val card = try {
                    app.auth.authenticated { LoyaltyApi.cardDetails(it) }
                } catch (_: Throwable) {
                    null
                }
                val summary = card ?: JSONObject().put("enrolled", false)
                val hasTier = LoyaltyApi.isValidTier(summary.firstStr("loyalty", "loyaltyTier", "tierName", "tier"))
                if (hasTier && summary.firstStr("loyaltyPoints", "currentPoints", "availablePoints", "points", "totalPoints").isEmpty()) {
                    try {
                        val details = app.auth.authenticated { LoyaltyApi.details(LoyaltyApi.ensureSession(it, app.store)) }
                        val member = details.optJSONObject("loyaltyDetails") ?: details.optJSONObject("data") ?: details
                        val points = member.firstStr("currentPoints", "availablePoints", "pointsBalance", "totalPoints", "points")
                        if (points.isNotEmpty()) summary.put("loyaltyPoints", points)
                    } catch (_: Exception) {
                        // Keep the rest of the profile available if Rewardz is down.
                    }
                }
                Triple(prof, bal, summary)
            },
            onSuccess = { (prof, bal, card) ->
                syncStrip.setSyncing(false)
                swipeRefresh.finishRefresh()
                lastProfile = prof
                app.store.writeCache(msisdn, "profile", prof)
                app.store.syncLinkedAccounts(
                    msisdn,
                    prof.optJSONObject("paymentDetail").str("paidMode"),
                    prof.optJSONArray("supplementaryNumberList"),
                )
                if (bal != null) {
                    lastBalance = bal
                    app.store.writeCache(msisdn, "balance", bal)
                }
                if (card != null) {
                    lastLoyalty = card
                    app.store.writeCache(msisdn, "loyalty_card", card)
                }
                render(animate = !fromPull)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                swipeRefresh.finishRefresh()
                if (lastProfile == null) {
                    contentBox.removeAllViews()
                    contentBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load account") { fetchAll(false) })
                }
            },
        )
    }

    private fun render(animate: Boolean) {
        contentBox.removeAllViews()
        val msisdn = app.store.activeMsisdnHint().orEmpty()
        val prof = lastProfile ?: return
        val sub = prof.optJSONObject("subscriberDetail")
        val first = sub.str("firstName")
        val last = sub.str("lastName")
        val fullName = "$first $last".trim().ifEmpty { msisdn }
        val status = NcellFormat.subscriberStatus(prof.str("status"))
        val plan = sub.firstStr("ratePlanDisplayName", "ratePlanName")
            .ifEmpty { lastBalance?.optJSONObject("creditBalanceDetail").str("tariffPlanName") }
            .replace(Regex("\\s+"), " ")
            .ifEmpty { "Prepaid Plan" }

        // 1. Top Hero Card (exact match to 08_profile.png)
        val hero = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 16f, borderColor = 0xFFEFEFEE.toInt(), padDp = 15.5f, elevationDp = 0f).apply {
            val topRow = Ui.hBox(ctx, Gravity.TOP).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val avatar = AccountAvatar(ctx).apply {
                val side = Theme.dp(ctx, 60f)
                layoutParams = LinearLayout.LayoutParams(side, side).apply {
                    marginEnd = Theme.dp(ctx, 12f)
                    gravity = Gravity.CENTER_VERTICAL
                }
            }
            val mid = Ui.vBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, fullName, 15.6f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 2).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { marginEnd = Theme.dp(ctx, 6f) }
                    contentDescription = fullName
                })
                addView(Ui.spacer(ctx, 3f))
                addView(Ui.tv(ctx, plan, 15.5f, 0xFF424958.toInt(), maxLines = 1))
                addView(Ui.spacer(ctx, 8f))
                val pills = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    addView(compactPill(msisdn, 0xFFF7F7F9.toInt(), 0xFFEAEAEF.toInt(), Theme.TEXT_PRIMARY, 12f, 6f, 3.5f))
                    addView(Ui.spacer(ctx, wDp = 4f))
                    addView(compactPill(status, 0xFFEDE4F0.toInt(), 0xFFCCB8DA.toInt(), Theme.PURPLE, 12f, 6f, 3.5f))
                }
                addView(pills)
            }
            val editBtn = FrameLayout(ctx).apply {
                val sz = Theme.dp(ctx, 32f)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                background = Theme.ripple(Theme.roundRect(ctx, 0xFFF2F2F5.toInt(), 8f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener {
                    app.openEditAccountNameSheet(fullName) { updated ->
                        sub?.put("firstName", updated)
                        sub?.put("lastName", "")
                        app.store.writeCache(msisdn, "profile", prof)
                        render(animate = false)
                    }
                }
                addView(
                    Ui.iconView(ctx, IconType.PENCIL, 0xFF4B4D54.toInt(), 18f, 1.7f),
                    FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                )
            }
            topRow.addView(avatar)
            topRow.addView(mid)
            topRow.addView(editBtn)
            addView(topRow)
            addView(Ui.spacer(ctx, 13f))

            // Outer inner-panel (#F9F9FA with #EFEFF0 border) containing Loyalty sub-card + 3 date columns
            val innerBox = Ui.card(ctx, fill = 0xFFF9F9FA.toInt(), radiusDp = 12f, borderColor = 0xFFEFEFF0.toInt(), padDp = 8f, elevationDp = 0f)
            val rawTier = lastLoyalty?.firstStr("loyalty", "loyaltyTier", "tierName", "tier").orEmpty()
            val enrolled = LoyaltyApi.isValidTier(rawTier)
            val pts = lastLoyalty?.firstStr("loyaltyPoints", "currentPoints", "availablePoints", "points", "totalPoints")
                ?.toDoubleOrNull()?.let { String.format(Locale.US, "%.2f", it) }

            val loySubCard = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                background = Theme.roundRect(ctx, 0xFFF9F9FA.toInt(), 10f, 0xFFECECEF.toInt(), 1f)
                setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 10f), Theme.dp(ctx, 12f), Theme.dp(ctx, 10f))
                val pCol = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, if (enrolled) "Loyalty Points:" else "Ncell Club:", 12.9f, 0xFF424958.toInt()))
                    addView(Ui.spacer(ctx, 5.5f))
                    addView(
                        Ui.tv(
                            ctx,
                            if (enrolled) (pts ?: "0.00") else "Not enrolled",
                            14f,
                            if (enrolled) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY,
                            weight = FontWeight.REGULAR,
                        ),
                    )
                }
                addView(pCol)
                if (enrolled) {
                    val tier = rawTier.uppercase(Locale.US)
                    val tierPill = Ui.hBox(ctx, Gravity.CENTER).apply {
                        background = Theme.ripple(Theme.tierGradient(ctx, tier), 0x33FFFFFF)
                        minimumWidth = Theme.dp(ctx, 99f)
                        minimumHeight = Theme.dp(ctx, 26f)
                        setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 4f), Theme.dp(ctx, 14f), Theme.dp(ctx, 4f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { app.push(RewardzScreen(app)) }
                        addView(Ui.iconView(ctx, IconType.TIER_WINGED, 0xFF7D450F.toInt(), 16f))
                        addView(Ui.spacer(ctx, wDp = 5f))
                        addView(Ui.tv(ctx, tier, 12f, Theme.WHITE, weight = FontWeight.MEDIUM))
                    }
                    addView(tierPill)
                } else {
                    val clubBtn = Ui.hBox(ctx, Gravity.CENTER).apply {
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.LAVENDER_BG, 14f, 0xFFDCC7F5.toInt(), 1f))
                        setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 5f), Theme.dp(ctx, 11f), Theme.dp(ctx, 5f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { app.push(RewardzScreen(app)) }
                        addView(Ui.iconView(ctx, IconType.CROWN, Theme.PURPLE, 14f))
                        addView(Ui.spacer(ctx, wDp = 5f))
                        addView(Ui.tv(ctx, "Learn More", 12f, Theme.PURPLE, weight = FontWeight.MEDIUM))
                    }
                    addView(clubBtn)
                }
            }
            loySubCard.translationY = Theme.dpF(ctx, 1.5f)
            innerBox.addView(loySubCard)

            val memberSince = NepalTime.formatSlashDate(firstDate(sub, prof, "registrationPeriod", "registerDate", "registrationDate"))
            val validTill = NepalTime.formatSlashDate(lastBalance?.optJSONObject("creditBalanceDetail").str("expiryDate"))
            val dob = firstDate(sub, prof, "dateOfBirth", "dob").take(10)

            val metaRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(0, Theme.dp(ctx, 9.5f), 0, Theme.dp(ctx, 2f))
                addView(metaCol("Member Since:", memberSince.ifEmpty { "--" }, first = true))
                addView(Ui.vDivider(ctx, 34f, 0xFFEAEAEF.toInt()))
                addView(metaCol("Valid Till:", validTill.ifEmpty { "N/A" }))
                addView(Ui.vDivider(ctx, 34f, 0xFFEAEAEF.toInt()))
                addView(metaCol("Date of Birth:", dob.ifEmpty { "--" }))
            }
            innerBox.addView(metaRow)
            addView(innerBox)
        }
        contentBox.addView(hero)
        contentBox.addView(Ui.spacer(ctx, 22f))

        // 2. Account & Tools Menu Card
        contentBox.addView(Ui.tv(ctx, "Account & Tools", 15.8f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
        contentBox.addView(Ui.spacer(ctx, 12f))

        val billingCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = 0xFFEFEFF2.toInt(), padDp = 6f, elevationDp = 1.2f).apply {
            addView(menuItem(IconType.USAGE_BARS, "Usage & History", "Usage summary, call records & recharge history") {
                app.push(UsageHistoryScreen(app, initialTab = 0))
            })
            addView(menuItem(IconType.LOCATION, "Ncell Centres", "Find nearby Ncell store locations & hours") {
                app.push(CentersScreen(app))
            })
            addView(menuItem(IconType.DATA, "Coverage Map", "Check signal coverage · nPerf") {
                openInAppUrl(app, "Coverage Map", "https://www.nperf.com/en/map/NP/-/13071/signal")
            })
        }
        contentBox.addView(billingCard)
        contentBox.addView(Ui.spacer(ctx, 18f))

        // 3. Security & Settings Card
        contentBox.addView(Ui.tv(ctx, "Security & Settings", 15.8f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
        contentBox.addView(Ui.spacer(ctx, 10f))

        val securityCard = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = 0xFFEFEFF2.toInt(), padDp = 6f, elevationDp = 1.2f).apply {
            addView(menuItem(IconType.SIM, "PIN/PUK", "Manage your SIM PIN and PUK codes") {
                app.push(PinPukScreen(app, lastProfile))
            })
            addView(menuItem(IconType.BLOCK_SIM, "Block SIM", "Request to block SIM if lost or stolen") {
                app.push(SimBlockScreen(app))
            })
            addView(buildDndRow())
            addView(buildUpdateRow())
        }
        contentBox.addView(securityCard)
        contentBox.addView(Ui.spacer(ctx, 18f))
        contentBox.addView(Ui.card(ctx, padDp = 6f, elevationDp = 1f).apply {
            addView(menuItem(IconType.LOGOUT, "Logout", "Sign out of this account") {
                showLogoutSheet(msisdn)
            })
        })
        contentBox.addView(Ui.spacer(ctx, 22f))
        contentBox.addView(Ui.hBox(ctx, Gravity.CENTER).apply {
            addView(Ui.tv(ctx, "Ncell Consumer Charter", 13f, Theme.TEXT_SECONDARY).apply {
                setOnClickListener { openNcellPage(app, "Consumer Charter", "ncell-consumer-charter") }
            })
            addView(Ui.tv(ctx, "   •   ", 13f, Theme.TEXT_SECONDARY))
            addView(Ui.tv(ctx, "Ncell Privacy Policy", 13f, Theme.TEXT_SECONDARY).apply {
                setOnClickListener { openNcellPage(app, "Privacy Policy", "privacy-policy-for-ncell-app") }
            })
        })
        updateDndToggleUi(animate = false)

        if (animate) Anim.animateList(contentBox)
    }

    private fun iconBadge(icon: IconType, tint: Int): FrameLayout = FrameLayout(ctx).apply {
        val sz = Theme.dp(ctx, 38f)
        val isz = Theme.dp(ctx, 20f)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 10f)
        addView(Ui.iconView(ctx, icon, tint, 20f), FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
    }

    private fun buildUpdateRow(): LinearLayout {
        val curVer = AppUpdater.currentDisplayVersion(ctx)
        val cached = AppUpdater.cachedAvailableUpdate(ctx)
        return Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f))
            setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f))
            isClickable = true
            setOnClickListener { triggerManualUpdateCheck() }

            val sz = Theme.dp(ctx, 38f)
            val isz = Theme.dp(ctx, 19f)
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    background = Theme.roundRect(ctx, 0xFFF5F0FA.toInt(), 10f)
                    addView(AppUpdater.createIconView(ctx, Theme.PURPLE), FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
                },
            )
            addView(Ui.spacer(ctx, wDp = 13f))
            val col = Ui.vBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, "App Updates", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                addView(Ui.spacer(ctx, 2f))
                val sub = Ui.tv(
                    ctx,
                    if (cached != null) "${cached.displayVersion} available · Tap to update" else "$curVer · Tap to check on GitHub",
                    12.5f,
                    if (cached != null) Theme.PURPLE else 0xFF6B6E78.toInt(),
                )
                updateSubtitleTv = sub
                addView(sub)
            }
            addView(col)
            val badge = Ui.tv(
                ctx,
                cached?.displayVersion ?: "",
                11.5f,
                Theme.WHITE,
                weight = FontWeight.SEMIBOLD,
                maxLines = 1,
            ).apply {
                visibility = if (cached != null) View.VISIBLE else View.GONE
                background = Theme.roundRect(ctx, Theme.PURPLE, 10f)
                setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = Theme.dp(ctx, 6f) }
            }
            updateBadgeTv = badge
            addView(badge)
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_MUTED, 18f))
        }
    }

    private fun triggerManualUpdateCheck() {
        if (checkingUpdate) return
        checkingUpdate = true
        updateSubtitleTv?.setTextColor(Theme.PURPLE)
        updateSubtitleTv?.text = "Checking GitHub releases…"
        AppUpdater.check(ctx, force = true) { res ->
            checkingUpdate = false
            val curVer = AppUpdater.currentDisplayVersion(ctx)
            when (res) {
                is AppUpdater.CheckResult.UpdateAvailable -> {
                    updateSubtitleTv?.setTextColor(Theme.PURPLE)
                    updateSubtitleTv?.text = "${res.release.displayVersion} available · Tap to update"
                    updateBadgeTv?.text = res.release.displayVersion
                    updateBadgeTv?.visibility = View.VISIBLE
                    AppUpdater.showUpdateSheet(app, res.release)
                }
                is AppUpdater.CheckResult.UpToDate -> {
                    updateSubtitleTv?.setTextColor(0xFF6B6E78.toInt())
                    updateSubtitleTv?.text = "$curVer · Up to date"
                    updateBadgeTv?.visibility = View.GONE
                    Ui.toast(ctx, "You're on the latest version ($curVer)")
                }
                is AppUpdater.CheckResult.Failed -> {
                    updateSubtitleTv?.setTextColor(0xFF6B6E78.toInt())
                    updateSubtitleTv?.text = "$curVer · Tap to check on GitHub"
                    Ui.toast(ctx, res.message)
                }
            }
        }
    }

    private fun buildDndRow(): LinearLayout = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f))
        setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f))
        isClickable = true
        setOnClickListener { confirmToggleDnd() }
        addView(iconBadge(IconType.LOCK, Theme.PURPLE))
        addView(Ui.spacer(ctx, wDp = 13f))
        val col = Ui.vBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(Ui.tv(ctx, "DVAS DND Service", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, 2f))
            addView(Ui.tv(ctx, "Manage promo SMS & calls now", 12.5f, 0xFF6B6E78.toInt()))
        }
        addView(col)
        addView(Ui.spacer(ctx, wDp = 8f))

        val onLbl = Ui.tv(ctx, "On", 12f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM)
        val offLbl = Ui.tv(ctx, "Off", 12f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM)
        dndOnLabel = onLbl
        dndOffLabel = offLbl

        val trackBg = Theme.roundRect(ctx, 0xFFE5E5EC.toInt(), 12f)
        dndTrackBg = trackBg
        val thumb = View(ctx).apply {
            val sz = Theme.dp(ctx, 18f)
            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = Theme.dp(ctx, 3f)
            }
            background = Theme.circle(ctx, Theme.WHITE)
            elevation = Theme.dpF(ctx, 1.5f)
        }
        dndThumbView = thumb

        val pill = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 42f), Theme.dp(ctx, 24f)).apply {
                marginStart = Theme.dp(ctx, 6f)
                marginEnd = Theme.dp(ctx, 6f)
            }
            background = trackBg
            addView(thumb)
        }

        val toggleWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(onLbl)
            addView(pill)
            addView(offLbl)
        }
        addView(toggleWrap)
    }

    private fun updateDndToggleUi(animate: Boolean) {
        val thumb = dndThumbView ?: return
        val track = dndTrackBg ?: return
        // Original layout: "On [pill] Off" -> thumb on LEFT when On (dndEnabled), RIGHT when Off!
        val targetX = if (dndEnabled) 0f else Theme.dpF(ctx, 18f)
        track.setColor(if (dndEnabled) 0xFF28A745.toInt() else 0xFFE0E0E8.toInt())
        dndOnLabel?.setTextColor(if (dndEnabled) Theme.TEXT_PRIMARY else Theme.TEXT_MUTED)
        dndOffLabel?.setTextColor(if (dndEnabled) Theme.TEXT_MUTED else Theme.TEXT_PRIMARY)
        if (animate) {
            thumb.animate().translationX(targetX).setDuration(180).setInterpolator(Anim.fastOutSlowIn).start()
        } else {
            thumb.animate().cancel()
            thumb.translationX = targetX
        }
    }

    private fun confirmToggleDnd() {
        val targetEnable = !dndEnabled
        val verb = if (targetEnable) "enable" else "disable"
        val msisdn = app.store.activeMsisdnHint()
        app.showBottomSheet("DVAS DND Service", lightBackdrop = true) { dismiss ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 20f), hp, Theme.dp(ctx, 22f))
                addView(
                    Ui.tv(
                        ctx,
                        "Are you sure you want to $verb DVAS DND Service?",
                        15f,
                        0xFF2E3038.toInt(),
                        weight = FontWeight.REGULAR,
                    ),
                )
                addView(Ui.spacer(ctx, 24f))
                val btnRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    val cancelBtn = Ui.tv(ctx, "Cancel", 15f, 0xFF222226.toInt(), weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f, 0xFFDCDCE2.toInt(), 1f))
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { dismiss() }
                    }
                    val confirmBtn = Ui.tv(ctx, if (targetEnable) "Enable" else "Disable", 15f, Theme.WHITE, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.PURPLE, 10f), 0x33FFFFFF)
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener {
                            dismiss()
                            launchWithLoader(
                                work = { app.auth.authenticated { SimApi.setDndEnabled(it, targetEnable) } },
                                onSuccess = {
                                    dndEnabled = targetEnable
                                    dndLoaded = true
                                    if (msisdn != null) {
                                        app.store.writeCache(msisdn, "dnd_status", JSONObject().put("enabled", targetEnable))
                                    }
                                    updateDndToggleUi(animate = true)
                                    Ui.toast(ctx, "DVAS DND Service ${verb}d")
                                },
                                onError = { err ->
                                    Ui.toast(ctx, err.message ?: "Failed to update DND setting")
                                },
                            )
                        }
                    }
                    addView(cancelBtn)
                    addView(Ui.spacer(ctx, wDp = 12f))
                    addView(confirmBtn)
                }
                addView(btnRow)
            }
        }
    }

    /** Exact 1:1 replica of the original Ncell light-backdrop Logout bottom sheet. */
    private fun showLogoutSheet(msisdn: String) {
        app.showBottomSheet("Logout", lightBackdrop = true) { dismiss ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 20f), hp, Theme.dp(ctx, 22f))
                addView(
                    Ui.tv(ctx, "Are you sure you want to logout?", 15f, 0xFF2E3038.toInt(), weight = FontWeight.REGULAR),
                )
                addView(Ui.spacer(ctx, 24f))
                val btnRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    val cancelBtn = Ui.tv(ctx, "Cancel", 15f, 0xFF222226.toInt(), weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f, 0xFFDCDCE2.toInt(), 1f))
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { dismiss() }
                    }
                    val logoutBtn = Ui.tv(ctx, "Logout", 15f, Theme.WHITE, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.PURPLE, 10f), 0x33FFFFFF)
                        layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener {
                            dismiss()
                            val activeAcc = app.store.activeAccount()
                            if (activeAcc != null) {
                                com.ncell.mod.core.Async.runBg { AccountApi.logoutRemote(activeAcc) }
                            }
                            app.store.removeSessionGroup(msisdn)
                            app.resetToLogin()
                        }
                    }
                    addView(cancelBtn)
                    addView(Ui.spacer(ctx, wDp = 12f))
                    addView(logoutBtn)
                }
                addView(btnRow)
            }
        }
    }

    private fun compactPill(
        text: String,
        bgColor: Int,
        borderColor: Int,
        textColor: Int,
        textSp: Float,
        padHDp: Float,
        padVDp: Float,
    ) = Ui.tv(ctx, text, textSp, textColor, weight = FontWeight.MEDIUM, maxLines = 1).apply {
        background = Theme.roundRect(ctx, bgColor, 14f, borderColor, 1f)
        setPadding(Theme.dp(ctx, padHDp), Theme.dp(ctx, padVDp), Theme.dp(ctx, padHDp), Theme.dp(ctx, padVDp))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun metaCol(label: String, value: String, first: Boolean = false): LinearLayout = Ui.vBox(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setPadding(if (first) 0 else Theme.dp(ctx, 7f), 0, 0, 0)
        addView(Ui.tv(ctx, label, 12.8f, 0xFF424958.toInt(), maxLines = 1))
        addView(Ui.spacer(ctx, 4f))
        addView(Ui.tv(ctx, value, 14.2f, 0xFF222226.toInt(), weight = FontWeight.REGULAR, maxLines = 1))
    }

    private fun menuItem(
        icon: IconType,
        title: String,
        subtitle: String,
        tint: Int = Theme.PURPLE,
        onClick: () -> Unit,
    ): LinearLayout = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f))
        setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f), Theme.dp(ctx, 12f))
        isClickable = true
        setOnClickListener { onClick() }
        addView(iconBadge(icon, tint))
        addView(Ui.spacer(ctx, wDp = 13f))
        val col = Ui.vBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(Ui.tv(ctx, title, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
            addView(Ui.spacer(ctx, 2f))
            addView(Ui.tv(ctx, subtitle, 12.5f, 0xFF6B6E78.toInt()))
        }
        addView(col)
        addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_MUTED, 18f))
    }

    private fun showAccountDetailsSheet(prof: JSONObject, fullName: String, msisdn: String) {
        val sub = prof.optJSONObject("subscriberDetail")
        val rows = listOf(
            "Mobile Number" to msisdn,
            "Owner Name" to fullName,
            "Email" to sub.str("email"),
            "Document" to sub.firstStr("documentType", "idType"),
            "Status" to NcellFormat.subscriberStatus(prof.str("status")),
        ).filter { it.second.isNotEmpty() }
        app.showBottomSheet("Account Details") { _ ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 22f))
                for ((i, pair) in rows.withIndex()) {
                    if (i > 0) addView(Ui.hDivider(ctx))
                    addView(
                        Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                            setPadding(0, Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 12f))
                            addView(
                                Ui.tv(ctx, pair.first, 14f, Theme.TEXT_SECONDARY).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                },
                            )
                            addView(Ui.tv(ctx, pair.second, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                        },
                    )
                }
            }
        }
    }

    private fun firstDate(sub: JSONObject?, root: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = sub?.str(k).orEmpty().ifEmpty { root.str(k) }
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}
