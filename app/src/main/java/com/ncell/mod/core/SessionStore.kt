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
        Async.runBg {
            if (prefs.contains("vault_v1")) ensureVaultLoaded()
            migrateAndPruneLegacyCache()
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
        writeEncryptedCacheString("linked_accounts_v1", arr.toString())
    }

    fun removeLinkedNumber(msisdn: String) {
        val raw = readEncryptedCacheString("linked_accounts_v1") ?: return
        try {
            val arr = JSONArray(raw)
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("msisdn") != msisdn) next.put(obj)
            }
            writeEncryptedCacheString("linked_accounts_v1", next.toString())
        } catch (_: Throwable) {
        }
    }

    /** Returns Primary account + all server-linked secondary numbers + any extra local accounts. */
    fun linkedAccountsForDisplay(): List<LinkedAccount> {
        val out = ArrayList<LinkedAccount>()
        val seen = HashSet<String>()
        val raw = readEncryptedCacheString("linked_accounts_v1")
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

    // Cache values are AES-256-GCM encrypted with the same AndroidKeyStore key
    // as the token vault (see Crypto), tagged with this prefix. The profile
    // cache contains PIN/PUK, so nothing account-related stays plaintext.
    // Only the active-number hint in the separate prefs file stays plain, for
    // frame-1 cold start. Legacy plaintext entries (pre-encryption installs)
    // are migrated in place, preserving their original timestamp so stale
    // entries do not suddenly look fresh.
    private fun encodeCacheValue(plain: String): String? =
        Crypto.encryptLocalOrNull(plain)?.let { ENCRYPTED_CACHE_PREFIX + it }

    private fun decodeCacheValue(raw: String): String? =
        if (raw.startsWith(ENCRYPTED_CACHE_PREFIX)) {
            Crypto.decryptLocal(raw.removePrefix(ENCRYPTED_CACHE_PREFIX))
        } else {
            raw // legacy plaintext, migrated by the caller / startup sweep
        }

    private fun writeEncryptedCacheString(fullKey: String, plain: String) {
        val encoded = encodeCacheValue(plain)
        // Fail closed: if encryption is unavailable, drop the entry rather
        // than persisting account data in plaintext.
        synchronized(lock) {
            val editor = cachePrefs.edit()
            if (encoded == null) editor.remove(fullKey) else editor.putString(fullKey, encoded)
            editor.apply()
        }
    }

    private fun readEncryptedCacheString(fullKey: String): String? {
        val raw = cachePrefs.getString(fullKey, null) ?: return null
        val plain = decodeCacheValue(raw)
        if (plain == null) {
            // Key lost/invalidated: drop the unreadable entry and let the
            // caller re-fetch instead of serving or keeping dead ciphertext.
            cachePrefs.edit().remove(fullKey).remove("${fullKey}_ts").apply()
            return null
        }
        if (!raw.startsWith(ENCRYPTED_CACHE_PREFIX)) {
            Async.runBg { migrateLegacyCacheEntry(fullKey, raw) }
        }
        return plain
    }

    private fun migrateLegacyCacheEntry(fullKey: String, legacyRaw: String) {
        if (cachePrefs.getString(fullKey, null) != legacyRaw) return
        val encoded = encodeCacheValue(legacyRaw) ?: return
        synchronized(lock) {
            if (cachePrefs.getString(fullKey, null) == legacyRaw) {
                // Value only: the *_ts entry is untouched, so freshness is preserved.
                cachePrefs.edit().putString(fullKey, encoded).apply()
            }
        }
    }

    // Startup sweep (background thread): encrypt any legacy plaintext cache
    // entries even if they are never read again, and one-time cleanup for
    // installations that predate removal of the inbox and Home ads.
    private fun migrateAndPruneLegacyCache() {
        val prune = !cachePrefs.getBoolean("pruned_v1", false)
        val removals = ArrayList<String>()
        val migrations = ArrayList<Triple<String, String, String>>() // key, legacy, encoded
        for ((key, value) in cachePrefs.all) {
            val base = key.removeSuffix("_ts")
            if (prune && (base.endsWith("_local_inbox") || base.endsWith("_best_offers"))) {
                removals.add(key)
            } else if (value is String && !key.endsWith("_ts") &&
                !value.startsWith(ENCRYPTED_CACHE_PREFIX)
            ) {
                encodeCacheValue(value)?.let { migrations.add(Triple(key, value, it)) }
            }
        }
        if (removals.isEmpty() && migrations.isEmpty() && !prune) return
        synchronized(lock) {
            val changes = cachePrefs.edit()
            var dirty = false
            for (key in removals) {
                changes.remove(key)
                dirty = true
            }
            for ((key, legacy, encoded) in migrations) {
                // Skip entries a fresh write already replaced while encoding.
                if (cachePrefs.getString(key, null) == legacy) {
                    changes.putString(key, encoded)
                    dirty = true
                }
            }
            if (prune) {
                changes.putBoolean("pruned_v1", true)
                dirty = true
            }
            if (dirty) changes.apply()
        }
    }

    // Instant SWR JSON cache (per-account key), encrypted at rest.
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
        val plain = readEncryptedCacheString(fullKey) ?: return null
        return try {
            JSONObject(plain)
        } catch (_: Throwable) {
            null
        }
    }

    fun writeCache(msisdn: String, key: String, value: JSONObject) =
        writeEncodedCache(msisdn, key, value.toString())

    fun writeEncodedCache(msisdn: String, key: String, json: String) {
        val fullKey = "${msisdn}_$key"
        val encoded = encodeCacheValue(json)
        synchronized(lock) {
            val editor = cachePrefs.edit()
            if (encoded == null) {
                editor.remove(fullKey).remove("${fullKey}_ts")
            } else {
                editor.putString(fullKey, encoded)
                    .putLong("${fullKey}_ts", System.currentTimeMillis())
            }
            editor.apply()
        }
    }

    private fun clearCacheFor(msisdn: String) {
        val editor = cachePrefs.edit()
        val prefix = "${msisdn}_"
        for (k in cachePrefs.all.keys) {
            if (k.startsWith(prefix)) editor.remove(k)
        }
        editor.apply()
    }

    private companion object {
        const val ENCRYPTED_CACHE_PREFIX = "enc:v1:"
    }
}
