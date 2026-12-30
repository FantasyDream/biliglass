package dev.biliglass.data.comments

import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

data class CommentEmote(
    val text: String,
    val url: String?,
    val size: Int = 0,
    val alias: String? = null,
)

data class CommentEmotePackage(
    val iconUrl: String?,
    val type: Int,
    val emotes: List<CommentEmote>,
) {
    val isTextEmote: Boolean get() = type == 4
}

/** Parses `/x/emote/user/panel/web` while preserving unknown package types and large metadata. */
object CommentEmoteParser {
    fun parse(envelope: ApiEnvelope): List<CommentEmotePackage> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        val packagesElement = data["packages"] ?: return emptyList()
        if (packagesElement is JsonNull) return emptyList()
        val packages = packagesElement as? JsonArray
            ?: throw ContractParseException("packages 不是数组")
        return packages.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val emotes = (obj["emote"] as? JsonArray).orEmpty().mapNotNull { emoteElement ->
                val emote = emoteElement as? JsonObject ?: return@mapNotNull null
                val text = emote.stringOrNull("text")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val meta = emote["meta"] as? JsonObject
                CommentEmote(
                    text = text,
                    url = normalizeEmoteUrl(emote.stringOrNull("url")),
                    size = meta?.intOrNull("size") ?: 0,
                    alias = meta?.stringOrNull("alias"),
                )
            }
            if (emotes.isEmpty()) return@mapNotNull null
            CommentEmotePackage(
                iconUrl = normalizeEmoteUrl(obj.stringOrNull("url")),
                type = obj.intOrNull("type") ?: 0,
                emotes = emotes,
            )
        }
    }

    private fun normalizeEmoteUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://" + value.removePrefix("http://")
            else -> value
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.intOrNull(key: String): Int? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        val long = value.asExactLong() ?: return null
        return long.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    }
}
