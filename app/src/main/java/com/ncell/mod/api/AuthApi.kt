package com.ncell.mod.api

import android.util.Log
import com.ncell.mod.core.AccountSession
import com.ncell.mod.core.NcellException
import com.ncell.mod.core.NepalTime
import com.ncell.mod.core.PhoneNumber
import com.ncell.mod.core.ResponseCodes
import com.ncell.mod.core.SessionStore
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

class AuthManager(val store: SessionStore) {
    private val refreshLock = Any()
    private val verifying = AtomicBoolean(false)

    companion object {
        private const val TAG = "NcellAuth"
        private val ACCESS_EXPIRED_CODES = setOf("LGN2001", "LGN2002", "IMG5001")
        private val SESSION_DEAD_CODES = setOf("LGN2004", "CAU2008")
    }

    @Volatile
    var lastVerifiedAtMs: Long = 0L
        private set

    @Volatile
    private var expiredAccessToken: String? = null

    fun onSessionChanged() {
        expiredAccessToken = null
        lastVerifiedAtMs = System.currentTimeMillis()
    }

    fun requestOtp(rawNumber: String): String {
        val msisdn = PhoneNumber.normalize(rawNumber)
        val deviceId = store.deviceIdFor(msisdn)
        val body = JSONObject().apply {
            put("generateOTPRequest", JSONObject().apply {
                put("msisdn", msisdn)
                put("deviceId", deviceId)
                put("action", "LOGIN")
            })
            put("requestHeader", NcellClient.requestHeader(msisdn, "LOGIN", deviceId))
        }
        NcellClient.post("/v1.0/user/otp/generate", body, null)
        return msisdn
    }

    fun validateOtp(rawNumber: String, otp: String, activate: Boolean = true): AccountSession {
        val msisdn = PhoneNumber.normalize(rawNumber)
        val cleanOtp = otp.trim()
        if (cleanOtp.length !in 4..8 || !cleanOtp.all { it in '0'..'9' }) {
            throw NcellException.InvalidInput("Enter a valid 6-digit OTP")
        }
        val deviceId = store.deviceIdFor(msisdn)
        val body = JSONObject().apply {
            put("validateOTPRequest", JSONObject().apply {
                put("msisdn", msisdn)
                put("deviceId", deviceId)
                put("otpDetail", JSONObject().apply {
                    put("action", "LOGIN")
                    put("otp", cleanOtp)
                })
            })
            put("requestHeader", NcellClient.requestHeader(msisdn, "LOGIN", deviceId))
        }
        val resp = NcellClient.post("/v1.0/user/otp/validate", body, null)
        val tokens = parseTokens(resp)
        val session = AccountSession(
            msisdn = msisdn,
            deviceId = deviceId,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            expiresAtMs = tokens.expiresAtMs,
        )
        store.saveAccount(session, activate)
        onSessionChanged()
        return session
    }

    fun refreshActive(failedAccessToken: String? = null): AccountSession = synchronized(refreshLock) {
        val account = store.activeAccount() ?: throw NcellException.NotLoggedIn()
        // Another concurrent request already rotated this token; reuse it with zero extra network calls.
        if (failedAccessToken != null && account.accessToken != failedAccessToken) {
            return@synchronized account
        }
        if (expiredAccessToken != null && expiredAccessToken == account.accessToken) {
            throw NcellException.SessionExpired()
        }
        val oldRefresh = account.refreshToken?.takeIf { it.isNotEmpty() }
            ?: run {
                expiredAccessToken = account.accessToken
                throw NcellException.SessionExpired()
            }
        val header = NcellClient.requestHeader(account, "LOGOUT_ACTION")
        val body = JSONObject().apply {
            put("refreshTokenRequest", JSONObject().apply {
                put("refreshToken", oldRefresh)
            })
            put("requestHeader", header)
        }
        val resp = try {
            NcellClient.post("/v1.0/user/refresh/token", body, null)
        } catch (e: NcellException.Api) {
            Log.w(TAG, "Token refresh failed: status=${e.status} code=${e.code}")
            if (e.code in SESSION_DEAD_CODES || (e.status == 401 && e.code in ACCESS_EXPIRED_CODES)) {
                val latest = store.activeAccount()
                if (latest != null && latest.msisdn == account.msisdn && latest.refreshToken != oldRefresh) {
                    return@synchronized latest
                }
                expiredAccessToken = account.accessToken
                val msg = if (e.code == "CAU2008") {
                    ResponseCodes.describe(e.code, e.payload)
                } else {
                    "Session expired. Please log in again."
                }
                throw NcellException.SessionExpired(msg)
            }
            throw e
        }
        val tokens = parseTokens(resp)
        val updated = account.copy(
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken ?: account.refreshToken,
            expiresAtMs = tokens.expiresAtMs,
        )
        store.saveAccount(updated, activate = true)
        onSessionChanged()
        Log.i(TAG, "Token refreshed cleanly; next expiry=${updated.expiresAtMs}")
        updated
    }

