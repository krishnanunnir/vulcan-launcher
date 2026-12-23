package dev.vulcanlauncher.model

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/*
 * The key the backup folder's copies are encrypted with (#256), kept so the daily copies can be written with no one
 * there to type the passphrase. The passphrase itself is never stored: the key derived from it is, encrypted by a key
 * that lives in Android Keystore and can't be read out of it. Uninstalling Vulcan or clearing its data loses both,
 * which is fine: the passphrase still opens every copy already written.
 */

private const val KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "backupFolder"
private const val CIPHER = "AES/GCM/NoPadding"

private fun keystore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

private fun wrappingKey(create: Boolean): SecretKey? =
    (keystore().getKey(ALIAS, null) as? SecretKey)
        ?: if (!create) null
        else
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                ALIAS,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build()
                    )
                }
                .generateKey()

/** [key] encrypted by the Keystore key (made when missing), with its salt and rounds, as one stored string. */
fun wrapFolderKey(key: BackupKey): String {
    val cipher = Cipher.getInstance(CIPHER)
    cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(create = true))
    return JSONObject()
        .put("salt", Base64.getEncoder().encodeToString(key.salt))
        .put("iterations", key.iterations)
        .put("iv", Base64.getEncoder().encodeToString(cipher.iv))
        .put("key", Base64.getEncoder().encodeToString(cipher.doFinal(key.key)))
        .toString()
}

/** The key [wrapFolderKey] stored, or null when it can't be opened (the Keystore key is gone): never throws. */
fun unwrapFolderKey(stored: String): BackupKey? = runCatching {
    val o = JSONObject(stored)
    val cipher = Cipher.getInstance(CIPHER)
    cipher.init(
        Cipher.DECRYPT_MODE,
        wrappingKey(create = false) ?: return null,
        GCMParameterSpec(128, Base64.getDecoder().decode(o.getString("iv"))),
    )
    BackupKey(
        cipher.doFinal(Base64.getDecoder().decode(o.getString("key"))),
        Base64.getDecoder().decode(o.getString("salt")),
        o.getInt("iterations"),
    )
}
    .onFailure { android.util.Log.w("Vulcan", "backup folder: encryption key unavailable", it) }
    .getOrNull()

/** Deletes the Keystore key, once nothing is encrypted with it any more. */
fun dropFolderKey() {
    runCatching { keystore().deleteEntry(ALIAS) }
}
