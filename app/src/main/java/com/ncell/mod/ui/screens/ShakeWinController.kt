package com.ncell.mod.ui.screens

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.firstStr
import com.ncell.mod.core.str
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Pure-Kotlin Shake & Win controller (button-triggered, no accelerometer overhead):
 * fetches `/v1.0/query/product/shake-offers`, resolves deeplink-backed offers via
 * `/v1.0/query/product/display`, and presents an interactive claim & reward sheet.
 */
class ShakeWinController(
    private val host: Screen,
    private val app: AppNavigator,
    private val onOfferClaimed: () -> Unit,
) {

    private val ctx = app.ctx
    private var sheetOpen = false
    private var sheetBody: LinearLayout? = null
    private var sheetDismiss: (() -> Unit)? = null
    private var activeOffers: List<ShakeOffer> = emptyList()
    private var currentOffer: ShakeOffer? = null
    private var claimBtnWrap: FrameLayout? = null
    private var claimBtnLabel: TextView? = null
    private var claimBtnSpinner: android.widget.ProgressBar? = null
    private var nextOfferBtn: View? = null
    private var loading = false
    private var claiming = false

    private val timerHandler = Handler(Looper.getMainLooper())
    private var countdownTick: Runnable? = null

    private data class ShakeOffer(
        val id: String,
        val title: String,
        val description: String,
        val originalPrice: Double?,
        val offerPrice: Double,
        val validity: String,
        val expiryEpochMs: Long?,
        val deeplink: String,
        val fromDeeplink: Boolean,
        val deeplinkLinkId: String,
        val deeplinkClickId: String,
        val pkg: JSONObject?,
    )

    fun stop() {
        stopCountdown()
    }

    fun openSheet() {
        if (sheetOpen) return
        sheetOpen = true
        claiming = false

        app.showBottomSheet("Shake & Win") { dismiss ->
            sheetDismiss = {
                stopCountdown()
                sheetOpen = false
                sheetBody = null
                sheetDismiss = null
                dismiss()
            }
            val scroll = ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        stopCountdown()
                        sheetOpen = false
                        sheetBody = null
                        sheetDismiss = null
                    }
                })
            }
            val body = Ui.vBox(ctx).apply {
                val hp = Theme.dp(ctx, 20f)
                setPadding(hp, Theme.dp(ctx, 8f), hp, Theme.dp(ctx, 20f))
            }
            sheetBody = body
            scroll.addView(body)
            loadOffers(forceRefresh = false)
            scroll
        }
    }

    private fun prefs() =
        ctx.applicationContext.getSharedPreferences("ncell_mod_prefs", Context.MODE_PRIVATE)

    private fun blockedIds(msisdn: String): MutableSet<String> {
        val raw = prefs().getString("shake_blocked_$msisdn", null) ?: return HashSet()
        val now = System.currentTimeMillis()
        val out = HashSet<String>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (obj.optLong(k, 0L) > now) out.add(k)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun markBlocked(msisdn: String, id: String) {
        if (id.isEmpty()) return
        val now = System.currentTimeMillis()
        val obj = try {
            JSONObject(prefs().getString("shake_blocked_$msisdn", "{}") ?: "{}")
        } catch (_: Throwable) {
            JSONObject()
        }
        val clean = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val exp = obj.optLong(k, 0L)
            if (exp > now) clean.put(k, exp)
        }
        clean.put(id, now + 24L * 60L * 60L * 1000L)
        prefs().edit().putString("shake_blocked_$msisdn", clean.toString()).apply()
    }

    private fun viewedIds(msisdn: String): MutableSet<String> {
        val set = prefs().getStringSet("shake_viewed_$msisdn", null) ?: return HashSet()
        return HashSet(set)
    }

    private fun saveViewed(msisdn: String, ids: Set<String>) {
        prefs().edit().putStringSet("shake_viewed_$msisdn", HashSet(ids)).apply()
    }

    private fun parseOffersResponse(resp: JSONObject): List<ShakeOffer> {
        val ttlRaw = resp.optLong("notificationTTL", 0L)
        val ttlSec = when {
            ttlRaw <= 0L -> 0L
            ttlRaw > 86_400L -> ttlRaw / 1000L
            ttlRaw <= 180L -> ttlRaw * 60L
            else -> ttlRaw
        }
        val arr = resp.optJSONArray("availableShakeOffers")
            ?: resp.optJSONArray("shakeOffersList")
            ?: resp.optJSONArray("shakeOffers")
            ?: resp.optJSONObject("payload")?.let {
                it.optJSONArray("availableShakeOffers") ?: it.optJSONArray("shakeOffersList")
            }
            ?: JSONArray()

        val out = ArrayList<ShakeOffer>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            out.add(parseOfferItem(item, i, ttlSec))
        }
        return out
    }

    private fun parseOfferItem(item: JSONObject, index: Int, ttlSec: Long): ShakeOffer {
        val rawPkg = item.optJSONObject("queryDataPackage")
        val dispObj = rawPkg?.optJSONObject("displayInfo")
            ?: rawPkg?.optJSONArray("displayInfo")?.optJSONObject(0)
        val id = item.firstStr("shakeOfferId", "id")
            .ifEmpty { rawPkg?.optJSONObject("techInfo").str("subscriptionCode") }
            .ifEmpty { "shake_$index" }
        val title = item.firstStr("offerTitle", "title")
            .ifEmpty { dispObj.str("displayName") }
            .ifEmpty { rawPkg?.firstStr("ncellName", "productName").orEmpty() }
            .ifEmpty { "Surprise Offer" }
        val desc = item.str("description")
            .ifEmpty { dispObj.str("description") }
            .ifEmpty { rawPkg?.str("description").orEmpty() }
        val origPrice = rawPkg?.optJSONArray("productOfferingPriceList")?.optJSONObject(0)
            ?.opt("price")?.toString()?.toDoubleOrNull()
            ?: rawPkg?.optJSONObject("productOfferingPrice")?.opt("price")?.toString()?.toDoubleOrNull()
            ?: item.firstStr("originalPrice", "price").toDoubleOrNull()
        val discPrice = item.opt("discountedPrice")?.toString()?.trim()?.toDoubleOrNull()
            ?: item.opt("offerAmount")?.toString()?.trim()?.toDoubleOrNull()
        val offerPrice = discPrice ?: origPrice ?: 0.0
        val normalizedPkg = rawPkg?.let { normalizePackage(it, title, desc, offerPrice) }
        val validity = normalizedPkg?.let { PacksScreen.packValidity(it) }.orEmpty()
        val expRaw = item.firstStr("expiryTime", "offerEndDate")
        val expMs = parseExpiryEpoch(expRaw, ttlSec)
        val deeplink = item.str("deeplink")
        val fromDeeplink = item.optBoolean("_fromDeeplink", false) || (rawPkg == null && deeplink.isNotEmpty())
        val linkId = item.str("_deeplinkLinkId")
        val clickId = item.str("_deeplinkClickId")
        return ShakeOffer(
            id = id,
            title = PacksScreen.cleanPackTitle(JSONObject().put("ncellName", title)),
            description = desc,
            originalPrice = origPrice?.takeIf { it > offerPrice },
            offerPrice = offerPrice,
            validity = validity,
            expiryEpochMs = expMs,
            deeplink = deeplink,
            fromDeeplink = fromDeeplink,
            deeplinkLinkId = linkId,
            deeplinkClickId = clickId,
            pkg = normalizedPkg,
        )
    }

    /** Enriches deeplink-backed Shake offers (where queryDataPackage is null) with live product details. */
    private fun enrichOffersIfNeeded(resp: JSONObject): JSONObject {
        val arr = resp.optJSONArray("availableShakeOffers")
            ?: resp.optJSONArray("shakeOffersList")
            ?: return resp
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val existingPkg = item.optJSONObject("queryDataPackage")
            val hasCode = existingPkg?.optJSONObject("techInfo").str("subscriptionCode").isNotEmpty()
            if (hasCode) continue
            val dl = item.str("deeplink")
            if (dl.isEmpty()) continue
            val resolved = try { AccountApi.resolveProductDeeplink(dl) } catch (_: Throwable) { null } ?: continue
            val product = try {
                app.auth.authenticated { AccountApi.productByCode(it, resolved.productCode) }
            } catch (_: Throwable) {
                null
            } ?: continue
            item.put("queryDataPackage", product)
            item.put("_fromDeeplink", true)
            if (resolved.linkId.isNotEmpty()) item.put("_deeplinkLinkId", resolved.linkId)
            if (resolved.clickId.isNotEmpty()) item.put("_deeplinkClickId", resolved.clickId)
        }
        return resp
    }

    private fun parseExpiryEpoch(raw: String, ttlSec: Long): Long? {
        if (raw.isNotEmpty()) {
            val num = raw.toLongOrNull()
            if (num != null && num > 0L) {
                return when {
                    num > 1_000_000_000_000L -> num
                    num > 1_000_000_000L -> num * 1000L
                    else -> System.currentTimeMillis() + num * 1000L
                }
            }
            NepalTime.parseDate(raw)?.let { return it.time }
        }
        return if (ttlSec > 0L) System.currentTimeMillis() + ttlSec * 1000L else null
    }

    private fun normalizePackage(pkg: JSONObject, title: String, desc: String, offerPrice: Double): JSONObject {
        val copy = try { JSONObject(pkg.toString()) } catch (_: Throwable) { JSONObject() }
        if (copy.optJSONObject("displayInfo") == null) {
            val firstDisp = copy.optJSONArray("displayInfo")?.optJSONObject(0)
            copy.put("displayInfo", JSONObject().apply {
                put("displayName", firstDisp?.optString("displayName").orEmpty().ifEmpty { title })
                put("description", firstDisp?.optString("description").orEmpty().ifEmpty { desc })
                firstDisp?.optString("offerName")?.takeIf { it.isNotBlank() }?.let { put("offerName", it) }
            })
        }
        if (copy.optJSONObject("productOfferingPrice") == null) {
            val listPrice = copy.optJSONArray("productOfferingPriceList")?.optJSONObject(0)?.opt("price")?.toString()
            copy.put("productOfferingPrice", JSONObject().apply {
                put("price", listPrice?.takeIf { it.isNotBlank() } ?: formatPrice(offerPrice))
                put("priceUom", "NPR")
            })
        }
        if (copy.optString("ncellName").isBlank()) copy.put("ncellName", title)
        return copy
    }

    private fun pickOffer(offers: List<ShakeOffer>, excludeId: String? = null): ShakeOffer? {
        val msisdn = app.store.activeMsisdnHint() ?: return offers.firstOrNull()
        val blocked = blockedIds(msisdn)
        val eligible = offers.filter { it.id !in blocked }
        if (eligible.isEmpty()) return null
        val viewed = viewedIds(msisdn)
        var pool = eligible.filter { it.id !in viewed && it.id != excludeId }
        if (pool.isEmpty()) {
            viewed.clear()
            pool = eligible.filter { it.id != excludeId }.ifEmpty { eligible }
        }
        val picked = pool[Random.nextInt(pool.size)]
        viewed.add(picked.id)
        saveViewed(msisdn, viewed)
        return picked
    }

    private fun loadOffers(forceRefresh: Boolean) {
        val msisdn = app.store.activeMsisdnHint()
        if (!forceRefresh && msisdn != null && app.store.isFresh(msisdn, CACHE_KEY, CACHE_TTL_MS)) {
            app.store.readCache(msisdn, CACHE_KEY)?.let { cached ->
                val parsed = parseOffersResponse(cached)
                val needsEnrich = parsed.any {
                    (it.pkg == null || (it.fromDeeplink && it.deeplinkLinkId.isEmpty())) && it.deeplink.isNotEmpty()
                }
                if (!needsEnrich && parsed.isNotEmpty()) {
                    activeOffers = parsed
                    val picked = pickOffer(parsed)
                    if (picked != null) {
                        currentOffer = picked
                        renderOffer(picked, animateIn = true)
                        return
                    }
                }
            }
        }
        if (loading) return
        loading = true
        renderLoading()
        host.launch(
            work = {
                val raw = app.auth.authenticated { AccountApi.shakeOffers(it) }
                enrichOffersIfNeeded(raw)
            },
            onSuccess = { resp ->
                loading = false
                if (msisdn != null) app.store.writeCache(msisdn, CACHE_KEY, resp)
                val parsed = parseOffersResponse(resp)
                activeOffers = parsed
                if (!sheetOpen) return@launch
                val picked = pickOffer(parsed)
                if (picked != null) {
                    currentOffer = picked
                    renderOffer(picked, animateIn = true)
                } else {
                    currentOffer = null
                    val allClaimed = parsed.isNotEmpty()
                    renderEmpty(
                        title = if (allClaimed) "All caught up!" else "No offers right now",
                        message = if (allClaimed) {
                            "You've already claimed today's Shake & Win offer."
                        } else {
                            "No Shake & Win offers available."
                        },
                        allClaimed = allClaimed,
                    )
                }
            },
            onError = { err ->
                loading = false
                if (!sheetOpen) return@launch
                renderEmpty(
                    title = "Couldn't load offers",
                    message = err.message ?: "Please check your connection and try again.",
                    allClaimed = false,
                )
            },
        )
    }

    private fun cycleNextOffer() {
        if (loading || claiming || !sheetOpen) return
        if (activeOffers.isEmpty()) {
            loadOffers(forceRefresh = true)
            return
        }
        val next = pickOffer(activeOffers, excludeId = currentOffer?.id)
        if (next != null) {
            currentOffer = next
            renderOffer(next, animateIn = true)
        } else {
            renderEmpty(
                title = "All caught up!",
                message = "You've already claimed today's Shake & Win offer.",
                allClaimed = true,
            )
        }
    }

    private fun renderLoading() {
        stopCountdown()
        val body = sheetBody ?: return
        body.removeAllViews()
        body.addView(
            Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(0, Theme.dp(ctx, 22f), 0, Theme.dp(ctx, 24f))
                val icon = ShakePhoneGraphic(ctx, Theme.PURPLE)
                addView(icon, LinearLayout.LayoutParams(Theme.dp(ctx, 64f), Theme.dp(ctx, 64f)))
                startWiggle(icon, repeat = true)
                addView(Ui.spacer(ctx, 14f))
                addView(
                    Ui.tv(ctx, "Finding your offer...", 15f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
            },
        )
    }

    private fun renderEmpty(title: String, message: String, allClaimed: Boolean) {
        stopCountdown()
        val body = sheetBody ?: return
        body.removeAllViews()
        val wrap = Ui.vBox(ctx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, Theme.dp(ctx, 10f), 0, Theme.dp(ctx, 4f))

            // Layered emblem inside a clean soft card
            val card = Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = Theme.roundRect(ctx, 0xFFFAF7FD.toInt(), 16f, 0xFFE9DCF7.toInt(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(Theme.dp(ctx, 20f), Theme.dp(ctx, 22f), Theme.dp(ctx, 20f), Theme.dp(ctx, 20f))

                val outerSz = Theme.dp(ctx, 64f)
                val innerSz = Theme.dp(ctx, 44f)
                val checkView = if (allClaimed) AnimatedCheckGraphic(ctx, Theme.PURPLE, 2.5f) else null
                val emblem = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(outerSz, outerSz)
                    background = Theme.circle(ctx, Theme.LAVENDER_BG)
                    addView(
                        FrameLayout(ctx).apply {
                            background = Theme.circle(ctx, 0xFFE5D7F5.toInt())
                            val innerIcon: View = checkView ?: ShakePhoneGraphic(ctx, Theme.PURPLE)
                            val isz = Theme.dp(ctx, 24f)
                            addView(innerIcon, FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
                        },
                        FrameLayout.LayoutParams(innerSz, innerSz, Gravity.CENTER),
                    )
                }
                addView(emblem)
                if (checkView != null) {
                    playCheckEmblemAnim(emblem, checkView)
                }
                addView(Ui.spacer(ctx, 14f))
                addView(
                    Ui.tv(ctx, title, 17f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
                addView(Ui.spacer(ctx, 6f))
                addView(
                    Ui.tv(ctx, message, 13.5f, Theme.TEXT_SECONDARY).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        setLineSpacing(Theme.dpF(ctx, 2f), 1f)
                    },
                )
            }
            addView(card)
            addView(Ui.spacer(ctx, 18f))

            val btnRow = Ui.hBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                val checkBtn = Ui.tv(ctx, "Check Again", 14.5f, Theme.PURPLE, weight = FontWeight.MEDIUM).apply {
                    gravity = Gravity.CENTER
                    background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 12f, 0xFFD9C2F2.toInt(), 1f))
                    layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                    isClickable = true
                    Ui.attachPressScale(this)
                    setOnClickListener { loadOffers(forceRefresh = true) }
                }
                val doneBtn = Ui.primaryButton(ctx, "Done", Theme.PURPLE, 12f, 46f) {
                    sheetDismiss?.invoke()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1f)
                }
                addView(checkBtn)
                addView(Ui.spacer(ctx, wDp = 10f))
                addView(doneBtn)
            }
            addView(btnRow)
        }
        body.addView(wrap)
        wrap.alpha = 0f
        wrap.translationY = Theme.dpF(ctx, 8f)
        wrap.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(Anim.appleEase)
            .start()
    }

    private fun renderOffer(offer: ShakeOffer, animateIn: Boolean) {
        stopCountdown()
        val body = sheetBody ?: return
        body.removeAllViews()

        val isFree = offer.offerPrice <= 0.0
        val savingsPct = offer.originalPrice?.takeIf { it > 0 && it > offer.offerPrice }?.let { orig ->
            (((orig - offer.offerPrice) / orig) * 100.0).roundToInt().takeIf { it in 1..99 }
        }
        val msisdn = app.store.activeMsisdnHint()
        val eligibleCount = if (msisdn != null) {
            val blocked = blockedIds(msisdn)
            activeOffers.count { it.id !in blocked }
        } else {
            activeOffers.size
        }

        val card = Ui.vBox(ctx).apply {
            background = Theme.roundRect(ctx, 0xFFFAF7FD.toInt(), 16f, 0xFFE9DCF7.toInt(), 1f)
            val p = Theme.dp(ctx, 16f)
            setPadding(p, p, p, p)
        }

        val titleHasFree = offer.title.contains("free", ignoreCase = true)
        val headerRow = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(
                Ui.tv(ctx, offer.title, 18f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            if (offer.expiryEpochMs != null) {
                addView(Ui.spacer(ctx, wDp = 10f))
                val timerTv = Ui.tv(ctx, "", 11.5f, 0xFFC75B00.toInt(), weight = FontWeight.MEDIUM, maxLines = 1).apply {
                    background = Theme.roundRect(ctx, 0xFFFFF1E6.toInt(), 8f)
                    setPadding(Theme.dp(ctx, 8f), Theme.dp(ctx, 3f), Theme.dp(ctx, 8f), Theme.dp(ctx, 3f))
                }
                addView(timerTv)
                startCountdown(offer.expiryEpochMs, timerTv)
            }
        }
        card.addView(headerRow)

        val showPrice = !isFree || !titleHasFree
        if (showPrice || offer.validity.isNotEmpty() || savingsPct != null) {
            card.addView(Ui.spacer(ctx, 10f))
            card.addView(
                Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                    var added = false
                    if (showPrice) {
                        val priceLabel = if (isFree) "Free" else "Rs. ${formatPrice(offer.offerPrice)}"
                        addView(Ui.tv(ctx, priceLabel, 22f, Theme.PURPLE, weight = FontWeight.SEMIBOLD, maxLines = 1))
                        added = true
                        offer.originalPrice?.let { orig ->
                            addView(Ui.spacer(ctx, wDp = 8f))
                            addView(
                                Ui.tv(ctx, "Rs. ${formatPrice(orig)}", 13.5f, Theme.TEXT_MUTED, maxLines = 1).apply {
                                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                                },
                            )
                        }
                    }
                    if (savingsPct != null) {
                        if (added) addView(Ui.spacer(ctx, wDp = 8f))
                        addView(
                            Ui.tv(ctx, "$savingsPct% OFF", 11f, Theme.PINK, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                                background = Theme.roundRect(ctx, Theme.PINK_SOFT, 6f)
                                setPadding(Theme.dp(ctx, 7f), Theme.dp(ctx, 2.5f), Theme.dp(ctx, 7f), Theme.dp(ctx, 2.5f))
                            },
                        )
                        added = true
                    }
                    if (offer.validity.isNotEmpty()) {
                        if (added) addView(Ui.spacer(ctx, wDp = 8f))
                        addView(
                            Ui.tv(ctx, "Valid ${offer.validity}", 12.5f, Theme.TEXT_SECONDARY, weight = FontWeight.MEDIUM, maxLines = 1).apply {
                                background = Theme.roundRect(ctx, Theme.WHITE, 8f, Theme.DIVIDER, 1f)
                                setPadding(Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f), Theme.dp(ctx, 9f), Theme.dp(ctx, 3.5f))
                            },
                        )
                    }
                },
            )
        }

        val metrics = offer.pkg?.let { PacksScreen.parseDisplayMetrics(it) }.orEmpty()
        if (metrics.isNotEmpty()) {
            card.addView(Ui.spacer(ctx, 12f))
            val strip = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, Theme.WHITE, 10f, 0xFFEDE6F5.toInt(), 1f)
                setPadding(Theme.dp(ctx, 10f), Theme.dp(ctx, 9f), Theme.dp(ctx, 10f), Theme.dp(ctx, 9f))
            }
            for ((i, m) in metrics.withIndex()) {
                if (i > 0) {
                    strip.addView(
                        View(ctx).apply {
                            setBackgroundColor(Theme.DIVIDER)
                            layoutParams = LinearLayout.LayoutParams(Theme.dp(ctx, 1f).coerceAtLeast(1), Theme.dp(ctx, 26f)).apply {
                                marginStart = Theme.dp(ctx, 8f)
                                marginEnd = Theme.dp(ctx, 8f)
                            }
                        },
                    )
                }
                val accent = when (m.icon) {
                    IconType.DATA -> Theme.PURPLE
                    IconType.PHONE -> 0xFF00838F.toInt()
                    IconType.SMS -> 0xFFD81B60.toInt()
                    else -> Theme.PURPLE
                }
                strip.addView(
                    Ui.vBox(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(
                            Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                                addView(Ui.iconView(ctx, m.icon, accent, 13f, 1.8f))
                                addView(Ui.spacer(ctx, wDp = 4f))
                                addView(Ui.tv(ctx, m.amount, 13.5f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
                                if (m.unit.isNotEmpty()) {
                                    addView(Ui.tv(ctx, " ${m.unit}", 11f, Theme.TEXT_SECONDARY, maxLines = 1))
                                }
                            },
                        )
                        addView(Ui.spacer(ctx, 2f))
                        addView(Ui.tv(ctx, m.label, 10.5f, Theme.TEXT_SECONDARY, maxLines = 1))
                    },
                )
            }
            card.addView(strip)
        }

        body.addView(card)
        body.addView(Ui.spacer(ctx, 18f))

        val btnRow = Ui.hBox(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            nextOfferBtn = null
            if (eligibleCount > 1) {
                val nextBtn = Ui.tv(ctx, "Next Offer", 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM).apply {
                    gravity = Gravity.CENTER
                    background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 12f, Theme.DIVIDER, 1f))
                    layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 0.85f)
                    isClickable = true
                    Ui.attachPressScale(this)
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        cycleNextOffer()
                    }
                }
                nextOfferBtn = nextBtn
                addView(nextBtn)
                addView(Ui.spacer(ctx, wDp = 10f))
            }
            val spinner = android.widget.ProgressBar(ctx).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.WHITE)
                visibility = View.GONE
            }
            val label = Ui.tv(ctx, "Claim Now", 15f, Theme.WHITE, weight = FontWeight.MEDIUM, maxLines = 1)
            val inner = Ui.hBox(ctx, Gravity.CENTER).apply {
                val spinSz = Theme.dp(ctx, 18f)
                addView(
                    spinner,
                    LinearLayout.LayoutParams(spinSz, spinSz).apply {
                        marginEnd = Theme.dp(ctx, 8f)
                    },
                )
                addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val claimBtn = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, Theme.dp(ctx, 46f), 1.15f)
                background = Theme.ripple(Theme.roundRect(ctx, Theme.PURPLE, 12f), 0x33FFFFFF)
                isClickable = true
                Ui.attachPressScale(this)
                addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                setOnClickListener { confirmAndClaim(offer) }
            }
            claimBtnWrap = claimBtn
            claimBtnLabel = label
            claimBtnSpinner = spinner
            addView(claimBtn)
        }
        body.addView(btnRow)

        if (animateIn) {
            card.alpha = 0f
            card.translationY = Theme.dpF(ctx, 10f)
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(Anim.appleEase)
                .start()
        }
    }

    private fun confirmAndClaim(offer: ShakeOffer) {
        if (claiming) return
        val msisdn = app.store.activeMsisdnHint() ?: return
        val isFree = offer.offerPrice <= 0.0
        if (!isFree) {
            val bal = app.store.readCache(msisdn, "balance")
                ?.opt("mainBalance")?.toString()?.toDoubleOrNull()
            if (bal != null && bal < offer.offerPrice) {
                app.showDialog(
                    "Insufficient Balance",
                    "You need Rs. ${formatPrice(offer.offerPrice)} to claim ${offer.title}, but your main balance is Rs. ${formatPrice(bal)}.",
                    negativeLabel = "Cancel",
                    positiveLabel = "Recharge",
                ) {
                    sheetDismiss?.invoke()
                    app.openMainTab(MainTab.RECHARGE)
                }
                return
            }
        }
        executeClaim(offer, msisdn)
    }

    private fun setClaimButtonLoading(busy: Boolean) {
        claimBtnWrap?.isEnabled = !busy
        claimBtnWrap?.alpha = if (busy) 0.9f else 1f
        claimBtnSpinner?.visibility = if (busy) View.VISIBLE else View.GONE
        claimBtnLabel?.text = if (busy) "Claiming..." else "Claim Now"
        nextOfferBtn?.isEnabled = !busy
        nextOfferBtn?.alpha = if (busy) 0.45f else 1f
    }

    private fun executeClaim(offer: ShakeOffer, msisdn: String) {
        if (claiming) return
        claiming = true
        setClaimButtonLoading(true)
        host.launch(
            work = {
                app.auth.authenticated { acc ->
                    var plan = offer.pkg
                    var linkId = offer.deeplinkLinkId
                    var clickId = offer.deeplinkClickId
                    var fromDeeplink = offer.fromDeeplink
                    if (plan == null || plan.optJSONObject("techInfo").str("subscriptionCode").isEmpty() || (fromDeeplink && linkId.isEmpty())) {
                        val resolved = offer.deeplink.takeIf { it.isNotEmpty() }
                            ?.let { AccountApi.resolveProductDeeplink(it) }
                            ?: throw com.ncell.mod.core.NcellException.InvalidResponse("Offer product details unavailable")
                        fromDeeplink = true
                        linkId = resolved.linkId
                        clickId = resolved.clickId
                        if (plan == null || plan.optJSONObject("techInfo").str("subscriptionCode").isEmpty()) {
                            plan = normalizePackage(
                                AccountApi.productByCode(acc, resolved.productCode),
                                offer.title,
                                offer.description,
                                offer.offerPrice,
                            )
                        }
                    }
                    val termCode = resolveTermCode(plan)
                    val resolvedPrice = plan.optJSONObject("productOfferingPrice")?.opt("price")?.toString()
                        ?.takeIf { it.isNotBlank() } ?: formatPrice(offer.offerPrice)
                    AccountApi.subscribe(
                        acc = acc,
                        plan = plan,
                        medium = if (fromDeeplink) "LINK" else "SHAKE",
                        linkId = if (fromDeeplink && linkId.isNotEmpty()) linkId else "00000000000000000",
                        overridePrice = if (offer.originalPrice != null) formatPrice(offer.offerPrice) else resolvedPrice,
                        termCode = termCode,
                        deeplinkClickId = clickId,
                    )
                    try {
                        AccountApi.logShakeOfferSubscription(acc, offer.id)
                    } catch (_: Throwable) {
                        // Logging is best-effort after a confirmed subscription.
                    }
                }
            },
            onSuccess = {
                claiming = false
                markBlocked(msisdn, offer.id)
                onOfferClaimed()
                if (sheetOpen) {
                    renderReward(offer)
                } else {
                    Ui.toast(ctx, "${offer.title} claimed!")
                }
            },
            onError = { err ->
                claiming = false
                setClaimButtonLoading(false)
                Ui.toast(ctx, err.message ?: "Could not claim this offer")
            },
        )
    }

    private fun resolveTermCode(pkg: JSONObject): Int {
        val terms = pkg.optJSONArray("productOfferingTerms") ?: pkg.optJSONArray("offeringTerms") ?: return 0
        for (i in 0 until terms.length()) {
            val t = terms.optJSONObject(i)
            val name = t?.optString("name")?.lowercase(Locale.US) ?: terms.optString(i).lowercase(Locale.US)
            if (name.contains("inapp_loyalty")) return 1
        }
        return 0
    }

    private fun renderReward(offer: ShakeOffer) {
        stopCountdown()
        val body = sheetBody ?: return
        body.removeAllViews()
        val isFree = offer.offerPrice <= 0.0
        val titleHasFree = offer.title.contains("free", ignoreCase = true)

        val wrap = Ui.vBox(ctx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, Theme.dp(ctx, 10f), 0, Theme.dp(ctx, 4f))

            // Layered Ncell purple success emblem with spring pop + stroke draw
            val outerSz = Theme.dp(ctx, 64f)
            val innerSz = Theme.dp(ctx, 44f)
            val checkView = AnimatedCheckGraphic(ctx, Theme.WHITE, 2.6f)
            val checkEmblem = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(outerSz, outerSz)
                background = Theme.circle(ctx, Theme.LAVENDER_BG)
                addView(
                    FrameLayout(ctx).apply {
                        background = Theme.circle(ctx, Theme.PURPLE)
                        addView(
                            checkView,
                            FrameLayout.LayoutParams(Theme.dp(ctx, 24f), Theme.dp(ctx, 24f), Gravity.CENTER),
                        )
                    },
                    FrameLayout.LayoutParams(innerSz, innerSz, Gravity.CENTER),
                )
            }
            addView(checkEmblem)
            playCheckEmblemAnim(checkEmblem, checkView)

            addView(Ui.spacer(ctx, 14f))
            addView(
                Ui.tv(ctx, "Offer Claimed!", 19f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            addView(Ui.spacer(ctx, 14f))

            // Clean centered summary card without redundant pills
            val summaryCard = Ui.vBox(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = Theme.roundRect(ctx, 0xFFFAF7FD.toInt(), 14f, 0xFFE9DCF7.toInt(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 14f), Theme.dp(ctx, 16f), Theme.dp(ctx, 14f))

                addView(
                    Ui.tv(ctx, offer.title, 16f, Theme.TEXT_PRIMARY, weight = FontWeight.SEMIBOLD).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
                val metaParts = ArrayList<String>(2)
                if (!isFree) {
                    metaParts.add("Rs. ${formatPrice(offer.offerPrice)}")
                } else if (!titleHasFree) {
                    metaParts.add("Free")
                }
                if (offer.validity.isNotEmpty()) {
                    metaParts.add("Valid ${offer.validity}")
                }
                if (metaParts.isNotEmpty()) {
                    addView(Ui.spacer(ctx, 5f))
                    addView(
                        Ui.tv(ctx, metaParts.joinToString(" · "), 13f, Theme.TEXT_SECONDARY).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                        },
                    )
                }
            }
            addView(summaryCard)
            addView(Ui.spacer(ctx, 18f))
            addView(
                Ui.primaryButton(ctx, "Done", Theme.PURPLE, 12f, 46f) {
                    sheetDismiss?.invoke()
                },
            )
        }

        body.addView(wrap)
        wrap.alpha = 0f
        wrap.translationY = Theme.dpF(ctx, 8f)
        wrap.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(Anim.appleEase)
            .start()
    }

    private fun playCheckEmblemAnim(emblem: View, check: AnimatedCheckGraphic) {
        emblem.scaleX = 0.52f
        emblem.scaleY = 0.52f
        emblem.alpha = 0f
        emblem.post {
            emblem.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(340L)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.65f))
                .start()
            check.play(delayMs = 110L)
        }
    }

    private fun startCountdown(expiryEpochMs: Long, tv: TextView) {
        stopCountdown()
        val tick = object : Runnable {
            override fun run() {
                val remMs = expiryEpochMs - System.currentTimeMillis()
                if (remMs <= 0L) {
                    tv.text = "Expired"
                    return
                }
                val totalMins = remMs / (60L * 1000L)
                val days = totalMins / (24L * 60L)
                val hrs = (totalMins % (24L * 60L)) / 60L
                val mins = totalMins % 60L
                tv.text = when {
                    days > 0L -> if (hrs > 0L) "${days}d ${hrs}h left" else "${days}d left"
                    hrs > 0L -> if (mins > 0L) "${hrs}h ${mins}m left" else "${hrs}h left"
                    else -> "${mins.coerceAtLeast(1L)}m left"
                }
                timerHandler.postDelayed(this, 30_000L)
            }
        }
        countdownTick = tick
        tick.run()
    }

    private fun stopCountdown() {
        countdownTick?.let { timerHandler.removeCallbacks(it) }
        countdownTick = null
    }

    private fun startWiggle(view: View, repeat: Boolean) {
        ObjectAnimator.ofFloat(view, View.ROTATION, 0f, -14f, 14f, -10f, 10f, 0f).apply {
            duration = 620L
            if (repeat) {
                repeatCount = ObjectAnimator.INFINITE
                startDelay = 200L
            }
            start()
        }
    }

    private fun formatPrice(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

    companion object {
        private const val CACHE_KEY = "shake_offers"
        private const val CACHE_TTL_MS = 5 * 60_000L

        /** Crisp minimalist Shake & Win icon used on the Home card & loading state. */
        fun createIconView(ctx: Context, tint: Int): View = ShakePhoneGraphic(ctx, tint)
    }

    private class AnimatedCheckGraphic(
        ctx: Context,
        tint: Int,
        private val strokeDp: Float = 2.5f,
    ) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fullPath = Path()
        private val drawnPath = Path()
        private val measure = PathMeasure()
        private var progress = 0f
        private var animator: ValueAnimator? = null

        fun play(delayMs: Long = 0L) {
            animator?.cancel()
            progress = 0f
            invalidate()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = delayMs
                duration = 280L
                interpolator = Anim.appleEase
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            fullPath.reset()
            val s = minOf(w, h) / 24f
            if (s <= 0f) return
            val ox = (w - 24f * s) / 2f
            val oy = (h - 24f * s) / 2f
            paint.strokeWidth = strokeDp * s
            fullPath.moveTo(ox + 4.8f * s, oy + 12.4f * s)
            fullPath.lineTo(ox + 9.6f * s, oy + 17.2f * s)
            fullPath.lineTo(ox + 19.2f * s, oy + 7.2f * s)
            measure.setPath(fullPath, false)
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val len = measure.length
            if (len <= 0f || progress <= 0f) return
            drawnPath.reset()
            measure.getSegment(0f, len * progress, drawnPath, true)
            drawnPath.rLineTo(0f, 0f)
            canvas.drawPath(drawnPath, paint)
        }
    }

    private class ShakePhoneGraphic(ctx: Context, tint: Int) : View(ctx) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private val arc = RectF()

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height) / 24f
            if (s <= 0f) return
            canvas.save()
            canvas.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
            canvas.scale(s, s)
            stroke.strokeWidth = 1.7f

            canvas.save()
            canvas.rotate(-14f, 12f, 12f)
            rect.set(7.5f, 4f, 16.5f, 20f)
            canvas.drawRoundRect(rect, 2.2f, 2.2f, stroke)
            canvas.drawCircle(12f, 17.5f, 0.85f, fill)
            canvas.restore()

            stroke.strokeWidth = 1.5f
            arc.set(1.8f, 6.5f, 6.5f, 14.5f)
            canvas.drawArc(arc, 140f, 80f, false, stroke)
            arc.set(17.5f, 9.5f, 22.2f, 17.5f)
            canvas.drawArc(arc, -40f, 80f, false, stroke)
            canvas.restore()
        }
    }
}