    fun <T> authenticated(block: (AccountSession) -> T): T {
        val current = store.activeAccount() ?: throw NcellException.NotLoggedIn()
        if (expiredAccessToken != null && expiredAccessToken == current.accessToken) {
            throw NcellException.SessionExpired()
        }
        if (current.isExpired()) {
            if (current.refreshToken.isNullOrEmpty()) {
                expiredAccessToken = current.accessToken
                throw NcellException.SessionExpired()
            }
            try {
                refreshActive(failedAccessToken = current.accessToken)
            } catch (e: NcellException.SessionExpired) {
                throw e
            } catch (e: NcellException.NotLoggedIn) {
                throw e
            } catch (_: NcellException.Network) {
                // Offline: fall through so caller gets standard Network error
            }
        }
        val acc = store.activeAccount() ?: throw NcellException.NotLoggedIn()
        return try {
            block(acc).also { lastVerifiedAtMs = System.currentTimeMillis() }
        } catch (e: NcellException.Api) {
            if (e.code in SESSION_DEAD_CODES) {
                Log.w(TAG, "Session invalidated by server: status=${e.status} code=${e.code}")
                expiredAccessToken = acc.accessToken
                val msg = if (e.code == "CAU2008") ResponseCodes.describe(e.code, e.payload) else "Session expired. Please log in again."
                throw NcellException.SessionExpired(msg)
            }
            val needsRefresh = e.status == 401 && (e.code in ACCESS_EXPIRED_CODES || e.code == "HTTP401")
            if (needsRefresh && !acc.refreshToken.isNullOrEmpty()) {
                val refreshed = refreshActive(failedAccessToken = acc.accessToken)
                try {
                    block(refreshed).also { lastVerifiedAtMs = System.currentTimeMillis() }
                } catch (e2: NcellException.Api) {
                    if (e2.code in SESSION_DEAD_CODES) {
                        Log.w(TAG, "Retry after refresh hit dead session: status=${e2.status} code=${e2.code}")
                        expiredAccessToken = refreshed.accessToken
                        val msg = if (e2.code == "CAU2008") ResponseCodes.describe(e2.code, e2.payload) else "Session expired. Please log in again."
                        throw NcellException.SessionExpired(msg)
                    }
                    // Do NOT wipe a freshly refreshed valid session on an endpoint-specific/transient 401.
                    throw e2
                }
            } else if (needsRefresh) {
                expiredAccessToken = acc.accessToken
                throw NcellException.SessionExpired()
            } else {
                throw e
            }
        }
    }

    /**
     * Zero-waste proactive session verification for startup / onResume:
     * - 0ms no-op if a real API call succeeded within [maxStaleMs].
     * - 0ms instant SessionExpired if locally expired without a refresh token (or already known dead).
     * - Silently refreshes if locally expired with a refresh token.
     * - Otherwise performs one lightweight balance check (refreshing the Home balance cache for free).
     * - Ignores offline Network errors so cached browsing keeps working offline.
     */
    fun verifySessionIfStale(maxStaleMs: Long = 60_000L) {
        if (!verifying.compareAndSet(false, true)) return
        try {
            val acc = store.activeAccount() ?: throw NcellException.NotLoggedIn()
            if (expiredAccessToken != null && expiredAccessToken == acc.accessToken) {
                throw NcellException.SessionExpired()
            }
            if (acc.isExpired()) {
                if (acc.refreshToken.isNullOrEmpty()) {
                    expiredAccessToken = acc.accessToken
                    throw NcellException.SessionExpired()
                }
                try {
                    refreshActive(failedAccessToken = acc.accessToken)
                } catch (_: NcellException.Network) {
                }
                return
            }
            if (lastVerifiedAtMs > 0L && System.currentTimeMillis() - lastVerifiedAtMs < maxStaleMs) {
                return
            }
            try {
                val bal = authenticated { AccountApi.balance(it) }
                store.writeCache(acc.msisdn, "balance", bal)
            } catch (_: NcellException.Network) {
                // Keep cached UI usable offline
            }
        } finally {
            verifying.set(false)
        }
    }

    private data class TokenPair(
        val accessToken: String,
        val refreshToken: String?,
        val expiresAtMs: Long?,
    )

    private fun parseTokens(resp: JSONObject): TokenPair {
        val body = resp.optJSONObject("validateOTPResponse")
            ?: resp.optJSONObject("refreshTokenResponse")
            ?: resp.optJSONObject("userAuthResponse")
            ?: throw NcellException.InvalidResponse()
        val access = body.optString("accessToken").trim()
        if (access.isEmpty()) throw NcellException.InvalidResponse()
        val refresh = body.optString("refreshToken").trim().takeIf { it.isNotEmpty() }
        val exp = NepalTime.parseExpiryEpochMs(body.opt("expiresIn"))
        return TokenPair(access, refresh, exp)
    }
}
