package dev.biliglass.platform.android

/** Extracts the first web/app link or video id from Android's ACTION_SEND text payloads. */
object ShareText {
    private const val BILIBILI_HOST = "(?:bilibili\\.(?:com|cn|tv)|b23\\.tv|bili2233\\.cn)"
    private const val URL_STOP_CHARS = "\\s\\u3000<>\"'，。！？；：、）】》」』"
    private val urlPattern = Regex("(?i)(?:https?://|bilibili://)[^$URL_STOP_CHARS]+")
    private val protocolRelativePattern = Regex(
        "(?i)//(?:(?:www|m)\\.)?$BILIBILI_HOST(?:/[^$URL_STOP_CHARS]*)?",
    )
    private val bareHostPattern = Regex(
        "(?i)(?<![A-Za-z0-9_.-])(?:(?:www|m)\\.)?$BILIBILI_HOST(?:/[^$URL_STOP_CHARS]*)?",
    )
    private val bvidPattern = Regex("(?<![A-Za-z0-9])[Bb][Vv]([1-9A-HJ-NP-Za-km-z]{10})(?![A-Za-z0-9])")
    private val avidPattern = Regex("(?i)(?<![A-Za-z0-9])av(\\d{1,20})(?![A-Za-z0-9])")
    private const val TRAILING_PUNCTUATION = "。，,.;；:：!！?？、）】》」』”’\"'…—"

    fun extractLink(text: CharSequence?): String? {
        val raw = text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return null
        urlPattern.find(raw)?.value?.let { return trimUrl(it) }
        protocolRelativePattern.find(raw)?.value?.let { return trimUrl("https:$it") }
        bareHostPattern.find(raw)?.value?.let { return trimUrl("https://$it") }
        bvidPattern.find(raw)?.let { return "https://www.bilibili.com/video/BV${it.groupValues[1]}" }
        avidPattern.find(raw)?.let { return "https://www.bilibili.com/video/av${it.groupValues[1]}" }
        return null
    }

    private fun trimUrl(raw: String): String {
        var end = raw.length
        while (end > 0) {
            val ch = raw[end - 1]
            if (ch in TRAILING_PUNCTUATION || ch == ')' || ch == ']' || ch == '}' || ch == '>') {
                end--
            } else {
                break
            }
        }
        return raw.substring(0, end)
    }
}
