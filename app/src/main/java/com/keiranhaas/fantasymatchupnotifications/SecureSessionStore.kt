package com.keiranhaas.fantasymatchupnotifications

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureSessionStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "secure_espn_session"
        private const val KEY_SESSION = "session"
        private const val KEY_ALIAS = "fantasy_live_notifs_espn_session_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val TAG_LENGTH_BITS = 128
    }

    private val appContext = context.applicationContext

    private val preferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSession(espnS2: String, swid: String): Boolean {
        if (espnS2.isBlank() || swid.isBlank() || '\n' in espnS2 || '\n' in swid) {
            return false
        }

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())

            val encrypted = cipher.doFinal(
                "$espnS2\n$swid".toByteArray(StandardCharsets.UTF_8)
            )

            val encoded = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)

            preferences.edit().putString(KEY_SESSION, encoded).commit()
        } catch (_: Exception) {
            false
        }
    }

    fun getSession(): EspnSession? {
        val encoded = preferences.getString(KEY_SESSION, null) ?: return null

        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            require(combined.size > IV_LENGTH)

            val key = existingKey() ?: throw IllegalStateException()

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_LENGTH_BITS, combined, 0, IV_LENGTH)
            )

            val plaintext = String(
                cipher.doFinal(combined, IV_LENGTH, combined.size - IV_LENGTH),
                StandardCharsets.UTF_8
            )

            val pieces = plaintext.split('\n', limit = 2)
            require(pieces.size == 2 && pieces.all { it.isNotBlank() })

            EspnSession(espnS2 = pieces[0], swid = pieces[1])
        } catch (_: AEADBadTagException) {
            discardSession()
        } catch (_: IllegalArgumentException) {
            discardSession()
        } catch (_: IllegalStateException) {
            discardSession()
        } catch (_: Exception) {
            null
        }
    }

    fun isConnected(): Boolean = preferences.contains(KEY_SESSION)

    fun clear() {
        preferences.edit().remove(KEY_SESSION).commit()

        runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE)
                .apply { load(null) }
                .deleteEntry(KEY_ALIAS)
        }
    }

    private fun discardSession(): EspnSession? {
        preferences.edit().remove(KEY_SESSION).commit()
        return null
    }

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }

        val hasStrongBox = appContext.packageManager
            .hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

        if (hasStrongBox) {
            try {
                return generateKey(strongBox = true)
            } catch (_: Exception) {
            }
        }

        return generateKey(strongBox = false)
    }

    private fun generateKey(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .run {
                init(spec)
                generateKey()
            }
    }
}

data class EspnSession(
    val espnS2: String,
    val swid: String
) {
    override fun toString(): String = "EspnSession(redacted)"
}