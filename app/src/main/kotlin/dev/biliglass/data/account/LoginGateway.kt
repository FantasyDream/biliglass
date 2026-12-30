package dev.biliglass.data.account

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.BiliLoginMappers
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.NavProfileDto
import dev.biliglass.data.contract.QrGenerateDto
import dev.biliglass.data.contract.QrLoginCookieParser
import dev.biliglass.data.contract.QrPollDto
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BilibiliErrorMapper
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.message.MessageUnreadCenter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

sealed interface QrPollOutcome {
    data object Waiting : QrPollOutcome
    data object Scanned : QrPollOutcome
    data object Expired : QrPollOutcome
    data class Confirmed(
        val accountId: Long,
        val profile: NavProfileDto?,
    ) : QrPollOutcome
}

enum class LoginMethod(val label: String) {
    Qr("扫码"),
    Cookie("Cookie"),
    Password("密码"),
    Sms("短信"),
}

data class LoginCapabilities(
    val qr: Boolean = true,
    val cookie: Boolean = true,
    val password: Boolean = true,
    val sms: Boolean = true,
)

data class LoginSessionResult(
    val accountId: Long,
    val profile: NavProfileDto?,
)

data class PasswordKey(
    val hash: String,
    val key: String,
)

data class LoginChallenge(
    val geeChallenge: String? = null,
    val geeSeccode: String? = null,
    val geeValidate: String? = null,
    val recaptchaToken: String? = null,
)

data class SmsSendResult(
    val captchaKey: String?,
    val message: String,
)

/** Parses a browser Cookie header pasted by the user. Keeps values verbatim. */
object CookieStringParser {
    private val validName = Regex("^[A-Za-z0-9_.-]+$")
    private val required = listOf("SESSDATA", "bili_jct", "DedeUserID")

    fun parse(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        raw.replace("\r", "\n")
            .split(';', '\n')
            .forEach { part ->
                val segment = part.trim().removePrefix("Cookie:").trim()
                val index = segment.indexOf('=')
                if (index <= 0) return@forEach
                val name = segment.substring(0, index).trim()
                var value = segment.substring(index + 1).trim()
                if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length - 1)
                }
                if (!validName.matches(name) || value.isEmpty()) return@forEach
                if (value.any { it == '\u0000' || it == '\n' || it == '\r' }) return@forEach
                result[name] = value
            }
        return result
    }

    fun validate(cookies: Map<String, String>): String? {
        val missing = required.filter { cookies[it].isNullOrBlank() }
        if (missing.isNotEmpty()) return "Cookie 缺少必要字段：${missing.joinToString("、")}"
        val mid = cookies["DedeUserID"]?.toLongOrNull()
        if (mid == null || mid <= 0L) return "Cookie 中的 DedeUserID 格式无效"
        return null
    }

    fun accountId(cookies: Map<String, String>): Long? =
        cookies["DedeUserID"]?.toLongOrNull()?.takeIf { it > 0L }
}

/** Pure-Java RSA PKCS#1 password encryption used by the web passport endpoint. */
object RsaPasswordCipher {
    fun encrypt(salt: String, password: String, pemKey: String): String {
        val cleaned = pemKey
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .filterNot(Char::isWhitespace)
        val keyBytes = Base64.getDecoder().decode(cleaned)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return Base64.getEncoder().encodeToString(
            cipher.doFinal((salt + password).toByteArray(Charsets.UTF_8)),
        )
    }
}

object LoginRiskMapper {
    private val verificationCodes = setOf(
        -352,
        -412,
        -105,
        -662,
        -509,
        1006,
        86002,
        86003,
        86203,
        12025,
        12044,
        12061,
        21000,
    )
    private val verificationWords = listOf("验证", "风控", "安全", "captcha", "geetest", "频繁")

    fun mapBusiness(code: Int, message: String?): DomainError {
        val text = message?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        if (code in verificationCodes) {
            return DomainError.Verification(
                message = text ?: "需要完成安全验证，请改用扫码登录或 Cookie 导入",
                diagnosticId = "login-verify:$code",
            )
        }
        return when (code) {
            -629 -> DomainError.BusinessRejected(
                message = text ?: "账号或密码错误",
                diagnosticId = "login:-629",
            )
            -653 -> DomainError.BusinessRejected(
                message = text ?: "手机号格式错误",
                diagnosticId = "login:-653",
            )
            else -> BilibiliErrorMapper.mapBusiness(code, message)
        }
    }

