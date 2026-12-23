package com.ncell.mod.ui.screens

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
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
import com.ncell.mod.ui.addCards
import org.json.JSONObject
import java.util.Locale

/** Clean, searchable Ncell Centres screen with city/address previews and details sheet. */
class CentersScreen(app: AppNavigator) : Screen(app) {

    private lateinit var scroll: ScrollView
    private lateinit var syncStrip: SyncStrip
    private lateinit var listBox: LinearLayout
    private lateinit var clearBtn: View
    private var allCenters: List<JSONObject> = emptyList()
    private var query = ""

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "Ncell Centres", onBack = { app.pop() }))
        syncStrip = Ui.syncStrip(ctx)
        root.addView(syncStrip)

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
            hint = "Search city, district, or centre..."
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
                    query = s?.toString()?.trim().orEmpty()
                    clearBtn.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                    renderList()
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

        scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        listBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 12f), Theme.dp(ctx, 15f), Theme.dp(ctx, 24f))
        }
        scroll.addView(listBox)
        root.addView(
            SwipeRefreshView(ctx, scroll) { loadCenters(forceRefresh = true) }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )

        loadCenters()
        return root
    }

    private fun loadCenters(forceRefresh: Boolean = false) {
        val msisdn = app.store.activeMsisdnHint()
        val cacheKey = "ncell_centers"
        if (allCenters.isEmpty() && msisdn != null) {
            app.store.readCache(msisdn, cacheKey)?.optJSONArray("items")?.let { arr ->
                val list = ArrayList<JSONObject>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                allCenters = list.sortedBy { centerName(it).lowercase(Locale.US) }
            }
        }
        val hasCached = allCenters.isNotEmpty()
        if (hasCached) {
            renderList()
            if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, cacheKey, 10 * 60_000L)) {
                syncStrip.setSyncing(false)
                return
            }
        } else {
            listBox.removeAllViews()
            listBox.addView(Ui.spinnerView(ctx, minHeightDp = 240f))
        }
        syncStrip.setSyncing(forceRefresh || hasCached)
        launch(
            work = { app.auth.authenticated { SimApi.centers(it) } },
            onSuccess = { arr ->
                syncStrip.setSyncing(false)
                if (msisdn != null) app.store.writeCache(msisdn, cacheKey, JSONObject().put("items", arr))
                val list = ArrayList<JSONObject>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                allCenters = list.sortedBy { centerName(it).lowercase(Locale.US) }
                renderList()
            },
            onError = { err ->
                syncStrip.setSyncing(false)
                if (hasCached) {
                    if (forceRefresh) Ui.toast(ctx, err.message ?: "Refresh failed")
                } else {
                    listBox.removeAllViews()
                    listBox.addView(Ui.errorCard(ctx, err.message ?: "Unable to load centres") { loadCenters(true) })
                }
            },
        )
    }

    private fun centerName(c: JSONObject): String =
        c.firstStr("locationName", "centerName", "name", "city", "district").ifEmpty { "Ncell Centre" }

    private fun centerAddr(c: JSONObject, name: String): String =
        listOf(c.firstStr("address", "street"), c.firstStr("city", "district"))
            .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
            .distinct()
            .joinToString(", ")

    private fun renderList() {
        listBox.removeAllViews()
        if (allCenters.isEmpty()) {
            listBox.addView(Ui.emptyView(ctx, "No Ncell Centres available."))
            return
        }
        val q = query.lowercase(Locale.US)
        val filtered = if (q.isEmpty()) allCenters else allCenters.filter { c ->
            val name = centerName(c)
            name.lowercase(Locale.US).contains(q) ||
                centerAddr(c, name).lowercase(Locale.US).contains(q) ||
                c.firstStr("city", "district").lowercase(Locale.US).contains(q)
        }
        if (filtered.isEmpty()) {
            listBox.addView(Ui.emptyView(ctx, "No centres matching \"$query\""))
            return
        }
        listBox.addCards(filtered, 10f) { c ->
            val name = centerName(c)
            val addr = centerAddr(c, name)
            val hours = c.firstStr("openingHours", "workingHours", "hours")
            val sub = addr.ifEmpty { hours }

            Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
                elevation = Theme.dpF(ctx, 0.8f)
                setPadding(Theme.dp(ctx, 13f), Theme.dp(ctx, 13f), Theme.dp(ctx, 12f), Theme.dp(ctx, 13f))
                isClickable = true
                Ui.attachPressScale(this)
                setOnClickListener { showCenterSheet(c, name) }

                val sz = Theme.dp(ctx, 38f)
                addView(
                    FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        background = Theme.roundRect(ctx, 0xFFF4EEFA.toInt(), 10f)
                        val isz = Theme.dp(ctx, 18f)
                        addView(
                            Ui.iconView(ctx, IconType.LOCATION, Theme.PURPLE, 18f, 1.7f),
                            FrameLayout.LayoutParams(isz, isz, Gravity.CENTER),
                        )
                    },
                )
                addView(Ui.spacer(ctx, wDp = 12f))
                addView(
                    Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(Ui.tv(ctx, name, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1))
                        if (sub.isNotEmpty()) {
                            addView(Ui.spacer(ctx, 2.5f))
                            addView(Ui.tv(ctx, sub, 12.5f, Theme.TEXT_SECONDARY, maxLines = 1))
                        }
                    },
                )
                addView(Ui.spacer(ctx, wDp = 6f))
                addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_MUTED, 15f, 1.7f))
            }
        }
    }

    private fun showCenterSheet(c: JSONObject, name: String) {
        val addr = centerAddr(c, name)
        val hours = c.firstStr("openingHours", "workingHours", "hours")
        val phone = c.firstStr("telephoneNumber", "contactNumber", "phone", "mobile")
        val lat = c.str("latitude")
        val lng = c.str("longitude")

        app.showBottomSheet(name) { dismiss ->
            Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 14f), hp, Theme.dp(ctx, 22f))

                val infoCard = Ui.vBox(ctx).apply {
                    background = Theme.roundRect(ctx, 0xFFF8F6FC.toInt(), 14f, 0xFFECE3F5.toInt(), 1f)
                    setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 12f), Theme.dp(ctx, 14f), Theme.dp(ctx, 12f))
                    var added = false
                    fun detailRow(label: String, value: String) {
                        if (value.isEmpty()) return
                        if (added) addView(Ui.spacer(ctx, 10f))
                        added = true
                        addView(Ui.tv(ctx, label, 11.5f, Theme.TEXT_MUTED, weight = FontWeight.SEMIBOLD))
                        addView(Ui.spacer(ctx, 2f))
                        addView(Ui.tv(ctx, value, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM))
                    }
                    detailRow("ADDRESS", addr.ifEmpty { name })
                    detailRow("OPENING HOURS", hours)
                    detailRow("CONTACT", phone)
                }
                addView(infoCard)

                val hasPhone = phone.isNotEmpty()
                val hasGeo = lat.isNotEmpty() && lng.isNotEmpty()
                if (hasPhone || hasGeo) {
                    addView(Ui.spacer(ctx, 16f))
                    val btnRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL)
                    if (hasPhone) {
                        val callBtn = Ui.primaryButton(ctx, "Call Centre", if (hasGeo) 0xFFEDE2F8.toInt() else Theme.PURPLE, 12f, 46f) {
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                            } catch (_: Throwable) {
                                Ui.toast(ctx, "No dialer available")
                            }
                        }.apply {
                            if (hasGeo) setTextColor(Theme.PURPLE)
                            layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        }
                        btnRow.addView(callBtn)
                        if (hasGeo) btnRow.addView(Ui.spacer(ctx, wDp = 10f))
                    }
                    if (hasGeo) {
                        val mapBtn = Ui.primaryButton(ctx, "Directions", Theme.PURPLE, 12f, 46f) {
                            dismiss()
                            try {
                                val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(name)})")
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
                            } catch (_: Throwable) {
                                Ui.toast(ctx, "No maps app installed")
                            }
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                        }
                        btnRow.addView(mapBtn)
                    }
                    addView(btnRow)
                }
            }
        }
    }
}
