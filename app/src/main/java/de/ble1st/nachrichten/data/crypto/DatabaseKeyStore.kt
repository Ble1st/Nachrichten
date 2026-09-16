package de.ble1st.nachrichten.data.crypto

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/**
 * Erzeugt/verwaltet den Passphrase-Schlüssel für die SQLCipher-Datenbank. Der Schlüssel selbst
 * liegt nie im Klartext auf der Platte: EncryptedSharedPreferences verschlüsselt ihn mit einem
 * Android-Keystore-Schlüssel (Hardware-gestützt, wo verfügbar).
 */
class DatabaseKeyStore(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "nachrichten_db_key",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun getOrCreatePassphrase(): ByteArray {
        val existing = prefs.getString(KEY_PASSPHRASE, null)
        if (existing != null) {
            return existing.decodeHex()
        }
        val generated = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_PASSPHRASE, generated.toHex()).apply()
        return generated
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.decodeHex(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val KEY_PASSPHRASE = "db_passphrase"
    }
}
