package de.ble1st.nachrichten.data.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "DatabaseKeyStore"

/**
 * Erzeugt/verwaltet die Passphrase der SQLCipher-Datenbank. Die Passphrase liegt nie im Klartext
 * auf der Platte: Sie wird mit einem nicht exportierbaren AES-256-GCM-Schlüssel aus dem Android
 * Keystore verschlüsselt, das Chiffrat ("IV || Chiffrat", Base64) steht in normalen, app-privaten
 * SharedPreferences – dasselbe Muster wie `CryptoBox` in der Galerie.
 *
 * Früher lag die Passphrase in `EncryptedSharedPreferences` (androidx.security:security-crypto).
 * Die Bibliothek ist deprecated und wirft auf manchen OEM-Geräten nach Keystore-Problemen beim
 * Öffnen ("Keyset-Korruption") – ungefangen hieß das: Die App startet nie wieder. Beim ersten Start
 * nach dem Update wird die alte Passphrase deshalb einmalig übernommen (sonst wäre die bestehende
 * Datenbank unlesbar) und die alte Datei danach gelöscht. security-crypto bleibt nur noch für
 * genau diese Übernahme im Projekt und kann entfallen, sobald alle Installationen migriert sind.
 *
 * Alle Schreibvorgänge laufen über `commit()` statt `apply()`: Stirbt der Prozess zwischen dem
 * Anlegen der Datenbank und dem asynchronen Speichern der Passphrase, wäre die Datenbank sonst mit
 * einem verlorenen Schlüssel verschlüsselt.
 */
class DatabaseKeyStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    /**
     * Liefert die Passphrase für [databaseFile]. Lässt sich für eine VORHANDENE Datenbank keine
     * Passphrase mehr beschaffen (Keystore-Schlüssel verloren, alte Datei beschädigt), wird die
     * Datenbank nicht gelöscht, sondern beiseitegelegt und neu begonnen – ohne Schlüssel ist sie
     * ohnehin unlesbar, ein Absturz bei jedem Start hilft niemandem, und alle Nachrichten liegen als
     * Standard-SMS-App zusätzlich im System-Telephony-Provider.
     */
    fun getOrCreatePassphrase(databaseFile: File): ByteArray {
        loadCurrent()?.let {
            Log.d(TAG, "Passphrase aus dem Keystore-Speicher geladen")
            return it
        }

        val legacy = readLegacy()
        if (legacy != null) {
            store(legacy)
            deleteLegacy()
            Log.i(TAG, "Passphrase aus EncryptedSharedPreferences in den Keystore-Speicher übernommen")
            return legacy
        }

        if (databaseFile.exists()) {
            Log.e(TAG, "Datenbank vorhanden, aber keine Passphrase mehr lesbar – lege sie beiseite und beginne neu")
            quarantine(databaseFile)
        }
        val generated = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        store(generated)
        Log.i(TAG, "Neue Datenbank-Passphrase erzeugt")
        return generated
    }

    private fun loadCurrent(): ByteArray? {
        val encoded = prefs.getString(KEY_PASSPHRASE_ENCRYPTED, null) ?: return null
        return try {
            decrypt(encoded)
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Gespeicherte Passphrase nicht entschlüsselbar (${e.javaClass.simpleName})", e)
            null
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Keystore-Schlüssel nicht nutzbar (${e.javaClass.simpleName})", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Gespeicherte Passphrase ist beschädigt (${e.javaClass.simpleName})", e)
            null
        }
    }

    /** Schreibt synchron und prüft per Rückweg, dass sich das Gespeicherte wieder entschlüsseln lässt,
     * bevor irgendetwas Altes gelöscht oder die Datenbank damit angelegt wird. */
    private fun store(passphrase: ByteArray) {
        val encoded = encrypt(passphrase)
        check(decrypt(encoded).contentEquals(passphrase)) { "Passphrase-Rückweg fehlgeschlagen" }
        check(prefs.edit().putString(KEY_PASSPHRASE_ENCRYPTED, encoded).commit()) { "Passphrase konnte nicht gespeichert werden" }
    }

    /** Einziger verbliebener Zugriff auf die deprecated security-crypto-API – bewusst, nur zum Übernehmen. */
    @Suppress("DEPRECATION")
    private fun readLegacy(): ByteArray? {
        val legacyFile = File(context.applicationInfo.dataDir, "shared_prefs/$LEGACY_PREFS_FILE.xml")
        if (!legacyFile.exists()) return null
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val legacy = EncryptedSharedPreferences.create(
                context,
                LEGACY_PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            legacy.getString(LEGACY_KEY_PASSPHRASE, null)?.decodeHex()
        } catch (e: Exception) {
            Log.e(TAG, "Alte EncryptedSharedPreferences nicht lesbar (${e.javaClass.simpleName})", e)
            null
        }
    }

    private fun deleteLegacy() {
        if (!context.deleteSharedPreferences(LEGACY_PREFS_FILE)) {
            Log.w(TAG, "Alte Passphrase-Datei konnte nicht gelöscht werden")
        }
    }

    private fun quarantine(databaseFile: File) {
        val suffix = ".unreadable-${System.currentTimeMillis()}"
        for (name in listOf(databaseFile.name, "${databaseFile.name}-wal", "${databaseFile.name}-shm", "${databaseFile.name}-journal")) {
            val file = File(databaseFile.parentFile, name)
            if (file.exists() && !file.renameTo(File(file.path + suffix))) {
                Log.e(TAG, "Konnte $name nicht beiseitelegen – lösche sie")
                file.delete()
            }
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        keyGenerator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // Bewusst ohne setUnlockedDeviceRequired/Nutzer-Authentifizierung: SMS kommen auch bei
                // gesperrtem Gerät an und müssen dann in die Datenbank geschrieben werden.
                .build(),
        )
        return keyGenerator.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain), Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > IV_BYTES) { "Chiffrat zu kurz" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection -- der IV wird nicht
        // wiederverwendet: encrypt() nimmt den frischen, zufälligen IV aus dem Cipher-Objekt,
        // decrypt() liest genau diesen IV aus dem Chiffrat zurück.
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, combined, 0, IV_BYTES))
        return cipher.doFinal(combined, IV_BYTES, combined.size - IV_BYTES)
    }

    private fun String.decodeHex(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val PREFS_FILE = "nachrichten_db_key_v2"
        const val KEY_PASSPHRASE_ENCRYPTED = "db_passphrase_encrypted"
        const val LEGACY_PREFS_FILE = "nachrichten_db_key"
        const val LEGACY_KEY_PASSPHRASE = "db_passphrase"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "nachrichten_db_passphrase"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val IV_BYTES = 12
        const val PASSPHRASE_BYTES = 32
    }
}
