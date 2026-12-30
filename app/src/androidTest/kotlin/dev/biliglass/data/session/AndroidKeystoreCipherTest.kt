package dev.biliglass.data.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreCipherTest {
    @Test
    fun keystoreCipherUsesGeneratedIvAndRoundTrips() {
        val cipher = AndroidKeystoreCredentialCipher(alias = "biliglass.test.cipher.v1")
        val plaintext = """{"cookies":{"SESSDATA":"redacted"}}""".encodeToByteArray()
        val first = cipher.encrypt(plaintext)
        val second = cipher.encrypt(plaintext)
        assertFalse(first.contentEquals(plaintext))
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plaintext, cipher.decrypt(first))
        assertArrayEquals(plaintext, cipher.decrypt(second))
    }

    @Test
    fun encryptedFilePersistenceStoresOnlyCiphertext() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val file = File(context.cacheDir, "session-test/accounts.enc")
        file.delete()
        val persistence = EncryptedFileCredentialPersistence(
            file = file,
            cipher = AndroidKeystoreCredentialCipher(alias = "biliglass.test.file.v1"),
        )
        val data = StoredSessionData(
            epoch = 3,
            roleEpochs = mapOf("main" to 3),
            roles = StoredRoles(main = 42),
            accounts = listOf(
                StoredAccount(
                    accountId = 42,
                    cookies = mapOf("SESSDATA" to "secret-cookie-value"),
                    refreshToken = "secret-refresh",
                ),
            ),
        )
        persistence.save(data)
        val raw = file.readBytes().decodeToString()
        assertFalse(raw.contains("secret-cookie-value"))
        assertFalse(raw.contains("secret-refresh"))
        val loaded = EncryptedFileCredentialPersistence(
            file = file,
            cipher = AndroidKeystoreCredentialCipher(alias = "biliglass.test.file.v1"),
        ).load()
        assertTrue(loaded == data)
        file.delete()
        Unit
    }
}
