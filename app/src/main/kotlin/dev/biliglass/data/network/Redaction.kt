package dev.biliglass.data.network

interface Diagnostics {
    fun logError(tag: String, message: String)

    object None : Diagnostics {
        override fun logError(tag: String, message: String) = Unit
    }
}

class AndroidLogDiagnostics(
    private val tag: String = "BiliGlassNet",
) : Diagnostics {
    override fun logError(tag: String, message: String) {
        android.util.Log.e(this.tag, "[$tag] $message")
    }
}

class RecordingDiagnostics : Diagnostics {
    private val lock = Any()
    private val _entries = mutableListOf<String>()
    val entries: List<String> get() = synchronized(lock) { _entries.toList() }

    override fun logError(tag: String, message: String) {
        synchronized(lock) { _entries.add("$tag: $message") }
    }

    fun clear() {
        synchronized(lock) { _entries.clear() }
    }
}

/** Redacts credentials, identity headers and signed URL parameters before logging. */
object Redaction {
    private val sensitiveQueryKeys = listOf(
        "sign",
        "signature",
        "token",
        "access_key",
        "access_token",
        "refresh_token",
        "sessdata",
        "bili_jct",
        "csrf",
        "auth",
        "key",
        "expires",
        "deadline",
        "upsig",
        "uparams",
    )
    private val queryPattern = Regex(
        "(?i)([?&#](?:${sensitiveQueryKeys.joinToString("|") { Regex.escape(it) }})=)[^&#]*",
    )
    private val userInfoPattern = Regex("(?i)(//)[^/@\\s]+@")
    private val sensitiveHeaders = setOf(
        "cookie",
        "set-cookie",
        "authorization",
        "proxy-authorization",
        "referer",
        "origin",
        "buvid",
        "x-bili-mid",
        "x-bili-aurora-eid",
        "x-bili-aurora-zone",
        "x-bili-metadata-bin",
        "x-bili-device-bin",
        "x-bili-fawkes-req-bin",
        "x-bili-gaia-vtoken",
    )

    fun isSensitiveHeader(name: String): Boolean {
        val lower = name.lowercase()
        return lower in sensitiveHeaders ||
            lower.startsWith("x-bili-") ||
            lower.contains("cookie") ||
            lower.contains("token") ||
            lower.contains("authorization")
    }

    fun isSensitiveQuery(name: String): Boolean = name.lowercase() in sensitiveQueryKeys

    fun redactUrl(raw: String): String =
        raw
            .replace(userInfoPattern, "$1[REDACTED]@")
            .replace(queryPattern) { match -> match.groupValues[1] + "[REDACTED]" }

    fun redactHeaders(headers: Iterable<Pair<String, String>>): List<String> =
        headers.map { (name, value) ->
            val safeValue = when {
                isSensitiveHeader(name) -> "[REDACTED]"
                value.contains("://") -> redactUrl(value)
                else -> value
            }
            "$name=$safeValue"
        }

    fun formatError(
        method: String,
        url: String,
        status: Int?,
        headers: Iterable<Pair<String, String>>,
        diagnosticId: String?,
    ): String = buildString {
        append(method).append(' ').append(redactUrl(url))
        if (status != null) append(" status=").append(status)
        append(" error=").append(diagnosticId ?: "unknown")
        val safeHeaders = redactHeaders(headers)
        if (safeHeaders.isNotEmpty()) {
            append(" headers={").append(safeHeaders.joinToString(", ")).append('}')
        }
    }
}
