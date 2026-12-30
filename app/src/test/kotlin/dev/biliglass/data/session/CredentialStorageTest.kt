package dev.biliglass.data.session

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class CredentialStorageTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun cipher(): CredentialCipher =
        AesGcmCredentialCipher {
            SecretKeySpec(ByteArray(32) { index -> (index + 7).toByte() }, "AES")
        }

    private fun secretAccount(): AccountCredentials = AccountCredentials(
        accountId = 1001L,
        cookies = mapOf(
            "SESSDATA" to "super-secret-sess",
            "bili_jct" to "secret-csrf",
            "DedeUserID" to "1001",
        ),
        accessKey = "secret-access-key",
        refreshToken = "secret-refresh-token",
        buvid = "secret-buvid",
    )

    @Test
    fun credentialsAreEncryptedAtRestAndRestoredWithRoleEpochs() = runTest {
        val file = File(temporaryFolder.newFolder("session"), "accounts.enc")
        val store = AccountStore(EncryptedFileCredentialPersistence(file, cipher()))
        val account = secretAccount()
        store.setRole(AccountRole.Main, account)
        store.setRole(AccountRole.Video, account)
        store.setRole(AccountRole.Recommend, AccountCredentials(2002L, cookies = mapOf("SESSDATA" to "second-secret")))

        assertTrue(file.exists())
        val raw = file.readBytes().decodeToString()
        listOf(
            "SESSDATA",
            "super-secret-sess",
            "secret-csrf",
            "secret-access-key",
            "secret-refresh-token",
            "secret-buvid",
            "second-secret",
            "\"cookies\"",
        ).forEach { plaintext ->
            assertFalse("plaintext leaked: $plaintext", raw.contains(plaintext))
        }

        val reloaded = AccountStore(EncryptedFileCredentialPersistence(file, cipher()))
        reloaded.load()
        val router = SessionRouter(reloaded)
        val main = router.snapshot(AccountRole.Main)
        assertEquals(1001L, main.accountId)
        assertEquals("super-secret-sess", main.credentials?.cookies?.get("SESSDATA"))
        assertEquals("secret-access-key", main.credentials?.accessKey)
        assertEquals("secret-refresh-token", main.credentials?.refreshToken)
        assertEquals("secret-buvid", main.credentials?.buvid)
        assertEquals(main.epoch, router.snapshot(AccountRole.Main).epoch)
        assertEquals(1001L, router.snapshot(AccountRole.Video).accountId)
        assertEquals(2002L, router.snapshot(AccountRole.Recommend).accountId)
        // History was not explicitly bound, so it resolves to Main after reload.
        assertEquals(1001L, router.snapshot(AccountRole.History).accountId)
        assertEquals(AccountRole.Main, router.snapshot(AccountRole.History).resolvedFrom)
        assertTrue(reloaded.epoch.value > 0L)
    }

    @Test
    fun tamperedCiphertextFailsClosedOnLoad() = runTest {
        val file = File(temporaryFolder.newFolder("tamper"), "accounts.enc")
        val store = AccountStore(EncryptedFileCredentialPersistence(file, cipher()))
        store.setRole(AccountRole.Main, secretAccount())
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)

        val reloaded = AccountStore(EncryptedFileCredentialPersistence(file, cipher()))
        val failed = runCatching { reloaded.load() }.isFailure
        assertTrue(failed)
        assertTrue(reloaded.snapshot(AccountRole.Main).isAnonymous)
    }

    @Test
    fun filePersistenceWritesAtomicallyAndDoesNotLeaveTempFile() = runTest {
        val directory = temporaryFolder.newFolder("atomic")
        val file = File(directory, "accounts.enc")
        val persistence = EncryptedFileCredentialPersistence(file, cipher())
        val store = AccountStore(persistence)
        store.setRole(AccountRole.Main, secretAccount())
        store.setRole(AccountRole.Main, AccountCredentials(2002L, cookies = mapOf("SESSDATA" to "next-secret")))

        assertTrue(file.exists())
        assertFalse(File(directory, "accounts.enc.tmp").exists())
        val reloaded = AccountStore(EncryptedFileCredentialPersistence(file, cipher()))
        reloaded.load()
        assertEquals(2002L, reloaded.snapshot(AccountRole.Main).accountId)
        assertEquals("next-secret", reloaded.snapshot(AccountRole.Main).credentials?.cookies?.get("SESSDATA"))
    }
}
