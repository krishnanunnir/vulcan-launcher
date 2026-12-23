package dev.vulcanlauncher.model

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupCryptoTest {
    private val backup =
        """{"format":"vulcan-backup-2","settings":{"cols":"5"},"home":{"items":[]},"note":"ünïcode ✓"}"""

    // Few rounds keep the tests fast; the file names its own count, so opening uses whatever it says.
    private fun key(pass: String = "correct horse") = newBackupKey(pass.toCharArray(), iterations = 1_000)

    @Test
    fun roundTrip() {
        val sealed = sealBackup(backup, key())
        assertEquals(backup, openBackup(sealed, "correct horse".toCharArray()))
    }

    @Test
    fun newKeysUseTheDefaultRounds() {
        val k = newBackupKey("p".toCharArray())
        assertEquals(BACKUP_KDF_ITERATIONS, k.iterations)
        assertEquals(32, k.key.size)
        assertEquals(backup, openBackup(sealBackup(backup, k), "p".toCharArray()))
    }

    @Test
    fun theFileHoldsNoPlainText() {
        val sealed = sealBackup(backup, key())
        assertFalse(sealed.contains("vulcan-backup-2"))
        assertFalse(sealed.contains("cols"))
        assertEquals(ENCRYPTED_BACKUP_FORMAT, JSONObject(sealed).getString("format"))
    }

    @Test
    fun eachWriteDiffers() {
        val k = key()
        assertNotEquals(sealBackup(backup, k), sealBackup(backup, k)) // a fresh IV each time
        assertNotEquals(key().salt.toList(), key().salt.toList())
    }

    @Test
    fun wrongPassphrase() {
        val sealed = sealBackup(backup, key())
        try {
            openBackup(sealed, "wrong".toCharArray())
            fail("opened with the wrong passphrase")
        } catch (_: WrongPassphraseException) {}
    }

    @Test
    fun changedDataFails() {
        val o = JSONObject(sealBackup(backup, key()))
        val data = Base64.getDecoder().decode(o.getString("data"))
        data[data.size / 2] = (data[data.size / 2].toInt() xor 1).toByte()
        o.put("data", Base64.getEncoder().encodeToString(data))
        assertWrong(o.toString())
    }

    @Test
    fun changedSaltOrRoundsFail() {
        val sealed = sealBackup(backup, key())
        assertWrong(JSONObject(sealed).put("iterations", 1_001).toString())
        val salt = Base64.getDecoder().decode(JSONObject(sealed).getString("salt"))
        salt[0] = (salt[0].toInt() xor 1).toByte()
        assertWrong(JSONObject(sealed).put("salt", Base64.getEncoder().encodeToString(salt)).toString())
    }

    @Test
    fun detection() {
        assertTrue(isEncryptedBackup(sealBackup(backup, key())))
        assertTrue(isEncryptedBackup("""{"format":"vulcan-encrypted-2"}"""))
        assertFalse(isEncryptedBackup(backup))
        assertFalse(isEncryptedBackup(""))
        assertFalse(isEncryptedBackup("not json"))
        assertFalse(isEncryptedBackup("""{"format":"something else"}"""))
        assertFalse(isEncryptedBackup("""[1,2]"""))
    }

    @Test
    fun unknownOrBrokenFilesAreRefusedNotGuessed() {
        val sealed = sealBackup(backup, key())
        assertIo("""{"format":"vulcan-encrypted-2"}""")
        assertIo(JSONObject(sealed).put("kdf", "scrypt").toString())
        assertIo(JSONObject(sealed).put("iterations", 0).toString())
        assertIo(JSONObject(sealed).put("iterations", 2_000_000_000).toString())
        assertIo(JSONObject(sealed).put("iv", "AAAA").toString())
        assertIo(JSONObject(sealed).put("data", "%%%").toString())
        assertIo(backup)
        assertIo("not json")
    }

    private fun assertWrong(text: String) {
        try {
            openBackup(text, "correct horse".toCharArray())
            fail("opened a changed file")
        } catch (_: WrongPassphraseException) {}
    }

    private fun assertIo(text: String) {
        try {
            openBackup(text, "correct horse".toCharArray())
            fail("opened $text")
        } catch (_: java.io.IOException) {}
    }
}
