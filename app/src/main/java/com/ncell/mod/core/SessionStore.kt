package com.ncell.mod.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AccountSession(
    val msisdn: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtMs: Long?,
    val displayName: String = "",
    val paidMode: String = "Prepaid",
) {
    fun isExpired(): Boolean {
        val exp = expiresAtMs ?: return false
        return System.currentTimeMillis() + 30_000L >= exp
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("msisdn", msisdn)
        put("deviceId", deviceId)
        put("accessToken", accessToken)
        if (!refreshToken.isNullOrEmpty()) put("refreshToken", refreshToken)
        if (expiresAtMs != null) put("expiresAtMs", expiresAtMs)
        if (displayName.isNotEmpty()) put("displayName", displayName)
        if (paidMode.isNotEmpty()) put("paidMode", paidMode)
    }

    companion object {
        fun fromJson(obj: JSONObject): AccountSession? {
            val msisdn = obj.optString("msisdn").trim()
            val deviceId = obj.optString("deviceId").trim()
            val accessToken = obj.optString("accessToken").trim()
            if (msisdn.isEmpty() || deviceId.isEmpty() || accessToken.isEmpty()) return null
            val refresh = obj.optString("refreshToken").takeIf { it.isNotEmpty() }
            val exp = if (obj.has("expiresAtMs")) obj.optLong("expiresAtMs") else null
            return AccountSession(
                msisdn = msisdn,
                deviceId = deviceId,
                accessToken = accessToken,
                refreshToken = refresh,
                expiresAtMs = exp,
                displayName = obj.optString("displayName", ""),
                paidMode = obj.optString("paidMode", "Prepaid"),
            )
        }
    }
}

data class LoyaltyTokens(
    val encryptedMsisdn: String,
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtMs: Long,
) {
    fun isExpired(): Boolean = System.currentTimeMillis() + 30_000L >= expiresAtMs
}

data class LinkedAccount(
    val msisdn: String,
    val paidMode: String = "Prepaid",
    val isPrimary: Boolean = false,
)

class SessionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("ncell_mod_store", Context.MODE_PRIVATE)
    private val cachePrefs by lazy {
        context.applicationContext.getSharedPreferences("ncell_mod_cache", Context.MODE_PRIVATE)
    }

    @Volatile
    private var accounts: MutableList<AccountSession> = mutableListOf()

    @Volatile
    private var activeMsisdn: String? = null

    @Volatile
    private var vaultLoaded = false

    private val lock = Any()
    private val loyaltyByMsisdn = HashMap<String, LoyaltyTokens>()

    init {
        // Fast non-blocking hint for instant frame-1 cold start; encrypted tokens decrypt on IO thread.
        activeMsisdn = prefs.getString("active_hint", null)?.takeIf { it.isNotEmpty() }
        // No vault or catalog work on a fresh Login. Older installations without
        // a hint still restore their session through activeAccount() below.
        if (!prefs.contains("vault_v1")) vaultLoaded = true
        else Async.runBg {
            ensureVaultLoaded()
            pruneLegacyCache()
        }
    }

    fun hasActiveSessionHint(): Boolean = activeMsisdn != null || activeAccount() != null

    fun activeMsisdnHint(): String? = activeMsisdn ?: activeAccount()?.msisdn

    private fun ensureVaultLoaded() {
        if (vaultLoaded) return
        synchronized(lock) {
            if (vaultLoaded) return
            val blob = prefs.getString("vault_v1", null)
            if (blob != null) {
                var plain = Crypto.decryptLocal(blob)
                if (plain == null) {
                    try { Thread.sleep(30L) } catch (_: InterruptedException) {}
                    plain = Crypto.decryptLocal(blob)
                }
                if (plain == null) {
                    android.util.Log.w("NcellAuth", "KeyStore decrypt returned null; retaining vault_v1")
                    return
                }
                try {
                    val root = JSONObject(plain)
                    activeMsisdn = root.optString("active").takeIf { it.isNotEmpty() }
                    val arr = root.optJSONArray("accounts") ?: JSONArray()
                    val loaded = mutableListOf<AccountSession>()
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { AccountSession.fromJson(it) }?.let { loaded.add(it) }
                    }
                    accounts = loaded
                    if (activeMsisdn == null && accounts.isNotEmpty()) {
                        activeMsisdn = accounts.first().msisdn
                    }
                    if (!activeMsisdn.isNullOrEmpty() && prefs.getString("active_hint", "").isNullOrEmpty()) {
                        prefs.edit().putString("active_hint", activeMsisdn).apply()
                    }
                } catch (t: Throwable) {
                    android.util.Log.w("NcellAuth", "Vault JSON parse failed: ${t.javaClass.simpleName}")
                    return
                }
            }
            vaultLoaded = true
        }
    }

    private fun persistLocked() {
        val root = JSONObject().apply {
            if (!activeMsisdn.isNullOrEmpty()) put("active", activeMsisdn)
            val arr = JSONArray()
            for (acc in accounts) arr.put(acc.toJson())
            put("accounts", arr)
        }
        val blob = Crypto.encryptLocal(root.toString())
        // Synchronous commit(): Ncell rotates single-use refresh tokens on every refresh,
        // so losing a pending async apply() on force-stop/update leaves a dead refresh token on disk.
        prefs.edit()
            .putString("vault_v1", blob)
            .putString("active_hint", activeMsisdn ?: "")
            .commit()
    }

    fun activeAccount(): AccountSession? {
        ensureVaultLoaded()
        return synchronized(lock) {
            val id = activeMsisdn ?: return@synchronized accounts.firstOrNull()
            accounts.firstOrNull { it.msisdn == id } ?: accounts.firstOrNull()
        }
    }

    fun allAccounts(): List<AccountSession> {
        ensureVaultLoaded()
        return synchronized(lock) { accounts.toList() }
    }

    fun primaryMsisdn(): String? =
        prefs.getString("primary_msisdn", null)?.takeIf { it.isNotEmpty() } ?: activeMsisdnHint()

    fun setPrimaryMsisdn(msisdn: String) {
        if (msisdn.isNotEmpty()) {
            prefs.edit().putString("primary_msisdn", msisdn).apply()
        }
    }

    /** Persists server-linked supplementary numbers returned by profile.supplementaryNumberList. */
    fun syncLinkedAccounts(primaryMsisdn: String, primaryPaidMode: String, supplementaryList: JSONArray?) {
        val currentPrimary = prefs.getString("primary_msisdn", null)?.takeIf { it.isNotEmpty() }
        if (currentPrimary != null && currentPrimary != primaryMsisdn) return
        if (currentPrimary == null) setPrimaryMsisdn(primaryMsisdn)
        val arr = JSONArray()
        arr.put(
            JSONObject().apply {
                put("msisdn", primaryMsisdn)
                put("paidMode", formatPaidMode(primaryPaidMode))
                put("isPrimary", true)
            },
        )
        if (supplementaryList != null) {
            val seen = HashSet<String>().apply { add(primaryMsisdn) }
            for (i in 0 until supplementaryList.length()) {
                val raw = supplementaryList.opt(i) ?: continue
                val num: String
                val mode: String
                if (raw is JSONObject) {
                    num = raw.firstStr("msisdn", "supplementaryNum", "supplementaryPhoneNumber", "id")
                    mode = formatPaidMode(raw.str("paidMode"))
                } else {
                    num = raw.toString().trim()
                    mode = "Prepaid"
                }
                if (num.isNotEmpty() && seen.add(num)) {
                    arr.put(
                        JSONObject().apply {
                            put("msisdn", num)
                            put("paidMode", mode)
                            put("isPrimary", false)
                        },
                    )
                }
            }
        }
        cachePrefs.edit().putString("linked_accounts_v1", arr.toString()).apply()
    }

    fun removeLinkedNumber(msisdn: String) {
        val raw = cachePrefs.getString("linked_accounts_v1", null) ?: return
        try {
            val arr = JSONArray(raw)
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("msisdn") != msisdn) next.put(obj)
            }
            cachePrefs.edit().putString("linked_accounts_v1", next.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    /** Returns Primary account + all server-linked secondary numbers + any extra local accounts. */
    fun linkedAccountsForDisplay(): List<LinkedAccount> {
        val out = ArrayList<LinkedAccount>()
        val seen = HashSet<String>()
        val raw = cachePrefs.getString("linked_accounts_v1", null)
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val num = obj.optString("msisdn").trim()
                    if (num.isNotEmpty() && seen.add(num)) {
                        out.add(
                            LinkedAccount(
                                msisdn = num,
                                paidMode = formatPaidMode(obj.optString("paidMode")),
                                isPrimary = obj.optBoolean("isPrimary", i == 0),
                            ),
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val primary = primaryMsisdn()
        for (acc in allAccounts()) {
            if (seen.add(acc.msisdn)) {
                out.add(
                    LinkedAccount(
                        msisdn = acc.msisdn,
                        paidMode = formatPaidMode(acc.paidMode),
                        isPrimary = acc.msisdn == primary || out.isEmpty(),
                    ),
                )
            }
        }
        return out
    }

    private fun formatPaidMode(raw: String): String = when {
        raw.contains("post", ignoreCase = true) -> "Postpaid"
        else -> "Prepaid"
    }

    fun lastNumber(): String = prefs.getString("last_msisdn", "") ?: ""

    fun saveLastNumber(msisdn: String) {
        prefs.edit().putString("last_msisdn", msisdn).apply()
    }

    fun deviceIdFor(msisdn: String): String {
        ensureVaultLoaded()
        return synchronized(lock) {
            accounts.firstOrNull { it.msisdn == msisdn }?.deviceId
                ?: prefs.getString("dev_$msisdn", null)
                ?: UUID.randomUUID().toString().replace("-", "").substring(0, 16).also {
                    prefs.edit().putString("dev_$msisdn", it).apply()
                }
        }
    }

    fun saveAccount(session: AccountSession, activate: Boolean = true) {
        ensureVaultLoaded()
        synchronized(lock) {
            val idx = accounts.indexOfFirst { it.msisdn == session.msisdn }
            if (idx >= 0) {
                val existing = accounts[idx]
                accounts[idx] = session.copy(
                    displayName = session.displayName.ifEmpty { existing.displayName },
                    paidMode = session.paidMode.ifEmpty { existing.paidMode },
                )
            } else {
                accounts.add(session)
            }
            if (activate || activeMsisdn == null) {
                activeMsisdn = session.msisdn
            }
            saveLastNumber(session.msisdn)
            persistLocked()
        }
    }

    fun updateMeta(msisdn: String, displayName: String, paidMode: String) {
        synchronized(lock) {
            val idx = accounts.indexOfFirst { it.msisdn == msisdn }
            if (idx >= 0) {
                val old = accounts[idx]
                if ((displayName.isNotEmpty() && old.displayName != displayName) ||
                    (paidMode.isNotEmpty() && old.paidMode != paidMode)) {
                    accounts[idx] = old.copy(
                        displayName = displayName.ifEmpty { old.displayName },
                        paidMode = paidMode.ifEmpty { old.paidMode },
                    )
                    persistLocked()
                }
            }
        }
    }

    fun switchAccount(msisdn: String): Boolean {
        ensureVaultLoaded()
        return synchronized(lock) {
            if (accounts.none { it.msisdn == msisdn }) return@synchronized false
            activeMsisdn = msisdn
            saveLastNumber(msisdn)
            persistLocked()
            true
        }
    }

    fun removeAccount(msisdn: String) {
        ensureVaultLoaded()
        synchronized(lock) {
            accounts.removeAll { it.msisdn == msisdn }
            loyaltyByMsisdn.remove(msisdn)
            if (activeMsisdn == msisdn) {
                activeMsisdn = accounts.firstOrNull()?.msisdn
            }
            persistLocked()
        }
        clearCacheFor(msisdn)
    }

    /** Removes [msisdn] and any server-switched sibling sessions sharing its invalidated deviceId. */
    fun removeSessionGroup(msisdn: String) {
        ensureVaultLoaded()
        if (!vaultLoaded && prefs.contains("vault_v1")) return
        val removed = ArrayList<String>()
        synchronized(lock) {
            val targetDev = accounts.firstOrNull { it.msisdn == msisdn }?.deviceId
            val iter = accounts.iterator()
            while (iter.hasNext()) {
                val acc = iter.next()
                if (acc.msisdn == msisdn || (!targetDev.isNullOrEmpty() && acc.deviceId == targetDev)) {
                    removed.add(acc.msisdn)
                    loyaltyByMsisdn.remove(acc.msisdn)
                    iter.remove()
                }
            }
            if (activeMsisdn in removed || activeMsisdn == msisdn) {
                activeMsisdn = accounts.firstOrNull()?.msisdn
            }
            persistLocked()
        }
        for (m in removed) clearCacheFor(m)
    }

    fun logoutActive() {
        val current = activeAccount()?.msisdn ?: return
        removeAccount(current)
    }

    // In-memory Loyalty OAuth2 session per MSISDN
    fun getLoyaltyTokens(msisdn: String): LoyaltyTokens? = synchronized(lock) { loyaltyByMsisdn[msisdn] }
    fun setLoyaltyTokens(msisdn: String, tokens: LoyaltyTokens) = synchronized(lock) {
        loyaltyByMsisdn[msisdn] = tokens
    }

    // One-time cleanup for installations that predate removal of the inbox and Home ads.
    private fun pruneLegacyCache() {
        if (cachePrefs.getBoolean("pruned_v1", false)) return
        val changes = cachePrefs.edit()
        for (key in cachePrefs.all.keys) {
            val base = key.removeSuffix("_ts")
            if (base.endsWith("_local_inbox") || base.endsWith("_best_offers")) changes.remove(key)
        }
        changes.putBoolean("pruned_v1", true).apply()
    }

    // Instant SWR JSON cache (per-account key)
    fun cacheTimestamp(msisdn: String, key: String): Long =
        cachePrefs.getLong("${msisdn}_${key}_ts", 0L)

    fun isFresh(msisdn: String, key: String, maxAgeMs: Long): Boolean {
        val timestamp = cachePrefs.getLong("${msisdn}_${key}_ts", 0L)
        return timestamp > 0L && System.currentTimeMillis() - timestamp in 0..maxAgeMs
    }

    fun readCache(msisdn: String, key: String, maxAgeMs: Long = Long.MAX_VALUE): JSONObject? {
        val fullKey = "${msisdn}_$key"
        val ts = cachePrefs.getLong("${fullKey}_ts", 0L)
        if (ts == 0L || System.currentTimeMillis() - ts > maxAgeMs) return null
        val raw = cachePrefs.getString(fullKey, null) ?: return null
        return try {
            JSONObject(raw)
        } catch (_: Throwable) {
            null
        }
    }

    fun writeCache(msisdn: String, key: String, value: JSONObject) =
        writeEncodedCache(msisdn, key, value.toString())

    fun writeEncodedCache(msisdn: String, key: String, json: String) {
        val fullKey = "${msisdn}_$key"
        cachePrefs.edit()
            .putString(fullKey, json)
            .putLong("${fullKey}_ts", System.currentTimeMillis())
            .apply()
    }

    private fun clearCacheFor(msisdn: String) {
        val editor = cachePrefs.edit()
        val prefix = "${msisdn}_"
        for (k in cachePrefs.all.keys) {
            if (k.startsWith(prefix)) editor.remove(k)
        }
        editor.apply()
    }
}
