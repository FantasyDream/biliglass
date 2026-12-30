package dev.biliglass.data.playback

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.playback.Playable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

sealed interface TranslationOutcome {
    data class Success(val cues: List<SubtitleCue>, val targetLanguage: String) : TranslationOutcome
    data class Unavailable(val reason: String) : TranslationOutcome
    data class Failure(val error: DomainError) : TranslationOutcome
}

/** Replaceable translation engine boundary; no caller may fabricate a translation on failure. */
interface TranslationProvider {
    val id: String
    val displayName: String get() = id
    suspend fun isAvailable(targetLanguage: String): Boolean
    suspend fun translate(
        cues: List<SubtitleCue>,
        sourceLanguage: String?,
        targetLanguage: String,
    ): TranslationOutcome
}

/**
 * Bilibili exposes AI dubbing through playurl `cur_language`, not a public text translation
 * endpoint. This provider reports that boundary explicitly instead of inventing translations.
 */
class BilibiliTranslationProvider(
    private val api: ApiClient? = null,
) : TranslationProvider {
    override val id: String = "bilibili-public"
    override val displayName: String = "Bilibili 公开字幕"

    override suspend fun isAvailable(targetLanguage: String): Boolean = false

    override suspend fun translate(
        cues: List<SubtitleCue>,
        sourceLanguage: String?,
        targetLanguage: String,
    ): TranslationOutcome {
        if (cues.isEmpty()) return TranslationOutcome.Unavailable("没有可翻译的字幕内容")
        return TranslationOutcome.Unavailable(
            "公开接口未提供字幕翻译，AI 原声请选择取流返回的语言轨道（目标：$targetLanguage）",
        )
    }
}

/**
 * Deterministic offline glossary provider. It only translates entries present in the configured
 * glossary and reports missing coverage instead of inventing a translation.
 */
class GlossaryTranslationProvider(
    private val glossary: Map<String, String>,
    override val id: String = "offline-glossary",
    override val displayName: String = "离线字幕术语表",
) : TranslationProvider {
    private val normalized = glossary.entries.associate { (source, target) ->
        source.trim().lowercase() to target.trim()
    }

    override suspend fun isAvailable(targetLanguage: String): Boolean =
        targetLanguage.isNotBlank() && normalized.isNotEmpty()

    override suspend fun translate(
        cues: List<SubtitleCue>,
        sourceLanguage: String?,
        targetLanguage: String,
    ): TranslationOutcome {
        if (cues.isEmpty()) return TranslationOutcome.Unavailable("没有可翻译的字幕内容")
        val missing = mutableListOf<SubtitleCue>()
        val translated = cues.map { cue ->
            val value = normalized[cue.text.trim().lowercase()]
            if (value.isNullOrBlank()) {
                missing.add(cue)
                cue
            } else {
                cue.copy(translatedText = value)
            }
        }
        if (missing.isNotEmpty()) {
            return TranslationOutcome.Unavailable(
                "离线术语表未覆盖 ${missing.size} 条字幕，未生成伪造译文",
            )
        }
        return TranslationOutcome.Success(translated, targetLanguage)
    }

    companion object {
        fun fromFile(file: File): GlossaryTranslationProvider {
            val root = runCatching {
                Json { ignoreUnknownKeys = true }.parseToJsonElement(file.readText()) as? JsonObject
            }.getOrNull()
            val map = root?.mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.takeIf { it.isString || value !is JsonPrimitive }?.content
                    ?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { key.trim() to it }
            }?.toMap().orEmpty()
            return GlossaryTranslationProvider(map)
        }
    }
}

/** Replaceable provider boundary so a host/account integration can swap translation engines. */
object TranslationProviderRegistry {
    @Volatile
    private var overrideFactory: ((ApiClient?) -> TranslationProvider)? = null

    fun configure(factory: ((ApiClient?) -> TranslationProvider)?) {
        overrideFactory = factory
    }

    fun resolve(api: ApiClient?): TranslationProvider =
        overrideFactory?.invoke(api) ?: BilibiliTranslationProvider(api)
}

/** Safe language-track choices for the AI dub / original-language selector. */
data class PlaybackLanguageChoice(
    val lang: String,
    val title: String,
    val isAi: Boolean,
    val current: Boolean,
)

object PlaybackLanguagePolicy {
    fun choices(playable: Playable?): List<PlaybackLanguageChoice> {
        val current = playable?.currentLanguage
        return playable?.languages.orEmpty()
            .filter { it.lang.isNotBlank() }
            .distinctBy { it.lang }
            .map { language ->
                PlaybackLanguageChoice(
                    lang = language.lang,
                    title = language.title?.takeIf { it.isNotBlank() } ?: language.lang,
                    isAi = language.isAi,
                    current = current != null && current == language.lang,
                )
            }
    }

    fun unavailableReason(playable: Playable?): String? = when {
        playable == null -> "尚未取流，暂无语言轨信息"
        playable.languages.isEmpty() -> "当前取流未返回可切换的 AI/原声音轨"
        else -> null
    }
}

class TranslationRepository(
    private val provider: TranslationProvider = BilibiliTranslationProvider(),
) {
    val providerId: String get() = provider.id
    private val cacheMutex = Mutex()
    private val cache = LinkedHashMap<String, TranslationOutcome.Success>()

    suspend fun isAvailable(targetLanguage: String): Boolean = provider.isAvailable(targetLanguage)

    suspend fun translate(
        cues: List<SubtitleCue>,
        sourceLanguage: String?,
        targetLanguage: String,
    ): TranslationOutcome {
        if (targetLanguage.isBlank()) return TranslationOutcome.Unavailable("请选择目标语言")
        if (cues.isEmpty()) return TranslationOutcome.Unavailable("没有可翻译的字幕内容")
        val key = buildString {
            append(provider.id).append('|').append(sourceLanguage.orEmpty()).append('|')
            append(targetLanguage).append('|').append(cues.size).append('|')
            cues.forEach { cue ->
                append(cue.startMs).append(':').append(cue.endMs).append(':').append(cue.text.hashCode()).append(';')
            }
        }
        cacheMutex.withLock { cache[key] }?.let { return it }
        val outcome = provider.translate(cues, sourceLanguage, targetLanguage)
        if (outcome is TranslationOutcome.Success) {
            cacheMutex.withLock {
                if (cache.size >= 32) cache.keys.firstOrNull()?.let(cache::remove)
                cache[key] = outcome
            }
        }
        return outcome
    }

    suspend fun clearCache() {
        cacheMutex.withLock { cache.clear() }
    }

    companion object {
        fun configured(api: ApiClient? = null): TranslationRepository =
            TranslationRepository(TranslationProviderRegistry.resolve(api))
    }
}
