package com.glider.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores an optional user-provided Gemini API key on-device, encrypted with an
 * AES-GCM key held in the Android Keystore, and falls back to the build-time
 * [BuildConfig.GEMINI_API_KEY] when no custom key is saved.
 */
object ApiKeyStore {
    private const val PREFS_NAME = "glider_api_prefs"
    private const val KEY_ENCRYPTED_API_KEY = "encrypted_gemini_api_key"
    private const val KEY_IV = "encrypted_gemini_api_key_iv"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "glider_gemini_api_key_aes"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    /** Returns the custom saved key if present, otherwise the build-time key. */
    fun resolve(context: Context): String =
        getCustomKey(context).ifBlank { BuildConfig.GEMINI_API_KEY.trim() }

    /** Returns the decrypted custom key saved in-app, or an empty string if unset. */
    fun getCustomKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encodedCipher = prefs.getString(KEY_ENCRYPTED_API_KEY, null) ?: return ""
        val encodedIv = prefs.getString(KEY_IV, null) ?: return ""
        return try {
            val iv = Base64.decode(encodedIv, Base64.NO_WRAP)
            val cipherBytes = Base64.decode(encodedCipher, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
        } catch (_: Exception) {
            clear(context)
            ""
        }
    }

    fun hasCustomKey(context: Context): Boolean = getCustomKey(context).isNotBlank()

    fun hasBuildKey(): Boolean = BuildConfig.GEMINI_API_KEY.isNotBlank()

    /** Encrypts and saves a custom Gemini API key. Blank input clears the custom key. */
    fun save(context: Context, rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isBlank()) {
            clear(context)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        }
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_ENCRYPTED_API_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    /** Removes any custom saved key so the app falls back to the build-time key. */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ENCRYPTED_API_KEY)
            .remove(KEY_IV)
            .apply()
    }

    /** Returns a short masked preview safe to display in the UI. */
    fun maskedPreview(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.length >= 10) {
            "${trimmed.take(4)}…${trimmed.takeLast(4)}"
        } else {
            "••••"
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
