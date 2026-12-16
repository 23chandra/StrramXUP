package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.keyVaultDataStore by preferencesDataStore(name = "streamxup_encrypted_keys")

/**
 * Stores RTMP stream keys locally encrypted with AES-256-GCM backed by Android Keystore.
 * Raw stream keys never leave the device or enter Firestore cloud documents.
 */
class EncryptedKeyVault(context: Context) {
    private val appContext = context.applicationContext

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    suspend fun saveStreamKey(alias: String, plainKey: String) {
        val cleanAlias = alias.trim()
        if (cleanAlias.isEmpty()) return
        if (plainKey.isBlank()) {
            deleteStreamKey(cleanAlias)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val encryptedBytes = cipher.doFinal(plainKey.toByteArray(StandardCharsets.UTF_8))
        val payload = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)

        val prefKey = stringPreferencesKey("enc_$cleanAlias")
        appContext.keyVaultDataStore.edit { prefs ->
            prefs[prefKey] = payload
        }
    }

    suspend fun getStreamKey(alias: String): String? {
        val cleanAlias = alias.trim()
        if (cleanAlias.isEmpty()) return null
        val prefKey = stringPreferencesKey("enc_$cleanAlias")
        val payload = appContext.keyVaultDataStore.data.first()[prefKey] ?: return null
        val parts = payload.split(":", limit = 2)
        if (parts.size != 2) return null
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun deleteStreamKey(alias: String) {
        val cleanAlias = alias.trim()
        if (cleanAlias.isEmpty()) return
        val prefKey = stringPreferencesKey("enc_$cleanAlias")
        appContext.keyVaultDataStore.edit { prefs ->
            prefs.remove(prefKey)
        }
    }

    suspend fun wipeAllKeys() {
        appContext.keyVaultDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    fun maskKey(plainKey: String?): String {
        if (plainKey.isNullOrBlank()) return "Not configured"
        if (plainKey.length <= 4) return "••••"
        return "••••••••••••" + plainKey.takeLast(4)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEYSTORE_ALIAS = "streamxup_rtmp_aes_gcm_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
