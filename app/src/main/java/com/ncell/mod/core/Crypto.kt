package com.ncell.mod.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private val OTP_AES_KEY = "\$C&F)J@NcRfUjXn2".toByteArray(StandardCharsets.US_ASCII)
    private val OTP_AES_IV = "4t7w!z%C*F-JaNdR".toByteArray(StandardCharsets.US_ASCII)
    private const val KEYSTORE_ALIAS = "ncell_mod_session_key_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    /**
     * Matches Ncell app's encryptData(otp, true): AES-128-CBC + PKCS#7 + Base64.
     * Verified vectors:
     *   "123456" -> "DtzsVX07zqrilNE7mf/rKw=="
     *   "654321" -> "E6M91v5S7A/3zJGu1O1pGw=="
     */
    fun encryptOtp(otp: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(OTP_AES_KEY, "AES"), IvParameterSpec(OTP_AES_IV))
        val encrypted = cipher.doFinal(otp.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    // The KeyStore key handle is cached after first use: reopening the
    // KeyStore on every cache read/write was the main cost of local crypto,
    // while AES-GCM itself on a few KB is negligible.
    @Volatile
    private var cachedStoreKey: SecretKey? = null

    private fun getOrCreateStoreKey(): SecretKey {
        cachedStoreKey?.let { return it }
        return synchronized(this) {
            cachedStoreKey?.let { return@synchronized it }
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
            val key = existing ?: run {
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                gen.init(spec)
                gen.generateKey()
            }
            cachedStoreKey = key
            key
        }
    }

    fun encryptLocal(plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateStoreKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val out = ByteArray(1 + iv.size + ct.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    /** Like [encryptLocal] but returns null instead of throwing, for cache writes. */
    fun encryptLocalOrNull(plaintext: String): String? = try {
        encryptLocal(plaintext)
    } catch (_: Throwable) {
        null
    }

    fun decryptLocal(blob: String): String? {
        return try {
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            if (raw.size < 2) return null
            val ivLen = raw[0].toInt() and 0xFF
            if (raw.size < 1 + ivLen + 16) return null
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ct = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateStoreKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }
}
