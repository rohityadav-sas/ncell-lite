package com.ncell.mod.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.SimApi
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONObject

/** Instant-opening 1:1 PIN/PUK screen reading pinPukDetails from cached profile + on-demand instructions. */
class PinPukScreen(
    app: AppNavigator,
    private var profile: JSONObject? = null,
) : Screen(app) {

    private lateinit var codesContainer: LinearLayout
    private var cachedInstructions: JSONObject? = null

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "PIN/PUK", onBack = { app.pop() }))
        root.addView(Ui.hDivider(ctx))

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = Ui.vBox(ctx).apply {
            val hp = Theme.dp(ctx, 14f)
            setPadding(hp, Theme.dp(ctx, 16f), hp, Theme.dp(ctx, 28f))
        }
        codesContainer = Ui.vBox(ctx)
        body.addView(codesContainer)
        body.addView(Ui.spacer(ctx, 16f))

        // "How to change PIN/PUK" card matching original PinPukScreen bottom action
        val howToBtn = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
            elevation = Theme.dpF(ctx, 1.2f)
            Ui.applySoftShadow(this)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 15f), Theme.dp(ctx, 14f), Theme.dp(ctx, 15f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { openInstructions() }
            addView(Ui.iconView(ctx, IconType.INFO, Theme.PURPLE, 20f))
            addView(Ui.spacer(ctx, wDp = 12f))
            addView(
                Ui.tv(ctx, "How to change PIN/PUK", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(Ui.iconView(ctx, IconType.CHEVRON_RIGHT, Theme.TEXT_SECONDARY, 16f))
        }
        body.addView(howToBtn)

        scroll.addView(body)
        root.addView(scroll)

        val msisdn = app.store.activeMsisdnHint()
        if (profile == null && msisdn != null) {
            profile = app.store.readCache(msisdn, "profile")
        }
        if (msisdn != null) {
            cachedInstructions = app.store.readCache(msisdn, "pin_puk_instructions")
        }

        val hasDetails = profile?.optJSONObject("pinPukDetails") != null
        renderCodes()
        if (!hasDetails) {
            refreshProfile()
        }
        return root
    }

    private fun refreshProfile() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        launchWithLoader(
            work = { app.auth.authenticated { AccountApi.profile(it) } },
            onSuccess = { prof ->
                profile = prof
                app.store.writeCache(msisdn, "profile", prof)
                renderCodes()
            },
            onError = { err ->
                if (profile?.optJSONObject("pinPukDetails") == null) {
                    codesContainer.removeAllViews()
                    codesContainer.addView(Ui.errorCard(ctx, err.message ?: "Failed to load PIN/PUK details") { refreshProfile() })
                } else {
                    Ui.toast(ctx, err.message ?: "Failed to load PIN/PUK details")
                }
            },
        )
    }

    private fun renderCodes() {
        codesContainer.removeAllViews()
        val details = profile?.optJSONObject("pinPukDetails")
        val items = listOf(
            Triple("PIN 1", "PIN1", details.str("pin1")),
            Triple("PIN 2", "PIN2", details.str("pin2")),
            Triple("PUK 1", "PUK1", details.str("puk1")),
            Triple("PUK 2", "PUK2", details.str("puk2")),
        )
        val card = Ui.card(ctx, fill = Theme.WHITE, radiusDp = 14f, borderColor = 0xFFEFEFF2.toInt(), padDp = 6f, elevationDp = 1.2f)
        for ((idx, triple) in items.withIndex()) {
            val (label, copyTag, value) = triple
            if (idx > 0) {
                card.addView(
                    Ui.hDivider(ctx, 0xFFF0F0F4.toInt()).apply {
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            marginStart = Theme.dp(ctx, 14f)
                            marginEnd = Theme.dp(ctx, 14f)
                        }
                    },
                )
            }
            val displayVal = value.ifEmpty { "N/A" }
            val row = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 10f))
                setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 14f), Theme.dp(ctx, 10f), Theme.dp(ctx, 14f))
                isClickable = value.isNotEmpty()
                setOnClickListener { if (value.isNotEmpty()) copyValue(copyTag, value) }

                val col = Ui.vBox(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(Ui.tv(ctx, label, 13f, Theme.TEXT_SECONDARY))
                    addView(Ui.spacer(ctx, 4f))
                    addView(Ui.tv(ctx, displayVal, 17f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD))
                }
                addView(col)

                if (value.isNotEmpty()) {
                    val copyBtn = FrameLayout(ctx).apply {
                        val sz = Theme.dp(ctx, 36f)
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        background = Theme.ripple(Theme.roundRect(ctx, Theme.LAVENDER_BG, 9f))
                        isClickable = true
                        Ui.attachPressScale(this)
                        setOnClickListener { copyValue(copyTag, value) }
                        addView(
                            Ui.iconView(ctx, IconType.COPY, Theme.PURPLE, 18f),
                            FrameLayout.LayoutParams(Theme.dp(ctx, 18f), Theme.dp(ctx, 18f), Gravity.CENTER),
                        )
                    }
                    addView(copyBtn)
                }
            }
            card.addView(row)
        }
        codesContainer.addView(card)
        Anim.animateList(codesContainer)
    }

    private fun copyValue(tag: String, value: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(tag, value))
        Ui.toast(ctx, "$tag is copied")
    }

    private fun openInstructions() {
        val cached = cachedInstructions
        if (cached != null) {
            showInstructionsSheet(cached)
            return
        }
        val msisdn = app.store.activeMsisdnHint()
        launchWithLoader(
            work = { app.auth.authenticated { SimApi.pinPukInstructions(it) } },
            onSuccess = { resp ->
                cachedInstructions = resp
                if (msisdn != null) app.store.writeCache(msisdn, "pin_puk_instructions", resp)
                showInstructionsSheet(resp)
            },
            onError = { err ->
                Ui.toast(ctx, err.message ?: "Failed to load PIN/PUK instructions")
            },
        )
    }

    private fun showInstructionsSheet(data: JSONObject) {
        val titleObj = data.optJSONObject("uploadedTitleDetail")
        val title = titleObj.firstStr("contentEnglish", "contentNepali").ifEmpty { "How to change PIN/PUK" }
        val list = data.optJSONArray("uploadedInstructionsList")
        val steps = ArrayList<String>(list?.length() ?: 0)
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val txt = item.firstStr("contentEnglish", "contentNepali").trim()
                if (txt.isNotEmpty()) steps.add(txt)
            }
        }
        app.showBottomSheet(title, lightBackdrop = true) { _ ->
            ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addView(
                    Ui.vBox(ctx).apply {
                        val hp = Theme.dp(ctx, 20f)
                        setPadding(hp, Theme.dp(ctx, 16f), hp, Theme.dp(ctx, 24f))
                        if (steps.isEmpty()) {
                            addView(Ui.tv(ctx, "No instructions available.", 14.5f, Theme.TEXT_SECONDARY))
                        } else {
                            for ((i, step) in steps.withIndex()) {
                                if (i > 0) addView(Ui.spacer(ctx, 12f))
                                addView(
                                    Ui.hBox(ctx, Gravity.TOP).apply {
                                        addView(
                                            Ui.tv(ctx, "${i + 1}.", 14.5f, Theme.PURPLE, weight = FontWeight.SEMIBOLD).apply {
                                                layoutParams = LinearLayout.LayoutParams(
                                                    Theme.dp(ctx, 24f),
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                )
                                            },
                                        )
                                        addView(
                                            Ui.tv(ctx, step, 14.5f, Theme.TEXT_PRIMARY).apply {
                                                setLineSpacing(Theme.dpF(ctx, 3f), 1f)
                                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                            },
                                        )
                                    },
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