    fun mapStatusMessage(status: Int, message: String?): DomainError {
        val text = message?.trim()?.takeIf { it.isNotEmpty() }
        if (status == 2) {
            return DomainError.Verification(
                message = text ?: "本次登录环境存在风险，需要使用手机号验证或绑定",
                diagnosticId = "login-status:2",
            )
        }
        if (text != null && verificationWords.any { text.contains(it, ignoreCase = true) }) {
            return DomainError.Verification(
                message = text,
                diagnosticId = "login-status:$status",
            )
        }
        return DomainError.BusinessRejected(
            message = text ?: "登录未完成（状态 $status）",
            diagnosticId = "login-status:$status",
        )
    }

    fun verificationRequired(message: String, diagnostic: String = "login-verification"): DomainError =
        DomainError.Verification(message = message, diagnosticId = diagnostic)
}

/** QR, Cookie, password and SMS login plus profile/logout wiring over the session store. */
class LoginGateway(
    private val api: ApiClient,
    private val accountStore: AccountStore,
    private val passportBaseUrl: HttpUrl = "https://passport.bilibili.com/".toHttpUrl(),
) {
    fun capabilities(): LoginCapabilities = LoginCapabilities()

    suspend fun generateQr(): ApiResult<QrGenerateDto> =
        api.getEnvelope(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/qrcode/generate"),
            queryKey = "qr-generate",
        ).mapContract(BiliLoginMappers::parseQrGenerate)

    suspend fun pollQr(qrCodeKey: String): ApiResult<QrPollOutcome> {
        val result = api.getEnvelope(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/qrcode/poll"),
            query = mapOf("qrcode_key" to qrCodeKey),
            queryKey = "qr-poll",
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> handlePoll(result.value.responseHeaders, result.httpStatus, result.value.data)
        }
    }

    private suspend fun handlePoll(
        headers: Map<String, List<String>>,
        httpStatus: Int,
        rawData: JsonElement?,
    ): ApiResult<QrPollOutcome> {
        val envelope = ApiEnvelope(0, "OK", rawData, headers)
        val poll: QrPollDto = try {
            BiliLoginMappers.parseQrPoll(envelope)
        } catch (_: Exception) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("登录轮询响应解析失败", "qr-poll-parse"),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                diagnostic = "qr-poll-parse",
            )
        }
        return when (poll.code) {
            0 -> confirmLogin(poll, headers, httpStatus)
            86101 -> ApiResult.Success(QrPollOutcome.Waiting, httpStatus = httpStatus)
            86090 -> ApiResult.Success(QrPollOutcome.Scanned, httpStatus = httpStatus)
            86038 -> ApiResult.Success(QrPollOutcome.Expired, httpStatus = httpStatus)
            else -> ApiResult.Failure(
                error = DomainError.BusinessRejected(
                    message = poll.message.ifBlank { "扫码登录失败 (${poll.code})" },
                    diagnosticId = "qr-code-${poll.code}",
                ),
                layer = FailureLayer.Business,
                httpStatus = httpStatus,
                businessCode = poll.code,
                diagnostic = "qr-code-${poll.code}",
            )
        }
    }

    private suspend fun confirmLogin(
        poll: QrPollDto,
        headers: Map<String, List<String>>,
        httpStatus: Int,
    ): ApiResult<QrPollOutcome> {
        val cookies = QrLoginCookieParser.parse(
            setCookieHeaders = headers["set-cookie"].orEmpty(),
            redirectUrl = poll.url,
        )
        val mid = cookies["DedeUserID"]?.toLongOrNull()
        if (mid == null || mid <= 0L || cookies["SESSDATA"].isNullOrBlank()) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("登录成功但缺少必要凭据", "qr-missing-credentials"),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                diagnostic = "qr-missing-credentials",
            )
        }
        val persisted = persistCredentials(
            cookies = cookies,
            refreshToken = poll.refreshToken,
            role = AccountRole.Main,
            httpStatus = httpStatus,
        )
        return when (persisted) {
            is ApiResult.Failure -> persisted
            is ApiResult.Success -> ApiResult.Success(
                QrPollOutcome.Confirmed(persisted.value.accountId, persisted.value.profile),
                httpStatus = httpStatus,
            )
        }
    }

    /**
     * Imports a pasted Cookie header and verifies it against /x/web-interface/nav. If verification
     * fails, the previous slot credentials are restored so a bad paste never replaces a session.
     */
    suspend fun importCookie(
        rawCookie: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LoginSessionResult> {
        val cookies = CookieStringParser.parse(rawCookie)
        val validationError = CookieStringParser.validate(cookies)
        if (validationError != null) {
            return ApiResult.Failure(
                error = DomainError.BusinessRejected(validationError, "cookie-invalid"),
                layer = FailureLayer.Business,
                diagnostic = "cookie-invalid",
            )
        }
        val declaredMid = CookieStringParser.accountId(cookies)
            ?: return ApiResult.Failure(
                error = DomainError.BusinessRejected("Cookie 中的 DedeUserID 格式无效", "cookie-mid-invalid"),
                layer = FailureLayer.Business,
                diagnostic = "cookie-mid-invalid",
            )
        val previousSnapshot = accountStore.snapshot(role)
        val previousAnonymous = role == AccountRole.History &&
            previousSnapshot.isAnonymous && previousSnapshot.resolvedFrom == AccountRole.History
        val previous = if (role == AccountRole.History && previousSnapshot.resolvedFrom == AccountRole.Main) {
            null
        } else {
            previousSnapshot.credentials
        }
        val credentials = AccountCredentials(
            accountId = declaredMid,
            cookies = cookies,
            buvid = cookies["buvid3"],
        )
        val currentMain = if (role == AccountRole.Main) accountStore.snapshot(AccountRole.Main) else null
        val oldMainId = currentMain?.accountId
        val preserveMain = currentMain?.isAuthenticated == true && currentMain.accountId != declaredMid
        try {
            accountStore.setRole(role, credentials)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("登录凭据保存失败", "credential-persist-failed"),
                layer = FailureLayer.Protocol,
                diagnostic = "credential-persist-failed",
            )
        }
        val nav = fetchProfile(role)
        return when (nav) {
            is ApiResult.Success -> {
                val profile = nav.value
                if (!profile.isLogin) {
                    restoreCredentials(role, previous, previousAnonymous)
                    return ApiResult.Failure(
                        error = DomainError.BusinessRejected("Cookie 无效或已过期，请重新获取（必要时完成安全验证）", "cookie-rejected"),
                        layer = FailureLayer.Business,
                        diagnostic = "cookie-rejected",
                    )
                }
                if (profile.mid > 0L && profile.mid != declaredMid) {
                    restoreCredentials(role, previous, previousAnonymous)
                    return ApiResult.Failure(
                        error = DomainError.BusinessRejected("Cookie 归属账号与 DedeUserID 不一致", "cookie-mid-mismatch"),
                        layer = FailureLayer.Business,
                        diagnostic = "cookie-mid-mismatch",
                    )
                }
                val preservedMainCredentials = currentMain?.credentials
                if (preserveMain && preservedMainCredentials != null) {
                    accountStore.setRole(AccountRole.Main, preservedMainCredentials)
                    accountStore.saveAccount(credentials)
                } else {
                    syncSharedRolesAfterMainLogin(oldMainId, role, credentials)
                }
                ApiResult.Success(LoginSessionResult(profile.mid.takeIf { it > 0L } ?: declaredMid, profile))
            }
            is ApiResult.Failure -> {
                restoreCredentials(role, previous, previousAnonymous)
                when (val error = nav.error) {
                    is DomainError.LoginExpired -> ApiResult.Failure(
                        error = DomainError.BusinessRejected(
                            message = error.message.ifBlank { "Cookie 无效或已过期，请重新获取" },
                            diagnosticId = "cookie-expired",
                        ),
                        layer = FailureLayer.Business,
                        httpStatus = nav.httpStatus,
                        diagnostic = "cookie-expired",
                    )
                    else -> nav
                }
            }
        }
    }

    private suspend fun restoreCredentials(
        role: AccountRole,
        previous: AccountCredentials?,
        previousAnonymous: Boolean = false,
    ) {
        try {
            if (previousAnonymous) {
                accountStore.setAnonymousRole(role)
            } else {
                accountStore.setRole(role, previous)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Best effort; the failed import is already reported to the caller.
        }
    }

    suspend fun fetchPasswordKey(): ApiResult<PasswordKey> =
        api.getEnvelope(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/key"),
            queryKey = "password-key",
        ).mapContract { envelope ->
            val data = envelope.data as? JsonObject
                ?: throw ContractParseException("缺少 key 数据")
            val hash = data["hash"].asStringOrNull()?.takeIf { it.isNotBlank() }
                ?: throw ContractParseException("缺少密码盐值 hash")
            val key = data["key"].asStringOrNull()?.takeIf { it.isNotBlank() }
                ?: throw ContractParseException("缺少密码公钥 key")
            PasswordKey(hash = hash, key = key)
        }

    suspend fun loginWithPassword(
        username: String,
        password: String,
        challenge: LoginChallenge = LoginChallenge(),
    ): ApiResult<LoginSessionResult> {
        val name = username.trim()
        if (name.isEmpty() || password.isEmpty()) {
            return loginRejected("请输入账号和密码", "login-fields-required")
        }
        val key = when (val result = fetchPasswordKey()) {
            is ApiResult.Failure -> return result
            is ApiResult.Success -> result.value
        }
        val encrypted = try {
            RsaPasswordCipher.encrypt(key.hash, password, key.key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("密码加密失败，请稍后重试", "password-encrypt-failed"),
                layer = FailureLayer.Protocol,
                diagnostic = "password-encrypt-failed",
            )
        }
        val form = buildMap {
            put("username", name)
            put("password", encrypted)
            put("keep_cookie", "true")
            put("source", "main-fe-header")
            put("go_url", "https://www.bilibili.com")
            challenge.geeChallenge?.takeIf { it.isNotBlank() }?.let { put("gee_challenge", it) }
            challenge.geeSeccode?.takeIf { it.isNotBlank() }?.let { put("gee_seccode", it) }
            challenge.geeValidate?.takeIf { it.isNotBlank() }?.let { put("gee_validate", it) }
            challenge.recaptchaToken?.takeIf { it.isNotBlank() }?.let { put("recaptcha_token", it) }
        }
        val response = api.postForm(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/login"),
            form = form,
            queryKey = "password-login",
            readOnly = false,
        )
        return handleLoginResponse(response)
    }

    suspend fun sendSmsCode(
        tel: String,
        countryCode: String = "86",
        challenge: LoginChallenge = LoginChallenge(),
    ): ApiResult<SmsSendResult> {
        val phone = tel.trim()
        val cid = countryCode.trim().ifEmpty { "86" }
        if (!Regex("^\\d{6,15}$").matches(phone)) {
            return loginRejected("请输入正确的手机号", "sms-phone-invalid")
        }
        val csrf = accountStore.snapshot(AccountRole.Main).credentials?.cookies?.get("bili_jct")
        val form = buildMap {
            put("tel", phone)
            put("cid", cid)
            put("source", "main-fe-header")
            if (!csrf.isNullOrBlank()) put("csrf", csrf)
            challenge.geeChallenge?.takeIf { it.isNotBlank() }?.let { put("gee_challenge", it) }
            challenge.geeSeccode?.takeIf { it.isNotBlank() }?.let { put("gee_seccode", it) }
            challenge.geeValidate?.takeIf { it.isNotBlank() }?.let { put("gee_validate", it) }
            challenge.recaptchaToken?.takeIf { it.isNotBlank() }?.let { put("recaptcha_token", it) }
        }
        val response = api.postForm(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/sms/send"),
            form = form,
            queryKey = "sms-send",
            readOnly = false,
        )
        return when (response) {
            is ApiResult.Failure -> mapLoginFailure(response)
            is ApiResult.Success -> {
                val data = response.value.data as? JsonObject
                val recaptchaUrl = data?.get("recaptcha_url").asStringOrNull()
                if (!recaptchaUrl.isNullOrBlank()) {
                    return ApiResult.Failure(
                        error = LoginRiskMapper.verificationRequired(
                            "短信发送需要完成图形或极验验证，当前客户端无法完成，请改用扫码登录或 Cookie 导入",
                            "sms-captcha-required",
                        ),
                        layer = FailureLayer.Business,
                        httpStatus = response.httpStatus,
                        diagnostic = "sms-captcha-required",
                    )
                }
                val captchaKey = data?.get("captcha_key").asStringOrNull()?.takeIf { it.isNotBlank() }
                val message = data?.get("message").asStringOrNull()?.takeIf { it.isNotBlank() }
                    ?: response.value.message.ifBlank { "验证码已发送" }
                ApiResult.Success(
                    SmsSendResult(captchaKey = captchaKey, message = message),
                    httpStatus = response.httpStatus,
                )
            }
        }
    }

    suspend fun loginBySms(
        tel: String,
        code: String,
        captchaKey: String? = null,
        countryCode: String = "86",
        challenge: LoginChallenge = LoginChallenge(),
    ): ApiResult<LoginSessionResult> {
        val phone = tel.trim()
        val smsCode = code.trim()
        val cid = countryCode.trim().ifEmpty { "86" }
        if (!Regex("^\\d{6,15}$").matches(phone) || smsCode.isEmpty()) {
            return loginRejected("请输入手机号和短信验证码", "sms-fields-required")
        }
        val csrf = accountStore.snapshot(AccountRole.Main).credentials?.cookies?.get("bili_jct")
        val form = buildMap {
            put("tel", phone)
            put("code", smsCode)
            put("cid", cid)
            put("source", "main-fe-header")
            captchaKey?.takeIf { it.isNotBlank() }?.let { put("captcha_key", it) }
            if (!csrf.isNullOrBlank()) put("csrf", csrf)
            challenge.geeChallenge?.takeIf { it.isNotBlank() }?.let { put("gee_challenge", it) }
            challenge.geeSeccode?.takeIf { it.isNotBlank() }?.let { put("gee_seccode", it) }
            challenge.geeValidate?.takeIf { it.isNotBlank() }?.let { put("gee_validate", it) }
            challenge.recaptchaToken?.takeIf { it.isNotBlank() }?.let { put("recaptcha_token", it) }
        }
        val response = api.postForm(
            role = AccountRole.Main,
            path = passportUrl("x/passport-login/web/login/sms"),
            form = form,
            queryKey = "sms-login",
            readOnly = false,
        )
        return handleLoginResponse(response)
    }

    private suspend fun handleLoginResponse(
        response: ApiResult<ApiEnvelope>,
    ): ApiResult<LoginSessionResult> = when (response) {
        is ApiResult.Failure -> mapLoginFailure(response)
        is ApiResult.Success -> {
            val envelope = response.value
            val data = envelope.data as? JsonObject
            val status = data?.get("status").asExactLong()?.toInt() ?: 0
            if (status != 0) {
                val message = data?.get("message").asStringOrNull()
                    ?: envelope.message.takeIf { it.isNotBlank() }
                return ApiResult.Failure(
                    error = LoginRiskMapper.mapStatusMessage(status, message),
                    layer = FailureLayer.Business,
                    httpStatus = response.httpStatus,
                    businessCode = status,
                    diagnostic = "login-status:$status",
                )
            }
            val url = data?.get("url").asStringOrNull()
            val refreshToken = data?.get("refresh_token").asStringOrNull()
            val cookies = QrLoginCookieParser.parse(
                setCookieHeaders = envelope.responseHeaders["set-cookie"].orEmpty(),
                redirectUrl = url,
            )
            val mid = cookies["DedeUserID"]?.toLongOrNull()
            if (mid == null || mid <= 0L || cookies["SESSDATA"].isNullOrBlank()) {
                return ApiResult.Failure(
                    error = LoginRiskMapper.verificationRequired(
                        "登录未返回完整凭据，可能需要完成安全验证；请尝试扫码登录或 Cookie 导入",
                        "login-missing-credentials",
                    ),
                    layer = FailureLayer.Business,
                    httpStatus = response.httpStatus,
                    diagnostic = "login-missing-credentials",
                )
            }
            persistCredentials(
                cookies = cookies,
                refreshToken = refreshToken,
                role = AccountRole.Main,
                httpStatus = response.httpStatus,
            )
        }
    }

    private suspend fun persistCredentials(
        cookies: Map<String, String>,
        refreshToken: String?,
        role: AccountRole,
        httpStatus: Int,
    ): ApiResult<LoginSessionResult> {
        val mid = cookies["DedeUserID"]?.toLongOrNull()
        if (mid == null || mid <= 0L || cookies["SESSDATA"].isNullOrBlank()) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("登录成功但缺少必要凭据", "qr-missing-credentials"),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                diagnostic = "qr-missing-credentials",
            )
        }
        val currentMain = if (role == AccountRole.Main) accountStore.snapshot(AccountRole.Main) else null
        val oldMainId = currentMain?.accountId
        val preserveMain = currentMain?.isAuthenticated == true && currentMain.accountId != mid
        val newCredentials = AccountCredentials(
            accountId = mid,
            cookies = cookies,
            refreshToken = refreshToken,
            buvid = cookies["buvid3"],
        )
        if (preserveMain) {
            try {
                accountStore.saveAccount(newCredentials)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return ApiResult.Failure(
                    error = DomainError.ProtocolFailure("登录凭据保存失败", "credential-persist-failed"),
                    layer = FailureLayer.Protocol,
                    httpStatus = httpStatus,
                    diagnostic = "credential-persist-failed",
                )
            }
            return ApiResult.Success(LoginSessionResult(mid, profile = null), httpStatus = httpStatus)
        }
        try {
            accountStore.setRole(role, newCredentials)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure("登录凭据保存失败", "credential-persist-failed"),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                diagnostic = "credential-persist-failed",
            )
        }
        syncSharedRolesAfterMainLogin(oldMainId, role, newCredentials)
        val profile = runCatching { fetchProfile(role) }.getOrNull()?.let { nav ->
            if (nav is ApiResult.Success) nav.value else null
        }
        return ApiResult.Success(LoginSessionResult(mid, profile), httpStatus = httpStatus)
    }

    private fun mapLoginFailure(failure: ApiResult.Failure): ApiResult.Failure {
        val code = failure.businessCode ?: return failure
        val mapped = LoginRiskMapper.mapBusiness(code, failure.error.message)
        return ApiResult.Failure(
            error = mapped,
            layer = if (mapped is DomainError.Verification) FailureLayer.Business else failure.layer,
            httpStatus = failure.httpStatus,
            businessCode = code,
            diagnostic = mapped.diagnosticId ?: failure.diagnostic,
        )
    }

    private fun loginRejected(message: String, diagnostic: String): ApiResult.Failure =
        ApiResult.Failure(
            error = DomainError.BusinessRejected(message, diagnostic),
            layer = FailureLayer.Business,
            diagnostic = diagnostic,
        )

    suspend fun fetchProfile(role: AccountRole = AccountRole.Main): ApiResult<NavProfileDto> =
        api.getEnvelope(
            role = role,
            path = "/x/web-interface/nav",
            queryKey = "nav-profile",
        ).mapContract(BiliLoginMappers::parseNav)

    suspend fun logout() = logout(AccountRole.Main)

    suspend fun logout(role: AccountRole) {
        val snapshot = accountStore.snapshot(role)
        val csrf = snapshot.credentials?.cookies?.get("bili_jct")
        if (!csrf.isNullOrBlank()) {
            runCatching {
                api.postForm(
                    role = role,
                    path = passportUrl("login/exit/v2"),
                    form = mapOf("biliCSRF" to csrf, "csrf" to csrf),
                    queryKey = "logout",
                    readOnly = false,
                )
            }
        }
        accountStore.logout(role)
        MessageUnreadCenter.clear()
    }

    /** Logs one account out of every local role slot, revoking the server session via any occupied slot. */
    suspend fun logoutAccount(accountId: Long): Boolean {
        val credentials = accountStore.accountCredentials(accountId) ?: return false
        val roleForLogout = if (accountStore.snapshot(AccountRole.Main).accountId == accountId) {
            AccountRole.Main
        } else {
            AccountRole.entries.firstOrNull { role ->
                role != AccountRole.Main &&
                    accountStore.snapshot(role).accountId == accountId &&
                    accountStore.snapshot(role).resolvedFrom == role
            }
        }
        val csrf = credentials.cookies["bili_jct"]
        if (roleForLogout != null && !csrf.isNullOrBlank()) {
            runCatching {
                api.postForm(
                    role = roleForLogout,
                    path = passportUrl("login/exit/v2"),
                    form = mapOf("biliCSRF" to csrf, "csrf" to csrf),
                    queryKey = "logout-account",
                    readOnly = false,
                )
            }
        }
        val loggedOut = accountStore.logoutAccount(accountId)
        if (loggedOut) MessageUnreadCenter.clear()
        return loggedOut
    }

    private suspend fun syncSharedRolesAfterMainLogin(
        oldMainId: Long?,
        role: AccountRole,
        credentials: AccountCredentials,
    ) {
        if (role != AccountRole.Main || oldMainId == null || oldMainId == credentials.accountId) return
        AccountRole.entries
            .filter { it != AccountRole.Main && it != AccountRole.History }
            .filter { accountStore.snapshot(it).accountId == oldMainId }
            .forEach { sharedRole ->
                if (accountStore.snapshot(sharedRole).accountId == oldMainId) {
                    accountStore.setRole(sharedRole, credentials)
                }
            }
    }

    private fun passportUrl(path: String): String =
        (passportBaseUrl.resolve(path) ?: error("cannot resolve passport path: $path")).toString()
}
