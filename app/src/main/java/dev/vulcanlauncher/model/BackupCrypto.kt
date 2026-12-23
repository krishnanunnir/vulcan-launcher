package dev.vulcanlauncher.model

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/*
 * Backups encrypted with a passphrase (#256): the copies Vulcan writes to the backup folder, where other apps with file
 * access could read them. AES-256-GCM with a key from PBKDF2-HMAC-SHA256, both in Android since API 26, so no library.
 * The file stays JSON: a small wrapper that names its format and holds what decrypting needs except the passphrase.
 */

/** The [format][ENCRYPTED_FORMAT_KEY] of an encrypted backup. A later scheme gets a new number. */
const val ENCRYPTED_BACKUP_FORMAT = "vulcan-encrypted-1"

/** PBKDF2-HMAC-SHA256 rounds for a new key: OWASP's current figure. A file names its own, so this can grow. */
const val BACKUP_KDF_ITERATIONS = 600_000

private const val ENCRYPTED_FORMAT_KEY = "format"
private const val KDF = "PBKDF2WithHmacSHA256"
private const val CIPHER = "AES/GCM/NoPadding"
private const val KEY_BITS = 256
private const val SALT_BYTES = 16
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/** More rounds than any key Vulcan makes: a file asking for them is refused rather than keeping the phone busy. */
private const val MAX_KDF_ITERATIONS = 10_000_000

private const val ENCRYPTED_ABOUT =
    "A Vulcan backup encrypted with a passphrase. Restore it in Vulcan: long-press the home screen, Settings, Backup & " +
        "restore, Restore from a file, then enter the passphrase."

/** The passphrase doesn't open the file, or the file was changed after it was written: GCM can't tell the two apart. */
class WrongPassphraseException : Exception("Wrong passphrase")

/** A key derived from a passphrase, with the [salt] and [iterations] that made it, which a file needs to remake it. */
class BackupKey(val key: ByteArray, val salt: ByteArray, val iterations: Int)

/**
 * A new key for [passphrase], with a fresh random salt. Slow on purpose (about a second): call it off the UI thread.
 */
fun newBackupKey(
    passphrase: CharArray,
    random: SecureRandom = SecureRandom(),
    iterations: Int = BACKUP_KDF_ITERATIONS,
): BackupKey {
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    return BackupKey(deriveBackupKey(passphrase, salt, iterations), salt, iterations)
}

/** The 256-bit key PBKDF2-HMAC-SHA256 makes from [passphrase] and [salt] in [iterations] rounds. */
fun deriveBackupKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
    val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
    try {
        return SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
    } finally {
        spec.clearPassword()
    }
}

/** [text] (a backup) encrypted with [key], as the JSON wrapper [openBackup] reads. */
fun sealBackup(text: String, key: BackupKey, random: SecureRandom = SecureRandom()): String {
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val cipher = Cipher.getInstance(CIPHER)
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.key, "AES"), GCMParameterSpec(TAG_BITS, iv))
    cipher.updateAAD(sealedHeader(key.iterations, key.salt))
    val data = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
    return JSONObject()
        .put(ENCRYPTED_FORMAT_KEY, ENCRYPTED_BACKUP_FORMAT)
        .put("about", ENCRYPTED_ABOUT)
        .put("kdf", KDF)
        .put("iterations", key.iterations)
        .put("salt", b64(key.salt))
        .put("cipher", CIPHER)
        .put("iv", b64(iv))
        .put("data", b64(data))
        .toString(2)
}

/** Whether [text] is a backup [sealBackup] wrote (any scheme number), so a restore asks for the passphrase first. */
fun isEncryptedBackup(text: String): Boolean =
    text.trimStart().startsWith("{") &&
        runCatching { JSONObject(text).optString(ENCRYPTED_FORMAT_KEY).startsWith("vulcan-encrypted-") }
            .getOrDefault(false)

/**
 * The backup inside [text], decrypted with [passphrase]. Throws [WrongPassphraseException] when the passphrase doesn't
 * open it (or the file was changed), and [java.io.IOException] when it isn't an encrypted backup this version reads.
 * Slow (the key is derived again): call it off the UI thread.
 */
fun openBackup(text: String, passphrase: CharArray): String {
    val o = runCatching { JSONObject(text) }.getOrNull() ?: throw java.io.IOException("Not an encrypted backup")
    if (
        o.optString(ENCRYPTED_FORMAT_KEY) != ENCRYPTED_BACKUP_FORMAT ||
            o.optString("kdf") != KDF ||
            o.optString("cipher") != CIPHER
    )
        throw java.io.IOException("Encrypted with a newer version of Vulcan")
    val iterations = o.optInt("iterations", 0)
    if (iterations !in 1..MAX_KDF_ITERATIONS) throw java.io.IOException("Unreadable encrypted backup")
    val (salt, iv, data) =
        runCatching { Triple(unb64(o.getString("salt")), unb64(o.getString("iv")), unb64(o.getString("data"))) }
            .getOrNull()
            ?.takeIf { (s, i, _) -> s.isNotEmpty() && i.size == IV_BYTES }
            ?: throw java.io.IOException("Unreadable encrypted backup")
    val key = deriveBackupKey(passphrase, salt, iterations)
    val cipher = Cipher.getInstance(CIPHER)
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
    cipher.updateAAD(sealedHeader(iterations, salt))
    return try {
        cipher.doFinal(data).toString(Charsets.UTF_8)
    } catch (e: AEADBadTagException) {
        throw WrongPassphraseException()
    }
}

/** What the wrapper says about the key, bound into the tag: changing the rounds or the salt fails like a bad key. */
private fun sealedHeader(iterations: Int, salt: ByteArray) =
    "$ENCRYPTED_BACKUP_FORMAT\n$KDF\n$iterations\n${b64(salt)}\n$CIPHER".toByteArray(Charsets.UTF_8)

private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

private fun unb64(s: String) = Base64.getDecoder().decode(s)
