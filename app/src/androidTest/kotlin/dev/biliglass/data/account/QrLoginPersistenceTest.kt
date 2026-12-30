package dev.biliglass.data.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.AndroidKeystoreCredentialCipher
import dev.biliglass.data.session.EncryptedFileCredentialPersistence
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end coverage of the QR confirm persistence path that crashed on device: AndroidKeyStore
 * encryption -> encrypted file save -> reload with a fresh store/cipher instance.
 */
@RunWith(AndroidJUnit4::class)
class QrLoginPersistenceTest {
    @Test
    fun confirmedQrLoginPersistsThroughRealKeystoreAndReloads() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val file = File(context.cacheDir, "qr-login-test/accounts.enc")
        file.delete()
        val alias = "biliglass.test.qr.v1"
        val store = AccountStore(
            persistence = EncryptedFileCredentialPersistence(
                file = file,
                cipher = AndroidKeystoreCredentialCipher(alias = alias),
            ),
        )
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 42,
                cookies = mapOf("SESSDATA" to "sess-value", "bili_jct" to "csrf-value"),
                refreshToken = "refresh-1",
            ),
        )
        assertEquals(42L, store.snapshot(AccountRole.Main).accountId)

        val reloaded = AccountStore(
            persistence = EncryptedFileCredentialPersistence(
                file = file,
                cipher = AndroidKeystoreCredentialCipher(alias = alias),
            ),
        )
        reloaded.load()
        val snapshot = reloaded.snapshot(AccountRole.Main)
        assertEquals(42L, snapshot.accountId)
        assertEquals("sess-value", snapshot.credentials?.cookies?.get("SESSDATA"))
        assertEquals("refresh-1", snapshot.credentials?.refreshToken)
        file.delete()
        Unit
    }
}
