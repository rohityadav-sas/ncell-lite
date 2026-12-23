package com.ncell.mod.ui.screens

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import com.ncell.mod.ui.FontWeight
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.HistoryApi
import com.ncell.mod.core.NcellFormat
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.AnimatedTabBar
import com.ncell.mod.ui.SwipeRefreshView
import com.ncell.mod.ui.SwipeTabPager
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import com.ncell.mod.ui.addCards
import org.json.JSONArray
import org.json.JSONObject

class UsageHistoryScreen(
    app: AppNavigator,
    initialTab: Int = 0,
    private val serviceEntry: Boolean = false,
) : Screen(app) {

    private val surface = if (initialTab == 4) 0xFFFAFAFA.toInt() else 0xFFF9F9FA.toInt()
    private val heading = 0xFF222732.toInt()
    private val secondary = 0xFF5B616D.toInt()
    private val accent = 0xFFEE3E80.toInt()

    private fun usageCard() = Ui.card(ctx, padDp = 13.1f, radiusDp = 12f, borderColor = 0xFFECEEF1.toInt()).apply {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            outlineAmbientShadowColor = Color.BLACK
            outlineSpotShadowColor = Color.BLACK
        }
    }

    private var activeTab = initialTab // 0=Usage, 1=Packs, 2=Recharge, 3=Transfer, 4=Missed Calls
    private var lookbackDays = if (serviceEntry && initialTab == 0) 1 else 7
    private var usageDays = lookbackDays
    private var activityDays = 7
    private val missedOnly = serviceEntry && initialTab == 4
    private var requestPending = false

    private lateinit var tabBar: AnimatedTabBar
    private lateinit var syncStrip: com.ncell.mod.ui.SyncStrip
    private lateinit var bodyBox: LinearLayout
    private var tabPager: SwipeTabPager? = null
    private val pageBoxes = ArrayList<LinearLayout>()
    private val initializedTabs = HashSet<Int>()

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(if (serviceEntry) surface else Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val title = when {
            missedOnly -> "Missed Call Alerts"
            serviceEntry -> "Call Details"
            else -> "Usage & History"
        }
        root.addView(Ui.topBar(ctx, title, onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        tabBar = AnimatedTabBar(ctx, scrollable = false, verticalPaddingDp = if (serviceEntry) 14f else 11f, labelSizeSp = 12.8f)
        if (!missedOnly) {
            if (serviceEntry) tabBar.apply {
                val inset = Theme.dp(ctx, 16f)
                setPadding(inset, Theme.dp(ctx, 3f), inset, 0)
                setBackgroundColor(surface)
            }
            root.addView(tabBar)
            root.addView(Ui.hDivider(ctx))
        }

        fun makeTabScroll(tabIdx: Int): Pair<SwipeRefreshView, LinearLayout> {
            val sc = ScrollView(ctx).apply {
                if (serviceEntry) isVerticalScrollBarEnabled = false
                clipToPadding = false
                clipChildren = false
            }
            val box = Ui.vBox(ctx).apply {
                clipToPadding = false
                clipChildren = false
                val p = Theme.dp(ctx, 16f)
                setPadding(p, if (serviceEntry && !missedOnly) Theme.dp(ctx, 11.5f) else p, p, p)
            }
            sc.addView(box)
            val sr = SwipeRefreshView(ctx, sc) { loadTabInto(tabIdx, box, forceRefresh = true) }
            return sr to box
        }

        val tabs = if (serviceEntry) listOf("Usage", "Activities") else listOf("Usage", "Packs", "Recharge", "Transfer", "Missed")
        if (missedOnly) {
            val (sc, box) = makeTabScroll(4)
            bodyBox = box
            sc.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            root.addView(sc)
            loadHistory(4, box)
        } else {
            val pageViews = ArrayList<View>(tabs.size)
            pageBoxes.clear()
            for (i in tabs.indices) {
                val (sc, box) = makeTabScroll(i)
                pageViews.add(sc)
                pageBoxes.add(box)
            }
            val initialIdx = activeTab.coerceIn(0, tabs.lastIndex)
            activeTab = initialIdx
            bodyBox = pageBoxes[initialIdx]

            fun syncLookbackForTab(idx: Int) {
                if (serviceEntry && activeTab != idx) {
                    if (activeTab == 0) usageDays = lookbackDays else activityDays = lookbackDays
                    lookbackDays = if (idx == 0) usageDays else activityDays
                }
            }

            fun ensureLoaded(idx: Int) {
                if (idx !in pageBoxes.indices || !initializedTabs.add(idx)) return
                loadTabInto(idx, pageBoxes[idx])
            }

            val pager = SwipeTabPager(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                linkedTabBar = tabBar
                setPages(pageViews, initialIdx)
                onPagePreview = { idx -> ensureLoaded(idx) }
                onPageSelected = { idx ->
                    syncLookbackForTab(idx)
                    activeTab = idx
                    bodyBox = pageBoxes[idx]
                    ensureLoaded(idx)
                }
            }
            tabPager = pager
            root.addView(pager)

            tabBar.setTabs(tabs, initialIdx) { idx ->
                syncLookbackForTab(idx)
                activeTab = idx
                bodyBox = pageBoxes[idx]
                ensureLoaded(idx)
                pager.setCurrentPage(idx, animate = true, notify = false)
            }
            ensureLoaded(initialIdx)
        }
        return root
    }

    private fun loadActiveTab() {
        val box = pageBoxes.getOrNull(activeTab) ?: bodyBox
        loadTabInto(activeTab, box)
    }

    private fun loadTabInto(tab: Int, targetBox: LinearLayout, forceRefresh: Boolean = false) {
        if (tab == 0 || (serviceEntry && tab == 1)) loadUsage(targetBox, tab, forceRefresh)
        else loadHistory(tab, targetBox, forceRefresh)
    }

    private fun loadUsage(targetBox: LinearLayout = bodyBox, tabIndex: Int = activeTab, forceRefresh: Boolean = false) {
        targetBox.removeAllViews()
        val daysForTab = if (serviceEntry && tabIndex == 1) activityDays else if (serviceEntry && tabIndex == 0) usageDays else lookbackDays
        // Day filter chips
        val chipRow = Ui.hBox(ctx).apply {
            if (serviceEntry) addView(Ui.iconView(ctx, IconType.SLIDERS, heading, 35f).apply {
                layoutParams.height = Theme.dp(ctx, 33.5f)
                val pad = Theme.dp(ctx, 7f)
                setPadding(pad, pad, pad, pad)
                background = Theme.roundRect(ctx, Theme.WHITE, 8f, Theme.DIVIDER, 1f)
                contentDescription = "Choose usage period"
                setOnClickListener {
                    app.showBottomSheet("Usage period") { dismiss ->
                        Ui.vBox(ctx).apply {
                            for (d in listOf(1, 3, 5, 7, 14, 30)) addView(Ui.tv(ctx, "$d days", 15f,
                                if (d == daysForTab) Theme.PINK else Theme.TEXT_PRIMARY).apply {
                                gravity = Gravity.CENTER
                                minimumHeight = Theme.dp(ctx, 44f)
                                setOnClickListener {
                                    dismiss()
                                    lookbackDays = d
                                    if (serviceEntry) {
                                        if (tabIndex == 0) usageDays = d else activityDays = d
                                    }
                                    loadUsage(targetBox, tabIndex)
                                }
                            })
                        }
                    }
                }
            })
            val days = if (serviceEntry) listOf(7, 5, 3, 1) else listOf(7, 14, 30)
            for (d in days) {
                val active = d == daysForTab
                val color = when {
                    serviceEntry -> if (active) accent else secondary
                    active -> Theme.PINK
                    else -> Theme.TEXT_SECONDARY
                }
                if (childCount > 0) addView(Ui.spacer(ctx, wDp = 10f))
                addView(Ui.tv(ctx, if (serviceEntry) "$d days" else "Last $d days", 12f, color, weight = if (serviceEntry) FontWeight.MEDIUM else FontWeight.REGULAR).apply {
                    val fill = if (serviceEntry) surface else Theme.WHITE
                    val border = if (active) color else if (serviceEntry) 0xFFDCE0E6.toInt() else Theme.DIVIDER
                    background = Theme.roundRect(ctx, fill, 7f, border, if (active) .8f else 1.1f)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 32f), 1f)
                    setOnClickListener {
                        if (!active) {
                            lookbackDays = d
                            if (serviceEntry) {
                                if (tabIndex == 0) usageDays = d else activityDays = d
                            }
                            loadUsage(targetBox, tabIndex)
                        }
                    }
                })
            }
        }
        targetBox.addView(chipRow)
        targetBox.addView(Ui.spacer(ctx, if (serviceEntry) 24f else 14f))

        if (serviceEntry && tabIndex == 1) {
            val panel = Ui.vBox(ctx)
            targetBox.addView(panel)
            showActivities(panel, null)
            return
        }

        val days = daysForTab
        val msisdn = app.store.activeMsisdnHint()
        val cacheKey = "usage_summary_${days}d"
        val cached = msisdn?.let { app.store.readCache(it, cacheKey) }
        val summaryHolder = Ui.vBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (cached != null) {
                if (serviceEntry && tabIndex == 0) {
                    addView(serviceSummary(cached))
                    addView(Ui.spacer(ctx, 23.7f))
                    addView(dailyChart(cached.optJSONArray("dailyUsage") ?: JSONArray()))
                    addView(Ui.spacer(ctx, 25.5f))
                    addView(recentUsage(cached.optJSONObject("recentUsage")?.optJSONArray("rows")))
                } else {
                    addView(renderUsageSummary(cached))
                }
            } else {
                addView(Ui.spinnerView(ctx, minHeightDp = 176f))
            }
        }
        targetBox.addView(summaryHolder)
        targetBox.addView(Ui.spacer(ctx, 14f))

        if (!serviceEntry) targetBox.addView(Ui.card(ctx).apply {
            addView(Ui.tv(ctx, "Itemized Usage Details (CDR)", 15f, Theme.TEXT_PRIMARY, bold = true))
            addView(Ui.spacer(ctx, 4f))
            addView(Ui.tv(ctx, "Ncell requires SMS OTP verification to view itemized call, SMS & data logs.", 13f, Theme.TEXT_SECONDARY))
            addView(Ui.spacer(ctx, 12f))
            val cdrHolder = Ui.vBox(ctx)
            addView(
                Ui.primaryButton(ctx, "Request OTP & View CDR", Theme.PINK, 10f, 42f) {
                    requestCdrOtpAndOpen(cdrHolder)
                },
            )
            addView(cdrHolder)
        })

        // Show hairline SyncStrip ONLY when refreshing cached data (no double-loading on cold load)
        if (cached != null && !forceRefresh && msisdn != null && app.store.isFresh(msisdn, cacheKey, 60_000L)) {
            syncStrip.setSyncing(false)
            return
        }
        syncStrip.setSyncing(forceRefresh || cached != null)
        launch(
            work = {
                app.auth.authenticated { acc ->
                    val prof = app.store.readCache(acc.msisdn, "profile") ?: AccountApi.profile(acc)
                    val (sub, sig) = HistoryApi.subscriberIdentity(prof)
                    HistoryApi.usageSummary(acc, sub, sig, days)
                }
            },
            onSuccess = { summary ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, cacheKey, summary)
                if (summaryHolder.parent !== targetBox) return@launch
                summaryHolder.removeAllViews()
                if (serviceEntry && tabIndex == 0) {
                    summaryHolder.addView(serviceSummary(summary))
                    summaryHolder.addView(Ui.spacer(ctx, 23.7f))
                    summaryHolder.addView(dailyChart(summary.optJSONArray("dailyUsage") ?: JSONArray()))
                    summaryHolder.addView(Ui.spacer(ctx, 25.5f))
                    summaryHolder.addView(recentUsage(summary.optJSONObject("recentUsage")?.optJSONArray("rows")))
                } else summaryHolder.addView(renderUsageSummary(summary))
                if (cached == null) com.ncell.mod.ui.Anim.animateList(summaryHolder)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (summaryHolder.parent !== targetBox) return@launch
                if (cached != null) {
                    Ui.toast(ctx, err.message ?: "Could not refresh usage summary")
                } else {
                    summaryHolder.removeAllViews()
                    summaryHolder.addView(
                        Ui.errorCard(ctx, err.message ?: "Unable to load usage summary", minHeightDp = 176f) {
                            loadUsage(targetBox, tabIndex)
                        },
                    )
                }
            },
        )
    }

    private fun metric(items: JSONArray?, code: String): JSONObject? {
        if (items == null) return null
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("code") == code) return item.optJSONObject("volume")
        }
        return null
    }

    private fun volume(value: JSONObject?): String {
        val number = value?.optDouble("value", Double.NaN) ?: return ""
        if (!number.isFinite()) return NcellFormat.displayMetric(value)
        val (quantity, suffix) = when (value.firstStr("unit", "uom").uppercase()) {
            "B", "BYTES" -> number / 1073741824.0 to "GB"
            "S", "SEC", "SECONDS" -> number / 60.0 to "mins"
            "SMS", "SMS-ITEM", "SMS-ITEMS" -> number to "SMS"
            else -> return NcellFormat.displayMetric(value)
        }
        return String.format(java.util.Locale.US, "%.2f %s", quantity, suffix)
    }

    private fun recentUsage(rows: JSONArray?): View = usageCard().apply {
        addView(Ui.tv(ctx, "Recent Usage", 12.6f, heading, weight = FontWeight.MEDIUM))
        if (rows == null || rows.length() == 0) {
            addView(Ui.tv(ctx, "No record found", 13f, Theme.TEXT_SECONDARY).apply {
                minimumHeight = Theme.dp(ctx, 100f)
                gravity = Gravity.CENTER
            })
        } else for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val label = row.firstStr("serviceTypeName", "category", "transactionType")
            val stamp = listOf(row.str("dateLabel"), row.str("timeLabel")).filter { it.isNotBlank() }.joinToString(" | ")
            if (i > 0) addView(Ui.hDivider(ctx))
            val kind = when {
                label.contains("sms", true) -> 3
                label.contains("call", true) || label.contains("voice", true) -> 2
                else -> 1
            }
            addView(Ui.hBox(ctx).apply {
                val pad = Theme.dp(ctx, 4f)
                setPadding(pad, Theme.dp(ctx, if (i == 0) 24f else 14f), pad, Theme.dp(ctx, 14f))
                addView(metricIcon(kind))
                addView(Ui.spacer(ctx, wDp = 10f))
                addView(Ui.vBox(ctx).apply {
                    addView(Ui.tv(ctx, stamp.ifBlank { NepalTime.formatFriendlyDateTime(row.str("dateTime")) }, 10f, secondary, weight = FontWeight.MEDIUM))
                    addView(Ui.spacer(ctx, 5f))
                    addView(Ui.tv(ctx, label, 12f, heading, weight = FontWeight.MEDIUM))
                }, LinearLayout.LayoutParams(0,-2,1f))
                addView(Ui.tv(ctx, volume(row.optJSONObject("volume")), 14f, metricColors[kind], weight = FontWeight.MEDIUM))
            })
        }
    }

    private val metricColors = listOf(Color.BLACK, 0xFF692C91.toInt(), 0xFFF1750F.toInt(), 0xFF1B6269.toInt())
    private val backgrounds = listOf(0xFFF2F2F2.toInt(), 0xFFF0E9F4.toInt(), 0xFFF7EDE8.toInt(), 0xFFE8EFF0.toInt())
    private val icons = listOf(IconType.USAGE_WALLET, IconType.USAGE_DATA, IconType.USAGE_CALL, IconType.USAGE_SMS)

    private fun metricIcon(index: Int) = Ui.iconView(ctx, icons[index], metricColors[index], 34f).apply {
        background = Theme.roundRect(ctx, backgrounds[index], 9.5f)
        val inset = Theme.dp(ctx, 8.4f)
        setPadding(inset, inset, inset, inset)
    }

    private fun serviceSummary(response: JSONObject): View = usageCard().apply {
        val data = response.optJSONObject("usageSummary")
        val categories = data?.optJSONArray("categories")
        addView(Ui.tv(ctx, "Usage Summary", 12.6f, heading, weight = FontWeight.MEDIUM).apply { gravity = Gravity.CENTER })
        addView(Ui.spacer(ctx, 18.6f))
        val labels = listOf("Balance Spent", "Data Used", "Calls", "SMS")
        for (r in 0..1) {
            if (r > 0) addView(Ui.spacer(ctx, 8.8f))
            addView(Ui.hBox(ctx).apply {
                for (i in r*2..r*2+1) {
                    if (i % 2 == 1) addView(Ui.spacer(ctx, wDp = 8f))
                    val value = if (i == 0) data?.optJSONObject("balanceSpent")
                        else metric(categories, listOf("DATA", "VOICE", "SMS")[i-1])
                    addView(Ui.hBox(ctx).apply {
                        background = Theme.roundRect(ctx, Theme.WHITE, 12f, 0xFFF0F0F0.toInt(), 1.1f)
                        val pad = Theme.dp(ctx, 6f)
                        setPadding(Theme.dp(ctx, 9.1f),pad,pad,pad)
                        addView(metricIcon(i))
                        addView(Ui.spacer(ctx, wDp = 6.2f))
                        addView(Ui.vBox(ctx).apply {
                            translationY = Theme.dpF(ctx, 1.8f)
                            addView(Ui.tv(ctx, labels[i], 9f, secondary, weight = FontWeight.MEDIUM))
                            addView(Ui.spacer(ctx, 2.2f))
                            val text = volume(value).ifBlank { "—" }.replace("Rs. ", "Rs ")
                            val number = android.text.SpannableString(text)
                            val split = text.lastIndexOf(' ')
                            if (i > 0 && split > 0) {
                                val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                                number.setSpan(android.text.style.RelativeSizeSpan(.72f), split, text.length, flags)
                                number.setSpan(android.text.style.ForegroundColorSpan(Theme.TEXT_SECONDARY), split, text.length, flags)
                            }
                            addView(Ui.tv(ctx, number, 14f, metricColors[i], weight = FontWeight.MEDIUM))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                    }, LinearLayout.LayoutParams(0,-2,1f))
                }
            })
        }
    }

    private fun dailyChart(days: JSONArray): View = usageCard().apply {
        fun dp(n: Float) = Theme.dp(ctx, n)
        val header = Ui.hBox(ctx)
        val graph = FrameLayout(ctx)
        val entries = (0 until days.length()).mapNotNull { days.optJSONObject(it) }
        val keys = listOf("DATA", "VOICE", "SMS")
        addView(header)
        addView(Ui.spacer(ctx, 28f))
        addView(graph, LinearLayout.LayoutParams(-1, dp(159f)))

        fun select(index: Int) {
            header.removeAllViews()
            graph.removeAllViews()
            header.addView(Ui.tv(ctx, "Daily Usage", 12.6f, heading, weight = FontWeight.MEDIUM))
            header.addView(Ui.weightSpacer(ctx))
            listOf("Data", "Voice", "SMS").forEachIndexed { i, label ->
                if (i > 0) header.addView(Ui.spacer(ctx, wDp = 5.5f))
                val selected = i == index
                header.addView(Ui.tv(ctx, label, 11.5f, if (selected) Theme.WHITE else secondary, weight = FontWeight.MEDIUM).apply {
                    background = Theme.roundRect(ctx, if (selected) accent else Theme.WHITE, 8f, if (selected) accent else 0xFFEAEAEA.toInt(), 1.1f)
                    gravity = Gravity.CENTER
                    isSelected = selected
                    layoutParams = LinearLayout.LayoutParams(dp(57f), dp(20.4f))
                    setOnClickListener { if (!selected) select(i) }
                })
            }
            if (entries.isEmpty()) {
                graph.addView(Ui.tv(ctx, "No record found", 13f, Theme.TEXT_SECONDARY).apply { gravity = Gravity.CENTER })
                return
            }
            val volumes = entries.map { metric(it.optJSONArray("categories"), keys[index]) }
            val values = volumes.map { item ->
                val raw = item?.optDouble("value", 0.0)?.takeIf { it.isFinite() && it > 0 } ?: 0.0
                when (item?.firstStr("unit", "uom")?.uppercase()) {
                    "B", "BYTES" -> raw / 1073741824.0
                    "S", "SEC", "SECONDS" -> raw / 60.0
                    else -> raw
                }
            }
            val unit = listOf("GB", "mins", "SMS")[index]
            val peak = kotlin.math.ceil(values.maxOrNull() ?: 0.0).toInt().coerceAtLeast(1)
            val step = kotlin.math.ceil(peak / 4.0).toInt()
            val ticks = kotlin.math.ceil(peak.toDouble() / step).toInt()
            val ceiling = step.toDouble() * ticks
            val plotHeight = dp(98f)
            val baseline = dp(123f)
            val gutter = dp(if (peak >= 100 || index == 1) 55f else 41.5f)
            val labelPaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 10.8f, resources.displayMetrics)
                typeface = Theme.font(ctx, FontWeight.MEDIUM)
            }
            val labels = volumes.map { volume(it).ifEmpty { "—" } }
            val columnWidth = maxOf(dp(45.4f), kotlin.math.ceil(labels.maxOf { labelPaint.measureText(it) }).toInt() + dp(if (index == 0) 3f else 6f))
            for (tick in 1..ticks) {
                val y = baseline - plotHeight * tick / ticks
                graph.addView(Ui.tv(ctx, "${tick.toLong() * step} $unit", 10f, weight = FontWeight.MEDIUM).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }, FrameLayout.LayoutParams(gutter, dp(16f)).apply { topMargin = y - dp(8f) })
                graph.addView(View(ctx).apply { setBackgroundColor(0xFFF4F4F4.toInt()) },
                    FrameLayout.LayoutParams(-1, dp(.8f)).apply { leftMargin = gutter; topMargin = y })
            }
            val bars = Ui.hBox(ctx, Gravity.BOTTOM)
            graph.addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(bars)
            }, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = gutter })
            entries.forEachIndexed { i, entry ->
                val height = (plotHeight * values[i] / ceiling).toInt().coerceIn(0, plotHeight)
                bars.addView(Ui.vBox(ctx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    val label = labels[i]
                    addView(Ui.tv(ctx, label, 10.8f, 0xFF6D7076.toInt(), maxLines = 1, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                        setPadding(0, 0, 0, dp(6f))
                    }, LinearLayout.LayoutParams(-1, baseline - height))
                    addView(View(ctx).apply {
                        background = Theme.roundRect(ctx, 0xFF8436BC.toInt(), 3f)
                        scaleY = 0f
                        pivotY = height.toFloat()
                        animate().scaleY(1f).setDuration(280L).start()
                    }, LinearLayout.LayoutParams(dp(35f), height))
                    addView(Ui.spacer(ctx, 6f))
                    addView(Ui.tv(ctx, entry.str("dayLabel").take(3), 10f, weight = FontWeight.MEDIUM).apply { gravity = Gravity.CENTER })
                    addView(Ui.spacer(ctx, 4f))
                    addView(Ui.tv(ctx, entry.firstStr("dateLabel", "date"), 8.5f, Theme.TEXT_SECONDARY).apply { gravity = Gravity.CENTER })
                }, LinearLayout.LayoutParams(columnWidth, dp(159f)))
            }
        }
        select(0)
    }

    private fun renderUsageSummary(summary: JSONObject): View {
        val card = Ui.card(ctx)
        val period = summary.optJSONObject("period")
        val fromD = NepalTime.formatFriendlyDate(period.str("from"))
        val toD = NepalTime.formatFriendlyDate(period.str("to"))
        val heading = if (fromD.isNotEmpty() && toD.isNotEmpty()) "Usage ($fromD – $toD)" else "Usage Summary (Last $lookbackDays days)"
        card.addView(Ui.tv(ctx, heading, 15f, Theme.PURPLE, bold = true))
        card.addView(Ui.spacer(ctx, 8f))

        val usageObj = summary.optJSONObject("usageSummary")
        var count = 0
        val spent = NcellFormat.displayMetric(usageObj?.optJSONObject("balanceSpent"))
        if (spent.isNotEmpty()) {
            card.addView(kvLine("Balance Spent", spent))
            count++
        }
        val cats = usageObj?.optJSONArray("categories")
        if (cats != null) {
            for (i in 0 until cats.length()) {
                val c = cats.optJSONObject(i) ?: continue
                val label = c.firstStr("name", "code")
                val vol = NcellFormat.displayMetric(c.optJSONObject("volume"))
                val amt = NcellFormat.displayMetric(c.optJSONObject("amount"))
                val cnt = c.str("count")
                val right = buildString {
                    if (vol.isNotEmpty()) append(vol)
                    if (amt.isNotEmpty()) {
                        if (isNotEmpty()) append("  •  ")
                        append(amt)
                    }
                    if (isEmpty() && cnt.isNotEmpty()) append("$cnt events")
                }
                if (label.isNotEmpty() && right.isNotEmpty()) {
                    if (count > 0) card.addView(Ui.hDivider(ctx))
                    card.addView(kvLine(label, right))
                    count++
                }
            }
        }
        if (count == 0) {
            card.addView(Ui.tv(ctx, "No usage recorded in the last $lookbackDays days.", 14f, Theme.TEXT_SECONDARY))
        }
        return card
    }

    private fun showActivities(panel: LinearLayout, records: JSONArray?) {
        panel.removeAllViews()
        val overview = usageCard().apply {
            addView(Ui.tv(ctx, "Activity Overview", 12.6f, heading, weight = FontWeight.MEDIUM))
            minimumHeight = Theme.dp(ctx, 52f)
        }
        panel.addView(overview)
        panel.addView(Ui.spacer(ctx, 25f))
        panel.addView(Ui.tv(ctx, "Recent Activities", 12.6f, heading, weight = FontWeight.MEDIUM))
        panel.addView(Ui.spacer(ctx, 10f))
        val filters = Ui.hBox(ctx)
        panel.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        })
        panel.addView(Ui.spacer(ctx, 15f))
        val list = usageCard()
        panel.addView(list)
        val labels = listOf("All", "Top-Up", "Purchases", "Transfers", "VAS", "Other")
        val rows = (0 until (records?.length() ?: 0)).mapNotNull { records?.optJSONObject(it) }
        fun category(row: JSONObject): Int {
            val type = row.firstStr("activityCategory", "category", "transactionType", "serviceType")
                .uppercase().filter { it.isLetter() }
            return when {
                "TOPUP" in type || "RECHARGE" in type -> 1
                "PURCHASE" in type || "PACK" in type -> 2
                "TRANSFER" in type -> 3
                "VAS" in type -> 4
                else -> 5
            }
        }
        fun select(index: Int) {
            for (i in labels.indices) {
                val chip = filters.getChildAt(i) as TextView
                chip.isSelected = i == index
                chip.setTextColor(if (chip.isSelected) Theme.WHITE else secondary)
                chip.background = if (chip.isSelected) Theme.roundRect(ctx, accent, 8f)
                    else Theme.roundRect(ctx, surface, 8f, 0xFFDCE0E6.toInt(), 1.1f)
            }
            list.removeAllViews()
            val matches = if (index == 0) rows else rows.filter { category(it) == index }
            if (matches.isEmpty()) {
                val message = if (records == null) "Verify to access records" else "No record found"
                list.addView(Ui.tv(ctx, message, 13f, secondary).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = Theme.dp(ctx, 80f)
                })
            } else renderRecords(list, JSONArray(matches))
        }
        for ((index, label) in labels.withIndex()) {
            filters.addView(Ui.tv(ctx, label, 12f, weight = FontWeight.MEDIUM).apply {
                gravity = Gravity.CENTER
                val inset = Theme.dp(ctx, 13f)
                setPadding(inset, 0, inset, 0)
                layoutParams = LinearLayout.LayoutParams(-2, Theme.dp(ctx, 32f)).apply {
                    marginEnd = Theme.dp(ctx, 8f)
                }
                setOnClickListener { select(index) }
            })
        }
        select(0)
        if (records == null) {
            panel.addView(Ui.spacer(ctx, 16f))
            panel.addView(Ui.primaryButton(ctx, "Request OTP to access records") {
                requestCdrOtpAndOpen(panel)
            })
        } else {
            overview.addView(Ui.spacer(ctx, 8f))
            overview.addView(Ui.tv(ctx, if (rows.size == 1) "1 record" else "${rows.size} records", 13f, secondary))
        }
    }

    private fun requestCdrOtpAndOpen(cdrHolder: LinearLayout) {
        if (requestPending) return
        requestPending = true
        Ui.toast(ctx, "Requesting CDR OTP...")
        launch(
            work = {
                app.auth.authenticated { acc ->
                    val profile = app.store.readCache(acc.msisdn, "profile") ?: AccountApi.profile(acc)
                    val subId = HistoryApi.subscriberIdentity(profile).first
                    HistoryApi.cdrRequestOtp(acc, subId)
                    subId
                }
            },
            onSuccess = { subId ->
                requestPending = false
                if (cdrHolder.isAttachedToWindow) showCdrOtpSheet(cdrHolder, subId)
            },
            onError = { err ->
                requestPending = false
                app.showDialog("OTP Failed", err.message ?: "Could not request OTP", positiveLabel = "OK")
            },
        )
    }

    private fun showCdrOtpSheet(cdrHolder: LinearLayout, subId: String) {
        app.showBottomSheet("Verify to access records") { dismiss ->
            Ui.vBox(ctx).apply {
                val p = Theme.dp(ctx, 20f)
                setPadding(p, Theme.dp(ctx, 14f), p, p)
                addView(Ui.tv(ctx, "Enter the OTP sent via SMS to unlock usage details.", 14f, Theme.TEXT_SECONDARY))
                addView(Ui.spacer(ctx, 12f))
                val otpIn = Ui.outlinedInput(ctx, "Enter OTP", InputType.TYPE_CLASS_NUMBER, 8, center = true)
                addView(otpIn)
                addView(Ui.spacer(ctx, 14f))
                var busy = false
                lateinit var btn: TextView
                btn = Ui.primaryButton(ctx, "Verify & Load CDR", Theme.PURPLE, 12f, 46f) {
                    if (busy) return@primaryButton
                    val code = otpIn.text.toString().trim()
                    if (code.length < 4) return@primaryButton
                    busy = true
                    btn.text = "Verifying..."
                    val days = lookbackDays
                    val activities = serviceEntry && activeTab == 1
                    launch(
                        work = {
                            app.auth.authenticated { acc ->
                                HistoryApi.cdrValidateOtp(acc, subId, code)
                                if (activities) HistoryApi.activityDetails(acc, subId, days)
                                else HistoryApi.cdrDetails(acc, subId, days)
                            }
                        },
                        onSuccess = { cdrResp ->
                            busy = false
                            dismiss()
                            renderCdrItems(cdrHolder, cdrResp)
                        },
                        onError = { err ->
                            busy = false
                            btn.text = "Verify & Load CDR"
                            Ui.toast(ctx, err.message ?: "Verification failed")
                        },
                    )
                }
                addView(btn)
            }
        }
    }

    private fun renderCdrItems(holder: LinearLayout, resp: JSONObject) {
        holder.removeAllViews()
        holder.addView(Ui.spacer(ctx, 12f))
        val inner = resp.optJSONObject("transactionDetailResponse") ?: resp
        val arr = inner.optJSONArray("transactionDetails")
            ?: inner.optJSONArray("usageList")
            ?: inner.optJSONArray("activityList")
            ?: inner.optJSONArray("details")
        if (serviceEntry && activeTab == 1) {
            showActivities(holder, arr ?: JSONArray())
            return
        }
        if (arr == null || arr.length() == 0) {
            holder.addView(Ui.tv(ctx, "No CDR records found in this period.", 13f, Theme.TEXT_SECONDARY))
            return
        }
        renderRecords(holder, arr)
    }

    private fun renderRecords(holder: LinearLayout, arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (i > 0) holder.addView(Ui.hDivider(ctx))
            val type = item.firstStr("serviceType", "transactionType", "category", "activityCategory")
            val dest = item.optString("calledNumber").ifEmpty { item.optString("destination").ifEmpty { item.optString("description") } }
            val amt = item.optString("chargeAmount").ifEmpty { item.optString("amount") }
            val dt = NepalTime.formatFriendlyDateTime(item.optString("eventDate").ifEmpty { item.optString("date").ifEmpty { item.optString("startTime") } })
            holder.addView(
                Ui.vBox(ctx).apply {
                    setPadding(0, Theme.dp(ctx, 8f), 0, Theme.dp(ctx, 8f))
                    val r = Ui.hBox(ctx)
                    r.addView(Ui.tv(ctx, "${type.ifEmpty { "Usage" }} ${if (dest.isNotEmpty()) "• $dest" else ""}", 13f, Theme.TEXT_PRIMARY, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (amt.isNotEmpty()) r.addView(Ui.tv(ctx, "Rs. $amt", 13f, Theme.PURPLE, bold = true))
                    addView(r)
                    if (dt.isNotEmpty()) addView(Ui.tv(ctx, dt, 11f, Theme.TEXT_MUTED))
                },
            )
        }
    }

    private fun loadHistory(tab: Int, targetBox: LinearLayout = bodyBox, forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val cacheKey = "history_tab_$tab"
        val label = when (tab) {
            1 -> "pack history"
            2 -> "recharge history"
            3 -> "transfer history"
            else -> "missed calls"
        }

        fun renderRows(rows: List<Triple<String, String, String>>) {
            targetBox.removeAllViews()
            if (missedOnly && rows.isEmpty()) {
                targetBox.addView(Ui.tv(ctx, "No missed call logs found for the past 7 days!", 13.9f, 0xFF999999.toInt()).apply {
                    textScaleX = .994f
                    gravity = Gravity.CENTER
                    val windowHeight = targetBox.rootView.height.takeIf { it > 0 }
                        ?: resources.displayMetrics.heightPixels
                    minimumHeight = (windowHeight * .584f).toInt()
                })
            } else if (rows.isEmpty()) {
                targetBox.addView(Ui.emptyView(ctx, when (tab) {
                    1 -> "No pack subscription history found."
                    2 -> "No recharge history found."
                    3 -> "No balance transfer history found."
                    else -> "No recent missed calls."
                }))
            } else targetBox.addCards(rows, 10f) { (title, right, sub) ->
                Ui.card(ctx, padDp = 14f, elevationDp = 0f).apply {
                    val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
                    row.addView(
                        Ui.tv(ctx, title, 14f, Theme.TEXT_PRIMARY, bold = true).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                    if (right.isNotEmpty()) row.addView(Ui.tv(ctx, right, 14f, Theme.PURPLE, bold = true))
                    addView(row)
                    if (sub.isNotEmpty()) {
                        addView(Ui.spacer(ctx, 4f))
                        addView(Ui.tv(ctx, sub, 12f, Theme.TEXT_MUTED))
                    }
                }
            }
        }

        val cached = msisdn?.let { app.store.readCache(it, cacheKey) }
        val hasCached = cached != null
        var loadingView: View? = null
        if (hasCached) {
            val arr = cached!!.optJSONArray("rows") ?: JSONArray()
            val cachedRows = ArrayList<Triple<String, String, String>>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                cachedRows.add(Triple(o.optString("t"), o.optString("r"), o.optString("s")))
            }
            renderRows(cachedRows)
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, cacheKey, 60_000L)) {
                syncStrip.setSyncing(false)
                return
            }
        } else {
            targetBox.removeAllViews()
            loadingView = Ui.spinnerView(ctx, minHeightDp = 220f)
            targetBox.addView(loadingView)
        }
        syncStrip.setSyncing(forceRefresh || hasCached)
        launch(
            work = {
                val arr = app.auth.authenticated { acc ->
                    when (tab) {
                        1 -> HistoryApi.packHistory(acc, days = 90).run {
                            optJSONObject("productSubscriptionHistoryResponse")?.optJSONArray("subscriptionHistoryList")
                                ?: optJSONArray("subscriptionHistoryList")
                                ?: optJSONArray("productSubscriptionHistoryList")
                                ?: optJSONArray("historyList")
                        }
                        2 -> HistoryApi.rechargeItems(HistoryApi.rechargeHistory(acc))
                        3 -> HistoryApi.transferHistory(acc).run {
                            optJSONObject("balanceTransferHistoryResponse")?.optJSONArray("balanceTransferHistoryList")
                                ?: optJSONArray("balanceTransferHistoryList")
                                ?: optJSONArray("transferHistoryList")
                        }
                        else -> HistoryApi.missedCalls(acc).run {
                            optJSONArray("missedCallDetails") ?: optJSONArray("missedCallsList") ?: optJSONArray("list")
                        }
                    }
                }
                val rows = ArrayList<Triple<String, String, String>>()
                if (arr != null) for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    rows.add(when (tab) {
                        1 -> {
                            val name = item.optString("productName").ifEmpty { item.optString("ncellName").ifEmpty { "Pack" } }
                            val price = item.optString("productPrice").ifEmpty { item.optString("amount") }
                            val date = NepalTime.formatFriendlyDateTime(item.optString("subscribedDate").ifEmpty { item.optString("transactionDate").ifEmpty { item.optString("date") } })
                            val status = item.optString("status")
                            Triple(name, if (price.isNotEmpty()) "Rs. $price" else status, date)
                        }
                        2 -> {
                            val amt = item.optString("rechargeAmount").ifEmpty { item.optString("amount") }
                            val mode = item.optString("rechargeMode").ifEmpty { item.optString("channel").ifEmpty { "Recharge" } }
                            val date = NepalTime.formatRechargeDate(item.optString("rechargeDate").ifEmpty { item.optString("date") })
                            Triple(mode, "Rs. $amt", date)
                        }
                        3 -> {
                            val peer = item.optString("receiver").ifEmpty { item.optString("sender").ifEmpty { item.optString("msisdn") } }
                            val amt = item.optString("amount")
                            val date = NepalTime.formatFriendlyDateTime(item.optString("transferDate").ifEmpty { item.optString("date") })
                            Triple("Transfer • $peer", "Rs. $amt", date)
                        }
                        else -> {
                            val caller = item.optString("callerNumber").ifEmpty { item.optString("msisdn").ifEmpty { item.optString("callingNumber") } }
                            val count = item.optString("missedCallCount").ifEmpty { item.optString("count") }
                            val date = NepalTime.formatFriendlyDateTime(item.optString("callTime").ifEmpty { item.optString("date").ifEmpty { item.optString("lastCallTime") } })
                            Triple(caller.ifEmpty { "Unknown" }, if (count.isNotEmpty()) "${count}x" else "", date)
                        }
                    })
                }
                rows
            },
            onSuccess = { rows ->
                syncStrip.setSyncing(false)
                if (msisdn != null) {
                    val enc = JSONArray()
                    for ((t, r, s) in rows) enc.put(JSONObject().put("t", t).put("r", r).put("s", s))
                    app.store.writeCache(msisdn, cacheKey, JSONObject().put("rows", enc))
                }
                if (loadingView != null && loadingView.parent !== targetBox) return@launch
                renderRows(rows)
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (hasCached) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    if (loadingView != null && loadingView.parent !== targetBox) return@launch
                    targetBox.removeAllViews()
                    targetBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load $label") { loadHistory(tab, targetBox, true) })
                }
            },
        )
    }

    private fun kvLine(k: String, v: String): LinearLayout = Ui.hBox(ctx).apply {
        setPadding(0, Theme.dp(ctx, 8f), 0, Theme.dp(ctx, 8f))
        addView(
            Ui.tv(ctx, k, 13f, Theme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        addView(Ui.tv(ctx, v, 14f, Theme.TEXT_PRIMARY, bold = true))
    }
}
