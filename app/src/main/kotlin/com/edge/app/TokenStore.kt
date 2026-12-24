package com.edge.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps a key encrypted with another one that never leaves the phone's Keystore: the one for the owner's own server or repository, or [CLOUD]. */
class TokenStore(context: Context, private val entry: String = OWN) {
    private val saved = context.applicationContext.getSharedPreferences("token", Context.MODE_PRIVATE)

    val exists: Boolean get() = saved.contains(entry)

    /** Throws when the phone's Keystore fails. */
    fun save(token: String) {
        val cipher = Cipher.getInstance(METHOD)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(token.toByteArray())
        saved.edit().putString(entry, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    /** Null when there is none or it can no longer be read, for example after moving to a new phone. */
    fun load(): String? {
        val text = saved.getString(entry, null) ?: return null
        return try {
            val sealed = Base64.decode(text, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(METHOD)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
            String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES))
        } catch (ignored: Exception) {
            null
        }
    }

    fun clear() = saved.edit().remove(entry).apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        maker.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return maker.generateKey()
    }

    companion object {
        const val OWN = "sealed"
        const val CLOUD = "sealed_cloud"
        private const val STORE = "AndroidKeyStore"
        private const val ALIAS = "edge_server_token"
        private const val METHOD = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
    }
}
