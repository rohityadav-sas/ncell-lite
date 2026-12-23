package com.ncell.mod.ui.screens

import android.graphics.Color
import android.text.Editable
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
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.SimApi
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SyncStrip
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONObject
import java.util.Locale

/** Clean, cohesive Ncell Services screen: unified pill search, top-edge pull refresh, crisp IconType tiles. */
class ServicesScreen(app: AppNavigator) : Screen(app) {

    private lateinit var scroll: ScrollView
    private lateinit var servicesListBox: LinearLayout
    private lateinit var bentoBox: LinearLayout
    private lateinit var activeSection: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var swipeRefresh: SwipeRefreshView
    private lateinit var syncStrip: SyncStrip
    private lateinit var clearBtn: View
    private var selectedFilter = "All"
    private var searchQuery = ""
    private val applySearch = Runnable {
        renderBento()
        filterSubscriptions()
        scroll.scrollTo(0, 0)
    }

    override fun onDestroy() {
        scroll.removeCallbacks(applySearch)
        super.onDestroy()
    }

    private var lastProfile: JSONObject? = null
    private var paygBlocked: Boolean = false
    private var volteActive: Boolean = false

    private fun isPaygBlockItem(p: JSONObject): Boolean {
        for (k in arrayOf("productCode", "subscriptionCode", "productId")) {
            val v = p.str(k)
            if (v.equals(SimApi.PAYG_BLOCK_CODE, ignoreCase = true) || v == "5014427") return true
        }
        for (k in arrayOf("productName", "displayName", "name", "ncellName")) {
            val v = p.str(k)
            if (v.equals("Mobile Data PAYG", ignoreCase = true) ||
                v.contains("payg block", ignoreCase = true) ||
                v.contains("paygblock", ignoreCase = true)
            ) return true
        }
        return false
    }

