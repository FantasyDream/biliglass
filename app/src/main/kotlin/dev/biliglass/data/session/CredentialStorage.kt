package dev.biliglass.data.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class StoredAccount(
    val accountId: Long,
    val cookies: Map<String, String> = emptyMap(),
    val accessKey: String? = null,
    val refreshToken: String? = null,
    val buvid: String? = null,
) {
    fun toCredentials(): AccountCredentials =
        AccountCredentials(
            accountId = accountId,
            cookies = cookies,
            accessKey = accessKey,
            refreshToken = refreshToken,
            buvid = buvid,
        )

    companion object {
        fun from(credentials: AccountCredentials): StoredAccount =
            StoredAccount(
                accountId = credentials.accountId,
                cookies = credentials.cookies,
                accessKey = credentials.accessKey,
                refreshToken = credentials.refreshToken,
                buvid = credentials.buvid,
            )
    }
}

@Serializable
data class StoredRoles(
    val main: Long? = null,
    val recommend: Long? = null,
    val video: Long? = null,
    val history: Long? = null,
) {
    fun roleId(role: AccountRole): Long? = when (role) {
        AccountRole.Main -> main
        AccountRole.Recommend -> recommend
        AccountRole.Video -> video
        AccountRole.History -> history
    }

    companion object {
        fun from(slots: Map<AccountRole, Long?>): StoredRoles =
            StoredRoles(
                main = slots[AccountRole.Main],
                recommend = slots[AccountRole.Recommend],
                video = slots[AccountRole.Video],
                history = slots[AccountRole.History],
            )
    }
}

@Serializable
data class StoredSessionData(
    val epoch: Long = 0,
    val roleEpochs: Map<String, Long> = emptyMap(),
    val roles: StoredRoles = StoredRoles(),
    val accounts: List<StoredAccount> = emptyList(),
)

/** Encrypted-at-rest persistence boundary. Plain-text credential JSON must never hit disk. */
interface CredentialPersistence {
    suspend fun load(): StoredSessionData?
    suspend fun save(data: StoredSessionData)
}

class InMemoryCredentialPersistence(initial: StoredSessionData? = null) : CredentialPersistence {
    @Volatile var stored: StoredSessionData? = initial

    override suspend fun load(): StoredSessionData? = stored

    override suspend fun save(data: StoredSessionData) {
        stored = data
    }
}

interface CredentialCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

/** AES-256-GCM with a random 12-byte IV prefixed to the ciphertext. */
class AesGcmCredentialCipher(
    private val keyProvider: () -> SecretKey,
) : CredentialCipher {
    private val random = SecureRandom()

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= IV_BYTES + TAG_BYTES) { "ciphertext is too short" }
        val iv = ciphertext.copyOfRange(0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext, IV_BYTES, ciphertext.size - IV_BYTES)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
    }
}

/** Android Keystore backed key; the key material never leaves the keystore. */
class AndroidKeystoreCredentialCipher(
    private val alias: String = "biliglass.session.v1",
) : CredentialCipher {
    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        // Android Keystore keys with randomized encryption required generate the IV themselves;
        // passing a caller-supplied GCMParameterSpec here throws InvalidAlgorithmParameterException.
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        val iv = cipher.iv
        require(iv.size == IV_BYTES) { "unexpected GCM IV size: ${iv.size}" }
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= IV_BYTES + TAG_BYTES) { "ciphertext is too short" }
        val iv = ciphertext.copyOfRange(0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext, IV_BYTES, ciphertext.size - IV_BYTES)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = 16
    }
}

class EncryptedFileCredentialPersistence(
    private val file: File,
    private val cipher: CredentialCipher,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : CredentialPersistence {
    override suspend fun load(): StoredSessionData? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val plaintext = cipher.decrypt(file.readBytes())
        json.decodeFromString(StoredSessionData.serializer(), plaintext.decodeToString())
    }

    override suspend fun save(data: StoredSessionData) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val encrypted = cipher.encrypt(json.encodeToString(data).encodeToByteArray())
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeBytes(encrypted)
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace credential file")
            }
        }
    }
}
