package dev.biliglass.data.live

import java.net.URLEncoder
import java.security.MessageDigest

/** App-scoped request signing for public live discovery endpoints used by the Android client. */
object LiveAppSigner {
    fun sign(
        params: Map<String, String>,
        timestampSeconds: Long,
    ): Map<String, String> {
        val signed = params.toMutableMap()
        signed["appkey"] = APP_KEY
        signed["ts"] = timestampSeconds.toString()
        val query = signed.toSortedMap().entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        signed["sign"] = md5Hex(query + APP_SECRET)
        return signed
    }

    fun headers(buvid: String? = null): Map<String, String> = mapOf(
        "buvid" to (buvid?.takeIf { it.isNotBlank() } ?: FALLBACK_BUVID),
        "fp_local" to FALLBACK_FP,
        "fp_remote" to FALLBACK_FP,
        "session_id" to "11111111",
        "env" to "prod",
        "app-key" to "android",
        "User-Agent" to APP_USER_AGENT,
        "x-bili-trace-id" to "11111111111111111111111111111111:1111111111111111:0:0",
        "x-bili-aurora-eid" to "",
        "x-bili-aurora-zone" to "",
        "bili-http-engine" to "cronet",
    )

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun md5Hex(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private const val APP_KEY = "dfca71928277209b"
    private const val APP_SECRET = "b5475a8825547a4fc26c7d518eaaa02e"
    private const val FALLBACK_BUVID = "1111111111111111111111111111111111111111111111111111111111111111"
    private const val FALLBACK_FP = "1111111111111111111111111111111111111111111111111111111111111111"
    private const val APP_USER_AGENT =
        "Mozilla/5.0 BiliDroid/8.43.0 (bbcallen@gmail.com) os/android model/android mobi_app/android build/8430300 channel/master innerVer/8430300 osVer/15 network/2"
}
