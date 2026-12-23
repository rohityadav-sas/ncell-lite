package com.ncell.mod.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.SimApi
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
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Lightweight International Roaming countries & live tariff browser. */
class RoamingScreen(app: AppNavigator) : Screen(app) {

    private val regions = linkedMapOf(
        "World Pack" to ("🌏" to "https://www.ncell.com.np/en/individual/data-and-voice/world-pack-28-day/"),
        "America/Europe" to ("🏙️" to "https://www.business.ncell.com.np/en/individual/roaming/7-day-america-and-europe"),
        "SE Asia/ ME" to ("🌇" to "https://www.business.ncell.com.np/en/individual/roaming/7-day-se-asia-and-me-combo")
    )
    private val flags by lazy {
        Locale.getISOCountries().associateBy { Locale("", it).getDisplayCountry(Locale.US).lowercase(Locale.US) }
    }
    private lateinit var listBox: LinearLayout
    private lateinit var syncStrip: SyncStrip
    private var countries: List<JSONObject> = emptyList()
    private var isPrepaid: Boolean = true
    private var query: String = ""

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "International Roaming", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

        val searchWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 10f))
            val pill = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 40f))
                setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 10f), 0)
                addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 17f))
                addView(Ui.spacer(ctx, wDp = 8f))
                addView(EditText(ctx).apply {
                    hint = "Search country or pack..."
                    inputType = InputType.TYPE_CLASS_TEXT
                    textSize = 14f
                    typeface = Theme.font(ctx, FontWeight.REGULAR)
                    setTextColor(Theme.TEXT_PRIMARY)
                    setHintTextColor(Theme.TEXT_MUTED)
                    background = null
                    isSingleLine = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            filter(s?.toString()?.trim().orEmpty())
                        }
                    })
                })
            }
            addView(pill)
        }
        root.addView(searchWrap)

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
        }
        listBox = Ui.vBox(ctx).apply {
            val p = Theme.dp(ctx, 16f)
            setPadding(p, Theme.dp(ctx, 14f), p, Theme.dp(ctx, 24f))
        }
        scroll.addView(listBox)
        root.addView(
            SwipeRefreshView(ctx, scroll) { loadCountries(forceRefresh = true) }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )
        loadCountries()
        return root
    }

    fun filter(text: String) {
        if (query == text) return
        query = text
        if (countries.isNotEmpty()) renderList()
    }

    private fun loadCountries(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val cached = msisdn?.let { app.store.readCache(it, "roaming_countries") }
        val hasCached = cached != null && (cached.optJSONArray("list")?.length() ?: 0) > 0
        if (hasCached) {
            isPrepaid = cached!!.optBoolean("prepaid", true)
            countries = jsonArrayToList(cached.optJSONArray("list"))
            renderList()
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, "roaming_countries", 10 * 60_000L)) {
                syncStrip.setSyncing(false)
                return
            }
        } else {
            listBox.removeAllViews()
            listBox.addView(Ui.spinnerView(ctx, minHeightDp = 220f))
        }
        syncStrip.setSyncing(forceRefresh || hasCached)

        launch(
            work = {
                app.auth.authenticated { acc ->
                    val prof = msisdn?.let { app.store.readCache(it, "profile") } ?: AccountApi.profile(acc)
                    val ratePlan = prof.optJSONObject("subscriberDetail").firstStr("ratePlanId", "ratePlanName")
                    val paidMode = prof.optJSONObject("paymentDetail").str("paidMode")
                    val prepaid = !paidMode.contains("post", ignoreCase = true)
                    prepaid to SimApi.roamingCountries(acc, ratePlan, paidMode)
                }
            },
            onSuccess = { (prepaid, arr) ->
                syncStrip.setSyncing(false)
                isPrepaid = prepaid
                countries = jsonArrayToList(arr)
                if (msisdn != null) {
                    app.store.writeCache(msisdn, "roaming_countries", JSONObject().put("list", arr).put("prepaid", prepaid))
                }
                renderList()
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (countries.isEmpty()) {
                    listBox.removeAllViews()
                    listBox.addView(Ui.errorCard(ctx, err.message ?: "Failed to load roaming countries") { loadCountries() })
                }
            },
        )
    }

    private fun renderList() {
        listBox.removeAllViews()
        val q = query.lowercase(Locale.US)
        val priority = listOf("India", "China", "Qatar",
            "United Arab Emirates", "United States", "United Kingdom")
        val filtered = if (q.isEmpty()) {
            countries.sortedBy { c ->
                val name = c.firstStr("countryName", "name")
                priority.indexOfFirst { it.equals(name, true) }.takeIf { it >= 0 } ?: priority.size
            }
        } else {
            countries.filter { c ->
                c.firstStr("countryName", "name", "countryCode").lowercase(Locale.US).contains(q)
            }
        }
        val packs = regions.filterKeys { name -> name.contains(q, true) &&
            countries.none { it.firstStr("countryName", "name").equals(name, true) } }
        if (filtered.isEmpty() && packs.isEmpty()) {
            listBox.addView(Ui.emptyView(ctx, "No countries found"))
            return
        }
        if (q.isEmpty()) {
            listBox.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, Theme.LAVENDER_BG, 14f, Theme.CARD_BORDER, 1f)
                val pad = Theme.dp(ctx, 14f)
                setPadding(pad, Theme.dp(ctx, 13f), pad, Theme.dp(ctx, 13f))
                addView(Ui.vBox(ctx).apply {
                    addView(Ui.tv(ctx, "Roaming Activation", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                    addView(Ui.spacer(ctx, 3f))
                    addView(Ui.tv(ctx, "Activate for India; auto-activated in other supported countries", 12.5f, Theme.TEXT_SECONDARY))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(Ui.spacer(ctx, wDp = 10f))
                addView(Ui.primaryButton(ctx, "Activate", Theme.PURPLE, 10f, 34f) {
                    openNcellPage(app, "International Roaming", "roaming/ncell-roaming")
                }.apply {
                    textSize = 12.5f
                    setPadding(Theme.dp(ctx, 14f), 0, Theme.dp(ctx, 14f), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 34f))
                })
            })
            listBox.addView(Ui.spacer(ctx, 18f))
            listBox.addView(Ui.tv(ctx, "Top Destinations", 15.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
            listBox.addView(Ui.spacer(ctx, 10f))
        }
        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 12f, borderColor = 0xFFE6E6E6.toInt(), padDp = 1.1f, elevationDp = 0f)
        fun destination(name: String, icon: String?, iso: String? = null, onTap: () -> Unit) {
            if (card.childCount > 0) card.addView(Ui.hDivider(ctx, 0xFFF2F2F6.toInt()))
            card.addView(Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f))
                val pad = Theme.dp(ctx, 13.1f)
                setPadding(pad, 0, Theme.dp(ctx, 13.5f), 0)
                minimumHeight = Theme.dp(ctx, 55.3f)
                setOnClickListener { onTap() }
                addView(Ui.tv(ctx, name, 14.4f, 0xFF202124.toInt()), LinearLayout.LayoutParams(0,-2,1f))
                if (iso in flatFlags) {
                    addView(DestinationFlag(ctx, iso.orEmpty()), LinearLayout.LayoutParams(Theme.dp(ctx, 26.6f), Theme.dp(ctx, 17.5f)))
                } else if (icon != null) addView(Ui.tv(ctx, icon, 24f))
                else addView(Ui.iconView(ctx, IconType.GLOBE, Theme.PURPLE, 24f))
            })
        }
        for ((name, pack) in packs) {
            destination(name, pack.first) {
                openInAppUrl(app, name, pack.second)
            }
        }
        for (c in filtered) {
            val id = c.firstStr("countryId", "id")
            val name = c.firstStr("countryName", "name").ifEmpty { id }
            val code = c.firstStr("isoCode", "countryCode").uppercase(Locale.US)
            val iso = flags[name.lowercase(Locale.US)] ?: code.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
            val flag = iso?.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }?.joinToString("")
            destination(name, flag, iso) { openRates(id, name) }
        }
        listBox.addView(card)
    }

    private fun openRates(countryId: String, countryName: String) {
        if (countryId.isEmpty()) return openNcellPage(app, countryName, "roaming/ncell-roaming")
        launchWithLoader(
            work = { app.auth.authenticated { SimApi.roamingRates(it, countryId, isPrepaid) } },
            onSuccess = { resp ->
                val rows = ArrayList<Pair<String, String>>()
                val target = resp.optJSONObject("roamingRate")
                    ?: resp.optJSONObject("roamingRatePrepaid")
                    ?: resp.optJSONObject("roamingRatePostpaid")
                    ?: resp
                val keys = target.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k == "responseHeader") continue
                    val v = target.opt(k)
                    if (v != null && v !== JSONObject.NULL && v !is JSONObject && v !is JSONArray) {
                        val s = v.toString().trim()
                        if (s.isNotEmpty()) {
                            val nice = k.replace(Regex("([a-z])([A-Z])"), "$1 $2")
                                .replaceFirstChar { it.uppercase() }
                            rows.add(nice to s)
                        }
                    }
                }
                app.showBottomSheet("$countryName Rates", lightBackdrop = true) { _ ->
                    ScrollView(ctx).apply {
                        isVerticalScrollBarEnabled = false
                        addView(
                            Ui.vBox(ctx).apply {
                                val hp = Theme.dp(ctx, 20f)
                                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 24f))
                                if (rows.isEmpty()) {
                                    addView(Ui.tv(ctx, "No standard roaming rates returned for $countryName.", 14.5f, Theme.TEXT_SECONDARY))
                                } else {
                                    for ((idx, pair) in rows.withIndex()) {
                                        if (idx > 0) addView(Ui.hDivider(ctx))
                                        addView(
                                            Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                                setPadding(0, Theme.dp(ctx, 11f), 0, Theme.dp(ctx, 11f))
                                                addView(
                                                    Ui.tv(ctx, pair.first, 13.5f, Theme.TEXT_SECONDARY).apply {
                                                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                                    },
                                                )
                                                addView(Ui.tv(ctx, pair.second, 14f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            },
            onError = { err -> Ui.toast(ctx, err.message ?: "Failed to load roaming rates") },
        )
    }

    private fun jsonArrayToList(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }
}

private val flatFlags = setOf("IN", "CN", "QA", "AE", "US", "GB")

/** Rectangular flags for the first six destinations. Other countries use their Unicode flag. */
private class DestinationFlag(ctx: Context, private val iso: String) : View(ctx) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 30f, height / 20f)
        fun rect(x: Float, y: Float, right: Float, bottom: Float, color: Int) {
            brush.color = color
            canvas.drawRect(x, y, right, bottom, brush)
        }
        when (iso) {
            "IN" -> {
                rect(0f, 0f, 30f, 6.7f, 0xFFFF9933.toInt())
                rect(0f, 13.3f, 30f, 20f, 0xFF138808.toInt())
                brush.color = 0xFF24248F.toInt()
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = .35f
                canvas.drawCircle(15f, 10f, 2.9f, brush)
                brush.strokeWidth = .15f
                repeat(12) {
                    canvas.drawLine(15f, 7.1f, 15f, 12.9f, brush)
                    canvas.rotate(15f, 15f, 10f)
                }
                brush.style = Paint.Style.FILL
            }
            "AE" -> {
                rect(0f, 0f, 30f, 6.7f, 0xFF009639.toInt())
                rect(0f, 13.3f, 30f, 20f, Color.BLACK)
                rect(0f, 0f, 7.5f, 20f, 0xFFD60B2A.toInt())
            }
            "QA" -> {
                brush.color = 0xFF771A38.toInt()
                path.reset()
                path.moveTo(30f, 0f)
                path.lineTo(10f, 0f)
                repeat(9) {
                    path.lineTo(13.5f, (it + .5f) * 20 / 9)
                    path.lineTo(10f, (it + 1f) * 20 / 9)
                }
                path.lineTo(30f, 20f)
                path.close()
                canvas.drawPath(path, brush)
            }
            "CN" -> {
                rect(0f, 0f, 30f, 20f, 0xFFDE2910.toInt())
                brush.color = 0xFFFFDE00.toInt()
                path.reset()
                path.moveTo(5f, 2f)
                repeat(5) {
                    val theta = (it + 1) * Math.PI * .8
                    path.lineTo(5f + 3f * kotlin.math.sin(theta).toFloat(), 5f - 3f * kotlin.math.cos(theta).toFloat())
                }
                path.fillType = Path.FillType.WINDING
                canvas.drawPath(path, brush)
                repeat(4) { canvas.drawCircle(if (it == 0 || it == 3) 10f else 12f, 2f + it * 2.4f, .75f, brush) }
            }
            "US" -> {
                repeat(7) { rect(0f, 40f * it / 13, 30f, (40f * it + 20f) / 13, 0xFFED1820.toInt()) }
                rect(0f, 0f, 15f, 140f / 13, 0xFF151594.toInt())
                brush.color = Color.WHITE
                repeat(9) { row ->
                    repeat(6 - row % 2) { col ->
                        canvas.drawCircle(1.25f + col * 2.5f + row % 2 * 1.25f, 1f + row * 1.1f, .31f, brush)
                    }
                }
            }
            "GB" -> {
                rect(0f, 0f, 30f, 20f, 0xFF00247D.toInt())
                repeat(2) { layer ->
                    val red = layer == 1
                    brush.color = if (red) 0xFFCF142B.toInt() else Color.WHITE
                    brush.strokeWidth = if (red) 1.25f else 4f
                    canvas.drawLine(0f, 0f, 30f, 20f, brush)
                    canvas.drawLine(0f, 20f, 30f, 0f, brush)
                }
                brush.color = Color.WHITE
                brush.strokeWidth = 6f
                canvas.drawLine(15f, 0f, 15f, 20f, brush)
                canvas.drawLine(0f, 10f, 30f, 10f, brush)
                brush.color = 0xFFCF142B.toInt()
                brush.strokeWidth = 3.5f
                canvas.drawLine(15f, 0f, 15f, 20f, brush)
                canvas.drawLine(0f, 10f, 30f, 10f, brush)
            }
        }
    }
}
