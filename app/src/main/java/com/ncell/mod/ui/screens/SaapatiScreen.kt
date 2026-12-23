package com.ncell.mod.ui.screens

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.api.CommerceApi
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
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

/** Clean, modern Take Saapati screen with 5 swipeable tabs and unified pack-style loan cards. */
class SaapatiScreen(app: AppNavigator) : Screen(app) {

    private data class CatFilter(val key: String, val label: String)
    private val filters = listOf(
        CatFilter("ALL", "All"),
        CatFilter("BALANCE", "Balance"),
        CatFilter("DATA", "Data"),
        CatFilter("VOICE", "Voice"),
        CatFilter("SMS", "SMS"),
    )

    private var activeIdx = 0
    private lateinit var syncStrip: SyncStrip
    private lateinit var tabBar: AnimatedTabBar
    private lateinit var tabPager: SwipeTabPager
    private val pageBoxes = LinkedHashMap<String, LinearLayout>()
    private val cachedByCat = HashMap<String, List<LoanItem>>()

    private data class LoanItem(
        val cat: String,
        val amount: String,
        val title: String,
        val price: String,
        val validity: String,
    )

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Take Saapati", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        tabBar = AnimatedTabBar(ctx, scrollable = false, verticalPaddingDp = 11.5f, labelSizeSp = 13f).apply {
            accentFor = { Theme.PINK }
        }
        root.addView(tabBar)
        root.addView(Ui.hDivider(ctx))

        val pageViews = ArrayList<View>(filters.size)
        pageBoxes.clear()
        for (f in filters) {
            val sc = ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                clipChildren = false
            }
            val box = Ui.vBox(ctx).apply {
                clipToPadding = false
                clipChildren = false
                setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 12f), Theme.dp(ctx, 15f), Theme.dp(ctx, 24f))
            }
            sc.addView(box)
            pageViews.add(SwipeRefreshView(ctx, sc) { loadCategory(f.key, forceRefresh = true) })
            pageBoxes[f.key] = box
        }

        tabPager = SwipeTabPager(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            linkedTabBar = tabBar
            setPages(pageViews, activeIdx)
            onPagePreview = { idx ->
                filters.getOrNull(idx)?.let { loadCategory(it.key) }
            }
            onPageSelected = { idx ->
                activeIdx = idx
                filters.getOrNull(idx)?.let { loadCategory(it.key) }
            }
        }
        root.addView(tabPager)

        tabBar.setTabs(filters.map { it.label }, activeIdx) { idx ->
            activeIdx = idx
            filters.getOrNull(idx)?.let { loadCategory(it.key) }
            tabPager.setCurrentPage(idx, animate = true, notify = false)
        }

        hydrateCache()
        loadCategory(filters[activeIdx].key)
        return root
    }

    private fun hydrateCache() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        val cached = app.store.readCache(msisdn, "saapati_loans") ?: return
        for (cat in listOf("BALANCE", "VOICE", "DATA", "SMS")) {
            val arr = cached.optJSONArray(cat) ?: continue
            val list = ArrayList<LoanItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(LoanItem(cat, o.str("amount"), o.str("title"), o.str("price"), o.str("validity")))
            }
            cachedByCat[cat] = list
        }
    }

    private fun persistCache() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        val obj = JSONObject()
        for ((cat, items) in cachedByCat) {
            val arr = JSONArray()
            for (it in items) {
                arr.put(JSONObject().put("amount", it.amount).put("title", it.title).put("price", it.price).put("validity", it.validity))
            }
            obj.put(cat, arr)
        }
        app.store.writeCache(msisdn, "saapati_loans", obj)
    }

    private fun allLoans(): List<LoanItem> {
        return listOf("BALANCE", "DATA", "VOICE", "SMS")
            .flatMap { cachedByCat[it].orEmpty() }
            .distinct()
            .sortedWith(
                compareBy<LoanItem>(
                    { it.cat != "BALANCE" },
                    { it.validity.isEmpty() },
                    { it.price.toDoubleOrNull() ?: Double.MAX_VALUE },
                ),
            )
    }

    private fun loadCategory(cat: String, forceRefresh: Boolean = false) {
        val targetBox = pageBoxes[cat] ?: return
        val msisdn = app.store.activeMsisdnHint()
        if (cat == "ALL") {
            val allLoaded = listOf("BALANCE", "DATA", "VOICE", "SMS").all { cachedByCat.containsKey(it) }
            if (allLoaded) {
                renderLoans(targetBox, allLoans())
                if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "saapati_loans", 60_000L)) return
            } else {
                targetBox.removeAllViews()
                targetBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
            }
            syncStrip.setSyncing(forceRefresh || allLoaded)
            launch(
                work = {
                    val out = LinkedHashMap<String, List<LoanItem>>()
                    for (c in listOf("BALANCE", "DATA", "VOICE", "SMS")) {
                        out[c] = try {
                            parseLoans(c, app.auth.authenticated { CommerceApi.loanOptions(it, c) })
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                    out
                },
                onSuccess = { map ->
                    syncStrip.setSyncing(false)
                    cachedByCat.putAll(map)
                    persistCache()
                    renderLoans(targetBox, allLoans())
                    for ((k, items) in map) {
                        pageBoxes[k]?.let { if (it.childCount > 0) renderLoans(it, items) }
                    }
                },
                onError = { err ->
                    syncStrip.setSyncing(false)
                    if (allLoaded) {
                        if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                    } else {
                        targetBox.removeAllViews()
                        targetBox.addView(Ui.errorCard(ctx, err.message ?: "No loan options available") { loadCategory(cat, true) })
                    }
                },
            )
            return
        }

        val cached = cachedByCat[cat]
        if (cached != null) {
            renderLoans(targetBox, cached)
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "saapati_loans", 60_000L)) return
        } else {
            targetBox.removeAllViews()
            targetBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        syncStrip.setSyncing(forceRefresh || cached != null)
        launch(
            work = { parseLoans(cat, app.auth.authenticated { CommerceApi.loanOptions(it, cat) }) },
            onSuccess = { items ->
                syncStrip.setSyncing(false)
                cachedByCat[cat] = items
                persistCache()
                renderLoans(targetBox, items)
                pageBoxes["ALL"]?.let { if (it.childCount > 0) renderLoans(it, allLoans()) }
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (cached != null) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    targetBox.removeAllViews()
                    targetBox.addView(Ui.errorCard(ctx, err.message ?: "No loan options available") { loadCategory(cat, true) })
                }
            },
        )
    }

    private fun parseLoans(cat: String, resp: JSONObject): List<LoanItem> {
        val arr: JSONArray? = resp.optJSONArray("loanAmount")
            ?: resp.optJSONArray("loanValues")
            ?: resp.optJSONArray("loanList")
            ?: resp.optJSONArray("applyLoanValues")
            ?: resp.optJSONArray("values")
            ?: resp.optJSONArray("data")
        if (arr == null) return emptyList()
        val out = mutableListOf<LoanItem>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i) ?: continue
            if (item is JSONObject) {
                val amount = item.firstStr("loanAmount", "amount", "value", "id")
                val uom = item.str("amountUom")
                val price = item.str("price").ifEmpty { if (cat == "BALANCE") amount else "" }
                val rawVal = item.str("validity")
                val rawUom = item.str("validityUom")
                val validity = formatValidity(rawVal, rawUom)
                val rawTitle = item.firstStr("title", "displayName", "name", "description").replace(Regex("\\s+"), " ")
                val title = rawTitle.ifEmpty {
                    if (cat == "BALANCE") "Rs. $amount Balance Loan"
                    else if (uom.isNotEmpty() && !amount.contains(uom, ignoreCase = true)) "$amount $uom Loan".trim()
                    else "$amount Loan".trim()
                }
                if (amount.isNotEmpty()) out.add(LoanItem(cat, amount, title, price, validity))
            } else {
                val amt = item.toString().trim()
                if (amt.isNotEmpty()) {
                    val title = if (cat == "BALANCE") "Rs. $amt Balance Loan" else "$amt Loan"
                    out.add(LoanItem(cat, amt, title, if (cat == "BALANCE") amt else "", ""))
                }
            }
        }
        return out
    }

    private fun formatValidity(v: String, uom: String): String {
        val num = v.trim()
        if (num.isEmpty()) return ""
        val u = uom.trim().uppercase(Locale.US)
        val unit = when {
            u.isEmpty() || u.startsWith("DAY") -> if (num == "1") "Day" else "Days"
            u.startsWith("HOUR") -> if (num == "1") "Hour" else "Hours"
            u.startsWith("MONTH") -> if (num == "1") "Month" else "Months"
            else -> u.lowercase(Locale.US).replaceFirstChar { it.uppercase() }
        }
        return "$num $unit"
    }

    private fun renderLoans(targetBox: LinearLayout, items: List<LoanItem>) {
        targetBox.removeAllViews()
        if (items.isEmpty()) {
            targetBox.addView(Ui.emptyView(ctx, "No Saapati loan options available right now."))
            return
        }
        targetBox.addCards(items, 10f, ::buildLoanCard)
    }

    private fun buildLoanCard(item: LoanItem): View {
        val (badgeLabel, badgeBg, badgeFg) = when (item.cat) {
            "BALANCE" -> Triple("Balance", 0xFFFFF3E0.toInt(), 0xFFD97706.toInt())
            "VOICE" -> Triple("Voice", 0xFFE0F4F5.toInt(), 0xFF007985.toInt())
            "SMS" -> Triple("SMS", 0xFFFCE8F2.toInt(), 0xFFD81B60.toInt())
            else -> Triple("Data", 0xFFF2E9FB.toInt(), Theme.PURPLE)
        }
        val priceStr = item.price.trim().let { p ->
            val n = p.toDoubleOrNull()
            when {
                n == null -> if (p.isNotEmpty()) "Rs. $p" else item.amount
                n == n.toLong().toDouble() -> "Rs. ${n.toLong()}"
                else -> String.format(Locale.US, "Rs. %.2f", n)
            }
        }

        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = Theme.CARD_BORDER, padDp = 14f, elevationDp = 1f).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { openConfirmSheet(item, badgeLabel, priceStr) }
        }

        // Row 1: Category pill + loan title
        card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(Ui.tv(ctx, badgeLabel, 11f, badgeFg, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                background = Theme.roundRect(ctx, badgeBg, 6f)
                setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 2.5f))
            })
            addView(Ui.spacer(ctx, wDp = 8f))
            addView(Ui.tv(ctx, item.title, 14f, 0xFF3E4452.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        })
        card.addView(Ui.spacer(ctx, 8f))

        // Row 2: Price + Validity pill | Purple "Get Loan" button
        card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            val left = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, priceStr, 20.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                if (item.validity.isNotEmpty()) {
                    addView(Ui.spacer(ctx, wDp = 8f))
                    addView(Ui.tv(ctx, item.validity, 11.5f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                        background = Theme.roundRect(ctx, 0xFFF3F1F7.toInt(), 8f)
                        setPadding(Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f), Theme.dp(ctx, 7.5f), Theme.dp(ctx, 3f))
                    })
                }
            }
            addView(left)
            addView(
                Ui.primaryButton(ctx, "Get Loan", Theme.PURPLE, 10f, 36f) {
                    openConfirmSheet(item, badgeLabel, priceStr)
                }.apply {
                    textSize = 13.5f
                    setPadding(Theme.dp(ctx, 16f), 0, Theme.dp(ctx, 16f), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 36f))
                },
            )
        })
        return card
    }

    private fun openConfirmSheet(item: LoanItem, badgeLabel: String, priceStr: String) {
        app.showBottomSheet("Confirm Saapati") { dismiss ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 22f))

                // Hero summary card matching Packs & Gift sheets
                val hero = Ui.vBox(ctx).apply {
                    background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 14f, 0xFFECE3F5.toInt(), 1f)
                    setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 13f), Theme.dp(ctx, 14f), Theme.dp(ctx, 13f))
                    addView(Ui.tv(ctx, "$badgeLabel Saapati · ${item.title}", 14f, Theme.PURPLE, weight = FontWeight.SEMIBOLD))
                    addView(Ui.spacer(ctx, 6f))
                    addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                        addView(Ui.tv(ctx, priceStr, 22f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                        if (item.validity.isNotEmpty()) {
                            addView(Ui.spacer(ctx, wDp = 8f))
                            addView(Ui.tv(ctx, item.validity, 12f, 0xFF4B505E.toInt(), weight = FontWeight.MEDIUM).apply {
                                background = Theme.roundRect(ctx, Theme.WHITE, 8f, 0xFFE6DFEF.toInt(), 1f)
                                setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3f))
                            })
                        }
                    })
                }
                addView(hero)
                addView(Ui.spacer(ctx, 12f))

                // Fine print note
                val note = Ui.hBox(ctx, Gravity.TOP).apply {
                    background = Theme.roundRect(ctx, 0xFFF5F6F9.toInt(), 10f)
                    setPadding(Theme.dp(ctx, 12f), Theme.dp(ctx, 10f), Theme.dp(ctx, 12f), Theme.dp(ctx, 10f))
                    addView(Ui.iconView(ctx, IconType.INFO, Theme.TEXT_MUTED, 15f, 1.6f).apply {
                        translationY = Theme.dpF(ctx, 2f)
                    })
                    addView(Ui.spacer(ctx, wDp = 8f))
                    addView(
                        Ui.tv(
                            ctx,
                            "The loan amount plus applicable service charge will be automatically deducted on your next recharge.",
                            12.5f,
                            Theme.TEXT_SECONDARY,
                        ).apply {
                            setLineSpacing(Theme.dpF(ctx, 2f), 1f)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                }
                addView(note)
                addView(Ui.spacer(ctx, 18f))

                addView(
                    Ui.primaryButton(ctx, "Confirm Loan · $priceStr", Theme.PURPLE, 12f, 48f) {
                        dismiss()
                        launchWithLoader(
                            work = { app.auth.authenticated { CommerceApi.applyLoan(it, item.amount, item.cat) } },
                            onSuccess = {
                                app.showDialog("Saapati Approved", "${item.title} has been credited to your account.", positiveLabel = "OK")
                            },
                            onError = { err ->
                                app.showDialog("Saapati Failed", err.message ?: "Not eligible or loan already active", positiveLabel = "OK")
                            },
                        )
                    },
                )
            }
        }
    }
}
