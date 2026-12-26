package com.ncell.mod.api

import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.PhoneNumber
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object AccountApi {

    fun balance(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("queryBalanceRequest", JSONObject().apply { put("msisdn", acc.msisdn) })
            put("requestHeader", NcellClient.requestHeader(acc, "MY_SERVICES"))
        }
        val resp = NcellClient.post("/v1.0/accountmgt/balance/query", body, acc.accessToken)
        return resp.optJSONObject("queryBalanceResponse") ?: throw NcellException.InvalidResponse()
    }

    fun profile(acc: AccountSession): JSONObject {
        val header = NcellClient.requestHeader(acc, "PROFILE").apply {
            put("appVersion", NcellClient.APP_VERSION)
        }
        val body = JSONObject().apply {
            put("querySubscriberProfileRequest", JSONObject())
            put("requestHeader", header)
        }
        val resp = NcellClient.post("/v1.0/subscriber/profile/query", body, acc.accessToken)
        return resp.optJSONObject("querySubscriberProfileResponse") ?: throw NcellException.InvalidResponse()
    }

    fun bestOffers(acc: AccountSession): JSONArray {
        val body = JSONObject().apply {
            put("queryCampingDto", JSONObject().apply {
                put("campaignStatus", "")
                put("campaignType", "NA")
                put("channel", "sca")
                put("msisdn", acc.msisdn)
                put("sortCriteria", "price")
                put("isDescending", false)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "CAMPAIGN"))
        }
        val resp = NcellClient.post("/v1.0/campaignmgt/campaigns/query/v2", body, acc.accessToken)
        return resp.optJSONArray("subscriberEligibleCampaigns") ?: throw NcellException.InvalidResponse()
    }

    fun queryCategories(acc: AccountSession): JSONArray {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc, "SHOP"))
            put("roaming", false)
        }
        val resp = NcellClient.post("/v1.0/query/category", body, acc.accessToken)
        return resp.optJSONArray("categoryList") ?: throw NcellException.InvalidResponse()
    }

    fun categoryPlans(acc: AccountSession, categoryId: Long, keyword: String = ""): JSONArray {
        val body = JSONObject().apply {
            put("languageCode", "1")
            put("keyword", keyword)
            put("pageableDto", JSONObject().apply {
                put("pageNumber", 0)
                put("pageSize", 100)
            })
            put("sortby", JSONObject().apply {
                put("name", "price")
                put("isDescending", false)
            })
            put("categoryId", categoryId)
            put("msisdn", acc.msisdn)
            put("requestHeader", NcellClient.requestHeader(acc, "SHOP"))
        }
        val resp = NcellClient.post("/v1.0/product/category-plans", body, acc.accessToken)
        return resp.optJSONArray("availablePackages") ?: JSONArray()
    }

    /** Fetches Best Offers + GSM_DATA, GSM_VOICE, GSM_SMS plans in parallel. */
    fun fetchAllPlans(acc: AccountSession): JSONObject {
        val categories = queryCategories(acc)
        data class Target(val catId: Long, val tagId: Long, val displayName: String, val tags: JSONArray)
        val targets = mutableListOf<Target>()
        val seenCats = HashSet<Long>()
        for (i in 0 until categories.length()) {
            val cat = categories.optJSONObject(i) ?: continue
            val name = cat.optString("name")
            if (name != "GSM_DATA" && name != "GSM_VOICE" && name != "GSM_SMS") continue
            val catId = parseLongId(cat.opt("id")) ?: continue
            if (!seenCats.add(catId)) continue
            val display = cat.optString("displayName").trim().ifEmpty { name }
            val tags = cat.optJSONArray("tags") ?: JSONArray()
            var tagId = catId
            for (t in 0 until tags.length()) {
                val tag = tags.optJSONObject(t) ?: continue
                if (tag.optString("name").trim().equals("All Packs", ignoreCase = true)) {
                    parseLongId(tag.opt("id"))?.let { tagId = it }
                    break
                }
            }
            targets.add(Target(catId, tagId, display, tags))
        }

        val pool = Executors.newFixedThreadPool((targets.size + 1).coerceAtMost(4))
        try {
            val bestFuture = pool.submit(Callable {
                try {
                    bestOffers(acc)
                } catch (_: Throwable) {
                    JSONArray()
                }
            })
            val catFutures = targets.map { target ->
                target to pool.submit(Callable {
                    categoryPlans(acc, target.catId, "")
                })
            }

            val merged = JSONArray()
            val seenIds = HashSet<String>()
            val codeToId = HashMap<String, String>()
            val catNames = JSONArray()
            for ((target, future) in catFutures) {
                catNames.put(target.displayName)
                val list = future.get()
                for (j in 0 until list.length()) {
                    val pkg = list.optJSONObject(j) ?: continue
                    val idStr = pkg.opt("id")?.toString()?.trim().orEmpty()
                    if (idStr.isNotEmpty() && !seenIds.add(idStr)) continue
                    val subCode = pkg.optJSONObject("techInfo")?.optString("subscriptionCode").orEmpty()
                    if (subCode.isNotEmpty() && idStr.isNotEmpty()) codeToId[subCode] = idStr
                    // pkg is a fresh response object; tag it in place
                    // instead of deep-copying every pack through toString().
                    pkg.put("categoryId", target.tagId)
                    pkg.put("categoryName", target.displayName)
                    merged.put(pkg)
                }
            }

            val rawBest = bestFuture.get()
            val normalizedBest = JSONArray()
            for (i in 0 until rawBest.length()) {
                val c = rawBest.optJSONObject(i) ?: continue
                normalizedBest.put(normalizeBestOffer(c, codeToId))
            }
            return JSONObject().apply {
                put("bestOffers", normalizedBest)
                put("availablePackages", merged)
                put("categories", catNames)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    fun normalizeBestOffer(campaign: JSONObject, codeToId: Map<String, String> = emptyMap()): JSONObject {
        val params = campaign.optJSONObject("actions")?.optJSONArray("params")
        var subCode = ""
        if (params != null) {
            for (i in 0 until params.length()) {
                val p = params.optJSONObject(i) ?: continue
                if (p.optString("name") == "optin_store_r_id") {
                    subCode = p.optString("value")
                    break
                }
            }
            if (subCode.isEmpty() && params.length() > 0) {
                subCode = params.optJSONObject(0)?.optString("value").orEmpty()
            }
        }
        if (subCode.isEmpty()) subCode = campaign.optString("subscriptionCode")
        val id = codeToId[subCode]
            ?: campaign.opt("offerId")?.let { if (it === JSONObject.NULL) "" else it.toString() }.orEmpty()
        val rawPrice = campaign.opt("price")
        val price = when (rawPrice) {
            is Number -> String.format(java.util.Locale.US, "%.2f", rawPrice.toDouble())
            else -> rawPrice?.toString()?.trim().orEmpty()
        }
        val validity = campaign.optString("resourceValidity").trim().ifEmpty {
            "${campaign.optString("validity")} ${campaign.optString("validityUom")}".trim()
        }
        val name = campaign.optString("offerName").trim().ifEmpty {
            campaign.optString("campaignName").trim()
        }
        val desc = campaign.optString("description").trim().ifEmpty {
            campaign.optString("subscriberOfferMessage").trim()
        }
        return JSONObject().apply {
            put("id", id)
            put("ncellName", name)
            put("categoryName", "Best Offer")
            campaign.optString("campaignEndDate").takeIf { it.isNotBlank() }?.let { put("campaignEndDate", it) }
            campaign.optInt("dailyLimit", 0).takeIf { it > 0 }?.let { put("dailyLimit", it) }
            put("displayInfo", JSONObject().apply {
                put("displayName", name)
                put("description", desc)
                put("offerName", "Best Offer")
            })
            put("productOfferingPrice", JSONObject().apply {
                put("price", price)
                put("priceUom", "NPR")
            })
            put("techInfo", JSONObject().apply {
                put("subscriptionCode", subCode)
                put("validity", validity)
                put("validityUom", "")
            })
        }
    }

    fun subscribe(
        acc: AccountSession,
        plan: JSONObject,
        medium: String = "APP",
        linkId: String = "0000000000000000",
        overridePrice: String? = null,
        termCode: Int = 0,
        deeplinkClickId: String = "",
    ): JSONObject {
        val code = plan.optJSONObject("techInfo")?.optString("subscriptionCode").orEmpty()
            .ifEmpty { plan.optString("subscriptionCode") }
        val dispObj = plan.optJSONObject("displayInfo")
            ?: plan.optJSONArray("displayInfo")?.optJSONObject(0)
        val name = plan.optString("ncellName")
            .ifEmpty { plan.optString("productName") }
            .ifEmpty { dispObj?.optString("displayName").orEmpty() }
        val price = overridePrice?.takeIf { it.isNotBlank() }
            ?: plan.optJSONObject("productOfferingPrice")?.opt("price")?.toString().orEmpty()
                .ifEmpty { plan.optJSONArray("productOfferingPriceList")?.optJSONObject(0)?.opt("price")?.toString().orEmpty() }
        if (code.isEmpty() || name.isEmpty() || price.isEmpty()) {
            throw NcellException.InvalidResponse("Missing plan subscription details")
        }
        val header = NcellClient.requestHeader(acc.msisdn, "SUBSCRIBE").apply {
            put("deviceId", acc.deviceId)
            put("appVersion", NcellClient.APP_VERSION)
        }
        val body = JSONObject().apply {
            put("productSubscriptionSummaryRequest", JSONObject().apply {
                put("deviceId", acc.deviceId)
                put("msisdn", acc.msisdn)
                put("subscriptionCode", code)
                put("productName", name)
                put("productPrice", price)
                put("ncellProductName", name)
                put("medium", medium)
                put("linkId", linkId)
                put("termCode", termCode)
                put("useCoupon", false)
                put("deeplinkClickId", deeplinkClickId)
            })
            put("requestHeader", header)
        }
        val res = NcellClient.postRaw("/v1.0/billingmgt/product/subscribe", body, acc.accessToken)
        val descDisplay = res.json.optJSONObject("responseHeader")?.optString("responseDescDisplay")
        val statusText = res.json.optJSONObject("productSubscriptionSummaryResponse")?.optString("status")
        val ok = res.status in 200..299 &&
            (descDisplay == "BIL1000" || statusText.equals("success", ignoreCase = true))
        if (!ok) throw NcellClient.buildApiError(res.status, res.json)
        return res.json
    }

    fun shakeOffers(acc: AccountSession): JSONObject {
        val body = JSONObject().apply {
            put("languageCode", "en")
            put("msisdn", acc.msisdn)
            put("requestHeader", NcellClient.requestHeader(acc, "PROFILE"))
        }
        return NcellClient.postAccepting("/v1.0/query/product/shake-offers", body, acc.accessToken, true)
    }

    fun productByCode(acc: AccountSession, productCode: String): JSONObject {
        val body = JSONObject().apply {
            put("productMgtQueryRequestObject", JSONObject().apply {
                put("productCode", org.json.JSONArray().put(productCode))
            })
            put("requestHeader", NcellClient.requestHeader(acc, "SINGLE_PRODUCT"))
        }
        val resp = NcellClient.postAccepting("/v1.0/query/product/display", body, acc.accessToken, true)
        return resp.optJSONArray("productMgtQueryResponseObject")?.optJSONObject(0)
            ?: resp.optJSONObject("productMgtQueryResponseObject")
            ?: resp.optJSONArray("availablePackages")?.optJSONObject(0)
            ?: throw NcellException.InvalidResponse("Offer product details unavailable")
    }

    data class ResolvedDeeplink(
        val productCode: String,
        val linkId: String,
        val clickId: String,
    )

    /** Resolves an Ncell short deeplink (e.g. https://ncellapp.ncell.com.np/8KC8Ec) into productCode, linkId, and optional clickId. */
    fun resolveProductDeeplink(deeplinkUrl: String): ResolvedDeeplink? {
        val target = resolveRedirectUrl(deeplinkUrl) ?: deeplinkUrl
        val uri = android.net.Uri.parse(target)
        val segments = uri.pathSegments ?: return null
        val pIdx = segments.indexOfFirst { it.equals("product", ignoreCase = true) }
        if (pIdx < 0 || pIdx + 1 >= segments.size) return null
        val code = segments[pIdx + 1].trim()
        if (code.isEmpty()) return null
        val linkId = if (pIdx > 0) segments[pIdx - 1].trim() else ""
        val clickId = uri.getQueryParameter("deeplinkClickId")?.trim().orEmpty()
        return ResolvedDeeplink(code, linkId, clickId)
    }

    private fun resolveRedirectUrl(url: String): String? {
        var current = url.trim()
        if (!current.startsWith("https://", ignoreCase = true) && !current.startsWith("http://", ignoreCase = true)) {
            return null
        }
        repeat(3) {
            val conn = (java.net.URL(current).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 8_000
            }
            try {
                val status = conn.responseCode
                val loc = conn.getHeaderField("Location")?.trim()
                if (status in 300..399 && !loc.isNullOrEmpty()) {
                    current = loc
                    if (loc.contains("/product/", ignoreCase = true)) return loc
                } else {
                    return current
                }
            } finally {
                conn.disconnect()
            }
        }
        return current
    }

    fun logShakeOfferSubscription(acc: AccountSession, shakeOfferId: String): JSONObject {
        val body = JSONObject().apply {
            put("purchaseStatus", "PURCHASED")
            put("shakeOfferId", shakeOfferId)
            put("requestHeader", NcellClient.requestHeader(acc, "PROFILE"))
        }
        return NcellClient.postAccepting("/v1.0/query/product/log-subscription-shake-offers", body, acc.accessToken, true)
    }

    fun sendFreeSms(acc: AccountSession, destination: String, content: String): JSONObject {
        val cleanDest = PhoneNumber.normalize(destination)
        if (content.trim().isEmpty()) {
            throw NcellException.InvalidInput("SMS message cannot be empty")
        }
        val body = JSONObject().apply {
            put("sendSMSFreeRequest", JSONObject().apply {
                put("destination", cleanDest)
                put("content", content)
                put("isConfirm", 0)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "MY_SERVICES"))
        }
        val resp = NcellClient.post("/v1.0/smsmgt/free/sms/send", body, acc.accessToken)
        val inner = resp.optJSONObject("sendFreeSMSResponse")
        if (inner?.optString("status") != "success") {
            val msg = when (inner?.optString("statusCode")) {
                "1" -> "Insufficient balance for SMS"
                "2" -> "Free SMS is only supported for Ncell numbers"
                "3" -> "Daily free SMS quota exhausted (extra SMS cost NPR 1.28 each)"
                "99" -> "Ncell SMS service failed; try again later"
                else -> "Failed to send SMS"
            }
            throw NcellException.InvalidInput(msg)
        }
        return resp
    }

    /** Seamlessly switch active token between Primary and server-linked Secondary numbers without OTP. */
    fun switchNumber(acc: AccountSession, primaryNumber: String, toNumber: String): JSONObject {
        val header = NcellClient.requestHeader(acc, "PROFILE").apply {
            put("deviceId", acc.deviceId)
            put("appVersion", NcellClient.APP_VERSION)
        }
        val body = JSONObject().apply {
            put("numberChangeRequest", JSONObject().apply {
                put("deviceId", acc.deviceId)
                put("primaryNumber", primaryNumber)
                put("fromNumber", acc.msisdn)
                put("toNumber", toNumber)
            })
            put("requestHeader", header)
        }
        val resp = NcellClient.postAccepting("/v1.0/user/number/change", body, acc.accessToken, true)
        return resp.optJSONObject("numberChangeResponse") ?: resp
    }

    fun addSupplementaryNumber(acc: AccountSession, supplementaryNum: String): JSONObject {
        val clean = PhoneNumber.normalize(supplementaryNum)
        val body = JSONObject().apply {
            put("supplementaryNumberRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("supplementaryNum", clean)
                put("deviceId", acc.deviceId)
                put("action", "ADD_NEW_SIM")
            })
            put("requestHeader", NcellClient.requestHeader(acc, "PROFILE"))
        }
        return NcellClient.postAccepting("/v1.0/subscriber/supplementary/number/add", body, acc.accessToken, true)
    }

    fun deleteSupplementaryNumber(acc: AccountSession, supplementaryNum: String): JSONObject {
        val clean = PhoneNumber.normalize(supplementaryNum)
        val body = JSONObject().apply {
            put("deleteSupplementaryNumberRequest", JSONObject().apply {
                put("supplementaryNum", clean)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "PROFILE"))
        }
        return NcellClient.postAccepting("/v1.0/subscribermgt/supplementary/number/delete", body, acc.accessToken, true)
    }

    fun editAccountName(acc: AccountSession, accountName: String): JSONObject {
        val trimmed = accountName.trim()
        if (trimmed.isEmpty()) throw NcellException.InvalidInput("Account name cannot be empty")
        val body = JSONObject().apply {
            put("editAccountNameRequest", JSONObject().apply {
                put("msisdn", acc.msisdn)
                put("accountName", trimmed)
            })
            put("requestHeader", NcellClient.requestHeader(acc, "PROFILE"))
        }
        return NcellClient.postAccepting("/v1.0/subscriber/account-name/update", body, acc.accessToken, true)
    }

    fun logoutRemote(acc: AccountSession) {
        try {
            NcellClient.getRaw("/v1.0/external/user/logout", acc.accessToken)
        } catch (_: Throwable) {
        }
    }

    /** Generates the authenticated encrypted-MSISDN Play & Win / Games portal URL. */
    fun checkInUrl(acc: AccountSession): String {
        val body = JSONObject().apply {
            put("thirdPartyClientRequest", JSONObject().apply {
                put("clientId", NcellClient.GAME_CLIENT_ID)
            })
            put("requestHeader", JSONObject().apply {
                put("msisdn", acc.msisdn)
            })
        }
        val resp = NcellClient.post("/v1.0/utilitymgt/third-party-encryption", body, acc.accessToken)
        val encrypted = resp.optJSONObject("encryptionResponse")?.optString("msisdn")?.trim().orEmpty()
        if (encrypted.isEmpty()) throw NcellException.InvalidResponse()
        // Already URL-encoded by Ncell's API; do not double-encode.
        return "${NcellClient.GAME_BASE_URL}/index.php?MSISDN=$encrypted"
    }

    private fun parseLongId(v: Any?): Long? = when (v) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }
}