    private fun isVolteItem(p: JSONObject): Boolean {
        for (k in arrayOf("productName", "displayName", "name", "ncellName", "productCode")) {
            val v = p.str(k)
            if (v.contains("volte", ignoreCase = true) || v.contains("hd voice", ignoreCase = true)) return true
        }
        return false
    }

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Ncell Services", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        // Unified #F4F2F8 pill search bar matching Packs, Gift a Pack, Roaming, Directory & Centres
        clearBtn = FrameLayout(ctx).apply {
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
        val searchIn = EditText(ctx).apply {
            hint = "Search services, PAYG, eSIM, VoLTE..."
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
                    val term = s?.toString()?.trim().orEmpty()
                    clearBtn.visibility = if (term.isNotEmpty()) View.VISIBLE else View.GONE
                    if (term == searchQuery) return
                    searchQuery = term
                    scroll.removeCallbacks(applySearch)
                    scroll.postDelayed(applySearch, 85L)
                }
            })
        }
        clearBtn.setOnClickListener { searchIn.setText("") }

        val searchWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 10f))
            val pill = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 38f))
                setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 6f), 0)
                addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 16.5f))
                addView(Ui.spacer(ctx, wDp = 8f))
                addView(searchIn)
                addView(clearBtn)
            }
            addView(pill)
        }
        root.addView(searchWrap)
        root.addView(Ui.hDivider(ctx))

        // Filter pills + ScrollView wrapped together inside SwipeRefreshView so refresh emerges right under the search divider
        val contentArea = Ui.vBox(ctx).apply { setBackgroundColor(Theme.PAGE_BG) }
        val chipsScroll = HorizontalScrollView(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            isHorizontalScrollBarEnabled = false
        }
        filterRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 4f))
        }
        chipsScroll.addView(filterRow)
        contentArea.addView(chipsScroll)
        renderFilterChips()

        scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            val p = Theme.dp(ctx, 15f)
            setPadding(p, Theme.dp(ctx, 8f), p, Theme.dp(ctx, 24f))
        }

        bentoBox = Ui.vBox(ctx)
        body.addView(bentoBox)
        body.addView(Ui.spacer(ctx, 18f))

        activeSection = Ui.vBox(ctx).apply {
            addView(Ui.tv(ctx, "My Active Services & VAS", 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
            addView(Ui.spacer(ctx, 10f))
            servicesListBox = Ui.vBox(ctx)
            addView(servicesListBox)
        }
        body.addView(activeSection)
        scroll.addView(body)
        contentArea.addView(scroll)

        swipeRefresh = SwipeRefreshView(ctx, contentArea, scrollTarget = scroll) {
            loadServices(fromSwipe = true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(swipeRefresh)

        val cached = app.store.activeMsisdnHint()?.let { app.store.readCache(it, "subscribed_services") }
        if (cached != null) {
            renderServices(cached)
            renderBento()
        } else {
            renderBento()
        }
        loadServices(fromSwipe = false, hasCached = cached != null)
        return root
    }

    private fun renderFilterChips() {
        filterRow.removeAllViews()
        val tabs = listOf("All", "SIM & Tools", "Active Services")
        for ((i, label) in tabs.withIndex()) {
            val active = label == selectedFilter
            val pill = Ui.tv(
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
                    if (selectedFilter == label) return@setOnClickListener
                    selectedFilter = label
                    renderFilterChips()
                    bentoBox.visibility = if (label == "Active Services") View.GONE else View.VISIBLE
                    activeSection.visibility = if (label == "Active Services" || label == "All") View.VISIBLE else View.GONE
                    scroll.removeCallbacks(applySearch)
                    applySearch.run()
                }
            }
            filterRow.addView(pill)
            if (i < tabs.size - 1) filterRow.addView(Ui.spacer(ctx, wDp = 7f))
        }
    }

    private class Tile(
        val icon: IconType,
        val title: String,
        val tint: Int = Theme.PURPLE,
        val badgeBg: Int = 0xFFF4EEFA.toInt(),
        val keywords: String = "",
        val onClick: () -> Unit,
    )

    private fun renderBento() {
        bentoBox.removeAllViews()
        if (selectedFilter == "Active Services") return
        val q = searchQuery.lowercase(Locale.US)
        if (q.isEmpty()) {
            bentoBox.addView(Ui.tv(ctx, "SIM & Network Tools", 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
            bentoBox.addView(Ui.spacer(ctx, 10f))
        }

        val tiles = mutableListOf(
            Tile(
                icon = if (paygBlocked) IconType.DATA else IconType.DATA_OFF,
                title = if (paygBlocked) "Enable PAYG\nData" else "Disable PAYG\nData",
                tint = if (paygBlocked) 0xFF1E7E46.toInt() else Theme.PURPLE,
                badgeBg = if (paygBlocked) 0xFFECF8F0.toInt() else 0xFFF4EEFA.toInt(),
                keywords = "payg data block enable disable internet",
            ) { confirmTogglePayg(!paygBlocked) },
            Tile(
                icon = IconType.PHONE,
                title = if (volteActive) "HD Voice\n(Active)" else "HD Voice\n(VoLTE)",
                tint = if (volteActive) 0xFF1E7E46.toInt() else 0xFF007985.toInt(),
                badgeBg = if (volteActive) 0xFFECF8F0.toInt() else 0xFFE0F4F5.toInt(),
                keywords = "volte 4g hd voice calling",
            ) { checkVolteStatus() },
            Tile(
                icon = IconType.PHONE,
                title = "WiFi\nCalling",
                tint = 0xFF007985.toInt(),
                badgeBg = 0xFFE0F4F5.toInt(),
                keywords = "vowifi wifi calling",
            ) { openNcellPage(app, "WiFi Calling", "offers/vowifi") },
            Tile(
                icon = IconType.ESIM,
                title = "Convert to\neSIM",
                keywords = "esim sim",
            ) { openInAppUrl(app, "Convert to eSIM", "https://esimonline.ncell.com.np/") },
            Tile(
                icon = IconType.WALLET,
                title = "Zero Balance\nClaim",
                keywords = "zero balance claim",
            ) { checkZeroBalance() },
            Tile(
                icon = IconType.SIM,
                title = "Choice\nNumber",
                keywords = "number book fancy choice",
            ) { openNcellPage(app, "Choice Number", "my-number-my-choice/book-number") },
            Tile(
                icon = IconType.TRANSFER,
                title = "Resource\nExchange",
                keywords = "exchange swap resource",
            ) { openNcellPage(app, "Resource Exchange", "resource-exchange") },
            Tile(
                icon = IconType.SIREN,
                title = "Emergency\nServices",
                tint = 0xFFD81B60.toInt(),
                badgeBg = 0xFFFCE8F2.toInt(),
                keywords = "police ambulance fire emergency",
            ) { app.push(DirectoryScreen(app, true)) },
            Tile(
                icon = IconType.TOLL,
                title = "Toll Free\nNumbers",
                keywords = "helpline directory toll free",
            ) { app.push(DirectoryScreen(app, false)) },
        )

        if (q.isNotEmpty()) {
            tiles.removeAll { !it.keywords.contains(q) && !it.title.replace('\n', ' ').contains(q, true) }
            if (tiles.isEmpty()) bentoBox.addView(Ui.emptyView(ctx, "No matching services."))
        }
        if (tiles.isNotEmpty()) tileRows(tiles)
    }

    private fun tileRows(allTiles: List<Tile>) {
        val chunked = allTiles.chunked(3)
        for ((rowIdx, chunk) in chunked.withIndex()) {
            val row = Ui.hBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 94f))
            }
            for ((i, t) in chunk.withIndex()) {
                val tileView = squareTile(t).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                }
                row.addView(tileView)
                if (i < 2) row.addView(Ui.spacer(ctx, wDp = 9f))
            }
            for (pad in chunk.size until 3) {
                row.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                if (pad < 2) row.addView(Ui.spacer(ctx, wDp = 9f))
            }
            bentoBox.addView(row)
            if (rowIdx < chunked.size - 1) bentoBox.addView(Ui.spacer(ctx, 9f))
        }
    }

    private fun squareTile(t: Tile): LinearLayout = Ui.vBox(ctx).apply {
        background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
        elevation = Theme.dpF(ctx, 0.8f)
        setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 11f), Theme.dp(ctx, 10f), Theme.dp(ctx, 10f))
        isClickable = true
        Ui.attachPressScale(this)
        setOnClickListener { t.onClick() }

        val badgeSz = Theme.dp(ctx, 36f)
        val iconSz = Theme.dp(ctx, 19f)
        val iconBadge = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
            background = Theme.roundRect(ctx, t.badgeBg, 10f)
            addView(
                Ui.iconView(ctx, t.icon, t.tint, 19f, 1.65f),
                FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER),
            )
        }
        addView(iconBadge)
        addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })
        val bot = Ui.hBox(ctx, Gravity.BOTTOM).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(
                Ui.tv(ctx, t.title, 12f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 2).apply {
                    setLineSpacing(Theme.dpF(ctx, 1f), 1f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_MUTED, 14f, 1.7f))
        }
        addView(bot)
    }

    private fun loadServices(fromSwipe: Boolean = false, hasCached: Boolean = false) {
        if (!fromSwipe && !hasCached) {
            servicesListBox.removeAllViews()
            servicesListBox.addView(Ui.spinnerView(ctx, minHeightDp = 140f))
        }
        val msisdn = app.store.activeMsisdnHint()
        syncStrip.setSyncing(fromSwipe || hasCached)
        launch(
            work = {
                val services = app.auth.authenticated { SimApi.subscribedServices(it) }
                val prof = msisdn?.let { app.store.readCache(it, "profile") }
                    ?: try {
                        app.auth.authenticated { AccountApi.profile(it) }
                    } catch (_: Throwable) {
                        null
                    }
                services to prof
            },
            onSuccess = { (data, prof) ->
                syncStrip.setSyncing(false)
                lastProfile = prof
                if (msisdn != null) app.store.writeCache(msisdn, "subscribed_services", data)
                renderServices(data)
                if (fromSwipe) swipeRefresh.finishRefresh()
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (fromSwipe) {
                    swipeRefresh.finishRefresh()
                    Ui.toast(ctx, err.message ?: "Refresh failed")
                } else if (!hasCached) {
                    servicesListBox.removeAllViews()
                    servicesListBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load services") { loadServices(false) })
                } else {
                    Ui.toast(ctx, err.message ?: "Showing cached services")
                }
            },
        )
    }

    private fun renderServices(data: JSONObject) {
        servicesListBox.removeAllViews()
        val products = mutableListOf<JSONObject>()
        val seen = HashSet<String>()
        for (key in arrayOf("productList", "digitalVASList", "subscribedProducts", "products", "services")) {
            val arr = data.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.firstStr("productId", "id", "productName", "name")
                if (id.isNotEmpty() && seen.add(id)) products.add(obj)
            }
        }

        val detectedBlocked = products.any { isPaygBlockItem(it) }
        val detectedVolte = products.any { isVolteItem(it) }
        if (detectedBlocked != paygBlocked || detectedVolte != volteActive) {
            paygBlocked = detectedBlocked
            volteActive = detectedVolte
            renderBento()
        }

        if (products.isEmpty()) {
            servicesListBox.addView(Ui.emptyView(ctx, "No active subscribed services found."))
            return
        }

        for (item in products) {
            val isPaygBlocker = isPaygBlockItem(item)
            val rawName = item.firstStr("productName", "displayName", "name", "productCode").ifEmpty { "Service" }
            val displayName = if (isPaygBlocker) "PAYG Data Blocked" else rawName
            val expRaw = item.firstStr("expiryDate", "expDate", "endDate")
            val exp = NepalTime.formatFriendlyDate(expRaw).ifEmpty { expRaw }
            val canDeactivate = item.optBoolean("isDeactivationAllowed", false)
            val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 0.8f).apply {
                tag = "$displayName $rawName"
                val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
                val left = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, displayName, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                    if (isPaygBlocker) {
                        addView(Ui.spacer(ctx, 3f))
                        addView(Ui.tv(ctx, "Main balance protected from PAYG data charges", 12f, Theme.TEXT_SECONDARY))
                    } else if (exp.isNotEmpty()) {
                        addView(Ui.spacer(ctx, 3f))
                        addView(Ui.tv(ctx, "Valid till $exp", 12.5f, Theme.TEXT_SECONDARY))
                    }
                }
                row.addView(left)
                row.addView(Ui.spacer(ctx, wDp = 8f))
                if (isPaygBlocker) {
                    val btn = Ui.tv(ctx, "Enable PAYG", 12f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.LAVENDER_BG, 9f, 0xFFD9C2F2.toInt(), 1f))
                        setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 6f), Theme.dp(ctx, 10f), Theme.dp(ctx, 6f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { confirmTogglePayg(blockPayg = false) }
                    }
                    row.addView(btn)
                } else if (canDeactivate) {
                    val btn = Ui.tv(ctx, "Deactivate", 12.5f, Theme.RED, weight = FontWeight.MEDIUM).apply {
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.RED_BG, 9f, 0xFFFFCDD2.toInt(), 1f))
                        setPadding(Theme.dp(ctx, 11f), Theme.dp(ctx, 6f), Theme.dp(ctx, 11f), Theme.dp(ctx, 6f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { confirmDeactivate(item, rawName) }
                    }
                    row.addView(btn)
                } else {
                    row.addView(Ui.badge(ctx, "Active", Theme.GREEN_BG, Theme.GREEN_BORDER, Theme.GREEN_TEXT))
                }
                addView(row)
            }
            servicesListBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = Theme.dp(ctx, 10f)
            })
        }
        servicesListBox.addView(Ui.emptyView(ctx, "No matching subscriptions."))
        filterSubscriptions()
    }

    private fun filterSubscriptions() {
        val count = servicesListBox.childCount
        if (count < 2) return
        var matches = 0
        for (index in 0 until count - 1) {
            val card = servicesListBox.getChildAt(index)
            val show = card.tag.toString().contains(searchQuery, ignoreCase = true)
            card.visibility = if (show) View.VISIBLE else View.GONE
            if (show) matches++
        }
        servicesListBox.getChildAt(count - 1).visibility = if (matches == 0) View.VISIBLE else View.GONE
    }

    private fun confirmTogglePayg(blockPayg: Boolean) {
        val actionLabel = if (blockPayg) "Disable PAYG Data" else "Enable PAYG Data"
        val msg = if (blockPayg) {
            "Disable Pay-As-You-Go mobile data so your main balance is never charged when packs expire?"
        } else {
            "Enable Pay-As-You-Go mobile data (standard balance rates apply when no data pack is active)?"
        }
        app.showDialog(actionLabel, msg, "NO", "YES") {
            launchWithLoader(
                work = { app.auth.authenticated { SimApi.setPaygEnabled(it, enablePayg = !blockPayg, profile = lastProfile) } },
                onSuccess = {
                    Ui.toast(ctx, if (blockPayg) "PAYG Data disabled" else "PAYG Data enabled")
                    loadServices()
                },
                onError = { err ->
                    app.showDialog("Failed", err.message ?: "Could not update PAYG Data", positiveLabel = "OK")
                },
            )
        }
    }

    private fun confirmDeactivate(item: JSONObject, name: String) {
        app.showDialog("Deactivate Service", "Deactivate $name on your number?", "NO", "YES") {
            launchWithLoader(
                work = {
                    app.auth.authenticated { acc ->
                        val prof = lastProfile ?: AccountApi.profile(acc)
                        val ratePlan = prof.optJSONObject("subscriberDetail").str("ratePlanName")
                        val paidMode = prof.optJSONObject("paymentDetail").str("paidMode")
                        val code = item.firstStr("subscriptionCode", "productCode", "code")
                        val prodName = item.firstStr("ncellName", "productName", "name")
                        val vendorId = item.str("vendorId")
                        val serviceId = item.str("serviceId")
                        if (vendorId.isNotEmpty() && serviceId.isNotEmpty()) {
                            SimApi.deactivateDigitalVas(acc, code, prodName, vendorId, serviceId, ratePlan, paidMode)
                        } else {
                            SimApi.unsubscribeProduct(acc, code, prodName, ratePlan, paidMode)
                        }
                    }
                },
                onSuccess = {
                    Ui.toast(ctx, "$name deactivated")
                    loadServices()
                },
                onError = { err ->
                    app.showDialog("Failed", err.message ?: "Unable to deactivate $name", positiveLabel = "OK")
                },
            )
        }
    }

    private fun checkVolteStatus() {
        if (volteActive) {
            app.showBottomSheet("HD Voice (VoLTE)") { dismiss ->
                Ui.vBox(ctx).apply {
                    val hp = Theme.dp(ctx, 20f)
                    setPadding(hp, Theme.dp(ctx, 16f), hp, Theme.dp(ctx, 22f))
                    addView(Ui.badge(ctx, "Active", Theme.GREEN_BG, Theme.GREEN_BORDER, Theme.GREEN_TEXT))
                    addView(Ui.spacer(ctx, 12f))
                    addView(Ui.tv(ctx, "HD Voice (VoLTE) is already active on your Ncell SIM.", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                    addView(Ui.spacer(ctx, 6f))
                    addView(Ui.tv(ctx, "Make sure VoLTE / 4G Calling is turned on in your phone's SIM & mobile network settings.", 13.5f, Theme.TEXT_SECONDARY))
                    addView(Ui.spacer(ctx, 18f))
                    addView(Ui.primaryButton(ctx, "OK", Theme.PURPLE, 12f, 46f) { dismiss() })
                }
            }
            return
        }
        launchWithLoader(
            work = { app.auth.authenticated { SimApi.volteEligibility(it) } },
            onSuccess = { resp ->
                val raw = resp.opt("voLteEligible")
                val eligible = raw == true || raw?.toString().equals("true", ignoreCase = true) || raw?.toString() == "1"
                val detail = resp.firstStr("message", "description", "status")
                val statusMsg = if (eligible) {
                    "Your Ncell SIM is eligible for HD Voice (VoLTE)."
                } else {
                    "Your SIM is not currently eligible for HD Voice (VoLTE)."
                }
                app.showBottomSheet("HD Voice (VoLTE)") { dismiss ->
                    Ui.vBox(ctx).apply {
                        val hp = Theme.dp(ctx, 20f)
                        setPadding(hp, Theme.dp(ctx, 16f), hp, Theme.dp(ctx, 22f))
                        addView(Ui.tv(ctx, statusMsg, 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                        if (detail.isNotEmpty()) {
                            addView(Ui.spacer(ctx, 8f))
                            addView(Ui.tv(ctx, detail, 13.5f, Theme.TEXT_SECONDARY))
                        }
                        addView(Ui.spacer(ctx, 18f))
                        addView(Ui.primaryButton(ctx, "OK", Theme.PURPLE, 12f, 46f) { dismiss() })
                    }
                }
            },
            onError = { err -> Ui.toast(ctx, err.message ?: "Failed to check VoLTE eligibility") },
        )
    }

    private fun checkZeroBalance() {
        launchWithLoader(
            work = { app.auth.authenticated { SimApi.zeroBalanceEligibility(it) } },
            onSuccess = { resp ->
                val eligible = resp.optBoolean("eligible", false) ||
                    resp.optBoolean("isEligible", false) ||
                    resp.optBoolean("zeroBalanceEligible", false)
                app.showBottomSheet("Zero Balance Claim") { dismiss ->
                    Ui.vBox(ctx).apply {
                        val hp = Theme.dp(ctx, 20f)
                        setPadding(hp, Theme.dp(ctx, 16f), hp, Theme.dp(ctx, 22f))
                        val msg = if (eligible) {
                            "You are eligible to claim a Zero Balance resource."
                        } else {
                            "You are not currently eligible for Zero Balance claim."
                        }
                        addView(Ui.tv(ctx, msg, 15f, Theme.TEXT_PRIMARY))
                        addView(Ui.spacer(ctx, 18f))
                        if (eligible) {
                            addView(
                                Ui.primaryButton(ctx, "Claim Now", Theme.PURPLE, 12f, 46f) {
                                    dismiss()
                                    launchWithLoader(
                                        work = { app.auth.authenticated { SimApi.claimZeroBalance(it) } },
                                        onSuccess = { Ui.toast(ctx, "Zero Balance resource claimed") },
                                        onError = { e -> Ui.toast(ctx, e.message ?: "Failed to claim resource") },
                                    )
                                },
                            )
                        } else {
                            addView(Ui.primaryButton(ctx, "OK", Theme.PURPLE, 12f, 46f) { dismiss() })
                        }
                    }
                }
            },
            onError = { err -> Ui.toast(ctx, err.message ?: "Failed to check Zero Balance eligibility") },
        )
    }
}
