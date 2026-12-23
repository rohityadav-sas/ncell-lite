package com.ncell.mod.api

import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.HttpClient
import com.ncell.mod.core.LoyaltyTokens
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.SessionStore
import org.json.JSONObject

object LoyaltyApi {
    private const val API_KEY = "Loyalty-Platform"

    private val INVALID_TIERS = setOf("", "NONE", "NULL", "NA", "N/A", "NOT_ENROLLED", "UNENROLLED", "UNKNOWN")

    fun isValidTier(raw: String?): Boolean {
        val clean = raw?.trim()?.uppercase(java.util.Locale.US).orEmpty()
        return clean !in INVALID_TIERS
    }

    fun cardDetails(acc: AccountSession): JSONObject? {
        val body = JSONObject().apply {
            put("requestHeader", NcellClient.requestHeader(acc.msisdn, "HOME"))
        }
        val resp = NcellClient.post("/v1.0/loyaltymgt/card/details", body, acc.accessToken)
        return resp.optJSONObject("loyalty")?.takeIf { it.length() > 0 }
    }

    fun ensureSession(acc: AccountSession, store: SessionStore): LoyaltyTokens {
        val cached = store.getLoyaltyTokens(acc.msisdn)
        if (cached != null && !cached.isExpired()) return cached
        if (cached != null && !cached.refreshToken.isNullOrEmpty()) {
            try {
                val refreshed = fetchToken(
                    cached.encryptedMsisdn,
                    "grant_type=refresh_token&refresh_token=${cached.refreshToken}",
                )
                store.setLoyaltyTokens(acc.msisdn, refreshed)
                return refreshed
            } catch (_: Throwable) {
            }
        }
        val encBody = JSONObject().apply {
            put("thirdPartyClientRequest", JSONObject().apply { put("clientId", NcellClient.LOYALTY_CLIENT_ID) })
            put("requestHeader", JSONObject().apply { put("msisdn", acc.msisdn) })
        }
        val encResp = NcellClient.post("/v1.0/utilitymgt/third-party-encryption", encBody, acc.accessToken)
        val encrypted = encResp.optJSONObject("encryptionResponse")?.optString("msisdn").orEmpty()
        if (encrypted.isEmpty() || encrypted.contains("..")) throw NcellException.InvalidResponse()
        val fresh = fetchToken(encrypted, "grant_type=msisdn&msisdn=$encrypted")
        store.setLoyaltyTokens(acc.msisdn, fresh)
        return fresh
    }

    private fun fetchToken(encryptedMsisdn: String, form: String): LoyaltyTokens {
        val res = HttpClient.requestJson(
            method = "POST",
            url = "${NcellClient.LOYALTY_BASE_URL}/oauth2/token",
            headers = mapOf("X-API-KEY" to API_KEY),
            formBody = form,
        )
        if (res.status !in 200..299) throw NcellClient.buildApiError(res.status, res.json)
        val access = res.json.optString("access_token").trim()
        if (access.isEmpty()) throw NcellException.InvalidResponse()
        val refresh = res.json.optString("refresh_token").trim().takeIf { it.isNotEmpty() }
        val expiresIn = res.json.optLong("expires_in", 300L)
        return LoyaltyTokens(
            encryptedMsisdn = encryptedMsisdn,
            accessToken = access,
            refreshToken = refresh,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
        )
    }

    private fun loyaltyGet(path: String, session: LoyaltyTokens, extra: Map<String, String> = emptyMap()): JSONObject {
        val headers = HashMap<String, String>().apply {
            put("channel", "MobileApp")
            put("X-LANGUAGE", "EN")
            put("X-CORRELATION-ID", System.currentTimeMillis().toString())
            putAll(extra)
        }
        val res = HttpClient.requestJson(
            method = "GET",
            url = "${NcellClient.LOYALTY_BASE_URL}$path",
            token = session.accessToken,
            headers = headers,
        )
        if (res.status !in 200..299) {
            val code = res.json.optString("code").ifEmpty { "HTTP${res.status}" }
            throw NcellException.Api(res.status, code, res.json)
        }
        return res.json
    }

    fun details(session: LoyaltyTokens): JSONObject = loyaltyGet(
        "/manage-account/loyaltyManagement/loyaltyProgramMember/${session.encryptedMsisdn}/loyaltyDetails",
        session,
    )

    fun offers(session: LoyaltyTokens, start: Int = 0, limit: Int = 30): JSONObject = loyaltyGet(
        "/manage-points/loyaltyManagement/loyaltyProgramMember/${session.encryptedMsisdn}/redemptionProducts?start=$start&limit=$limit",
        session,
        mapOf("Content-Type" to "application/json"),
    )

    fun redeem(session: LoyaltyTokens, offer: JSONObject): JSONObject {
        val offerId = offer.optLong("offerId", -1L)
        if (offerId < 0) throw NcellException.InvalidResponse()
        val burnType = offer.optString("subOfferTypeName").ifEmpty { offer.optString("offerTypeName") }
        val desc = offer.optString("offerName").ifEmpty {
            offer.optString("offerDescription").ifEmpty { "Telco offer redemption" }
        }
        val body = JSONObject().apply {
            put("burnType", burnType)
            put("productId", offerId)
            put("walletId", 1)
            put("description", desc)
        }
        val res = HttpClient.requestJson(
            method = "POST",
            url = "${NcellClient.LOYALTY_BASE_URL}/manage-points/loyaltyManagement/loyaltyAccount/${session.encryptedMsisdn}/loyaltyBalance/points/loyaltyBurn",
            token = session.accessToken,
            headers = mapOf(
                "channel" to "MobileApp",
                "X-LANGUAGE" to "en",
                "X-Trace-Id" to System.currentTimeMillis().toString(),
                "CREATE-USER" to "admin",
                "entityId" to "1",
            ),
            jsonBody = body,
        )
        val code = res.json.optString("code")
        if (code == "SC0007" || code == "SC0008" || res.status !in 200..299) {
            throw NcellException.Api(if (res.status == 200) 400 else res.status, code.ifEmpty { "HTTP${res.status}" }, res.json)
        }
        return res.json
    }

    fun history(session: LoyaltyTokens, type: String = "ALL", start: Int = 0, limit: Int = 30): JSONObject =
        loyaltyGet(
            "/view-transaction/loyaltyManagement/loyaltyProgramMember/history/${session.encryptedMsisdn}?transactionType=$type&limit=$limit&start=$start",
            session,
            mapOf("X-Trace-Id" to System.currentTimeMillis().toString(), "entityId" to "201"),
        )

    fun expiring(session: LoyaltyTokens, start: Int = 0, limit: Int = 30): JSONObject =
        loyaltyGet(
            "/view-transaction/loyaltyManagement/loyaltyProgramMember/expiryPoints/${session.encryptedMsisdn}?start=$start&limit=$limit",
            session,
            mapOf("X-Trace-Id" to System.currentTimeMillis().toString(), "entityId" to "201"),
        )
}
