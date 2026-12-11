package com.keiranhaas.fantasymatchupnotifications

import android.content.Context
import android.util.Base64
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore

class SecureSessionStore(
    context: Context
) {

    private val preferences =
        context.getSharedPreferences("secure_espn_session", Context.MODE_PRIVATE)

    private val keyAlias = "fantasy_live_notifs_espn_session_v1"

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)

        if (keyStore.containsAlias(keyAlias)) {
            return keyStore.getKey(keyAlias, null) as SecretKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )

        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or
                        KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(
                    KeyProperties.ENCRYPTION_PADDING_NONE
                )
                .setKeySize(256)
                .build()
        )

        return generator.generateKey()
    }

    fun saveSession(
        espnS2: String,
        swid: String
    ) {
        val payload = "$espnS2\n$swid"
        val key = getOrCreateKey()

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)

        val encrypted = cipher.doFinal(
            payload.toByteArray(StandardCharsets.UTF_8)
        )

        val combined = cipher.iv + encrypted

        val encoded = Base64.encodeToString(
            combined,
            Base64.NO_WRAP
        )

        preferences.edit()
            .putString("session", encoded)
            .apply()
    }

    fun getSession(): EspnSession? {
        val encoded = preferences.getString(
            "session",
            null
        ) ?: return null

        return try {
            val combined = Base64.decode(
                encoded,
                Base64.NO_WRAP
            )

            if (combined.size < 13) {
                return null
            }

            val iv = combined.copyOfRange(
                0,
                12
            )

            val encrypted = combined.copyOfRange(
                12,
                combined.size
            )

            val cipher = Cipher.getInstance(
                "AES/GCM/NoPadding"
            )

            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(
                    128,
                    iv
                )
            )

            val plaintext = cipher.doFinal(
                encrypted
            ).toString(StandardCharsets.UTF_8)

            val pieces = plaintext.split(
                "\n",
                limit = 2
            )

            if (pieces.size != 2) {
                null
            } else {
                EspnSession(
                    espnS2 = pieces[0],
                    swid = pieces[1]
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        preferences.edit()
            .remove("session")
            .apply()
    }

    fun isConnected(): Boolean {
        return preferences.contains("session")
    }
}

data class EspnSession(
    val espnS2: String,
    val swid: String
)