package it.vdrive.app.sync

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
 * Conserva il refresh token cifrato con una chiave che resta nell'Android Keystore.
 * Dopo l'uscita restano server e utente: dicono di chi sono i viaggi salvati sul telefono.
 */
class TokenVault(context: Context) {
    private val prefs = context.getSharedPreferences("vdrive_session", Context.MODE_PRIVATE)

    var serverUrl: String?
        get() = prefs.getString(KEY_SERVER, null)
        set(value) {
            prefs.edit().putString(KEY_SERVER, value).commit()
        }

    var refreshToken: String?
        get() = prefs.getString(KEY_TOKEN, null)?.let(::decrypt)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_TOKEN) else putString(KEY_TOKEN, encrypt(value))
            }.commit()
        }

    /** Utente a cui appartengono i dati sul telefono, anche dopo l'uscita. */
    val ownerId: String? get() = prefs.getString(KEY_OWNER, null)
    val username: String? get() = prefs.getString(KEY_USERNAME, null)

    /** Il server ha rifiutato la sessione: servono di nuovo nome utente e password. */
    var expired: Boolean
        get() = prefs.getBoolean(KEY_EXPIRED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_EXPIRED, value).commit()
        }

    val isConnected: Boolean get() = serverUrl != null && prefs.contains(KEY_TOKEN)

    fun setOwner(id: String, username: String) {
        prefs.edit().putString(KEY_OWNER, id).putString(KEY_USERNAME, username).commit()
    }

    fun clearSession() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_EXPIRED).commit()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val data = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_BYTES))
        return String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES))
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "vdrive_session"
        const val KEY_SERVER = "server"
        const val KEY_TOKEN = "refresh"
        const val KEY_OWNER = "owner"
        const val KEY_USERNAME = "username"
        const val KEY_EXPIRED = "expired"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
