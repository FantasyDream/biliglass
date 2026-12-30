package dev.biliglass.data.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Parses public live room websocket commands into display models. Unknown commands are preserved
 * as a bounded, credential-redacted preview instead of being silently dropped.
 */
object LiveMessageParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val sensitiveKeyPattern = Regex(
        "(token|key|cookie|csrf|sign|auth|access_key|refresh|password|secret)",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        root: JsonObject,
        roomId: Long = 0L,
        nowSec: Long = 0L,
    ): LiveEvent? {
        val rawCmd = root.stringOrNull("cmd")?.trim().orEmpty()
        if (rawCmd.isEmpty()) return null
        val cmd = rawCmd.substringBefore(':').uppercase()
        return runCatching {
            when {
                cmd == "DANMU_MSG" -> parseDanmaku(root, nowSec)
                cmd == "SEND_GIFT" -> parseGift(root, nowSec)
                cmd == "SUPER_CHAT_MESSAGE" || cmd == "SUPER_CHAT_MESSAGE_JPN" ->
                    parseSuperChatEvent(root, roomId, nowSec)
                cmd == "SUPER_CHAT_MESSAGE_DELETE" -> parseSuperChatDelete(root, roomId)
                cmd == "INTERACT_WORD" || cmd == "INTERACT_WORD_V2" -> parseInteract(root, nowSec)
                cmd == "LIVE" -> parseLive(root)
                cmd == "PREPARING" -> LiveEvent.Preparing
                cmd == "ROOM_REAL_TIME_MESSAGE_UPDATE" -> parseRoomStats(root)
                cmd == "ROOM_CHANGE" -> parseRoomChange(root)
                cmd == "ONLINE_RANK_COUNT" -> parseOnlineCount(root)
                cmd == "WATCHED_CHANGE" -> parseWatchedChange(root)
                cmd == "MESSAGEBOX_USER_MEDAL_CHANGE" -> parseMedalChange(root, nowSec)
                else -> LiveEvent.Unknown(
                    cmd = cmd,
                    safePreview = safePreview(root),
                    receivedAtSec = nowSec,
                )
            }
        }.getOrNull()
    }

    internal fun parseSuperChat(
        raw: JsonObject,
        roomId: Long,
        nowSec: Long = 0L,
        source: SuperChatSource = SuperChatSource.Realtime,
    ): SuperChatMessage? {
        val userInfo = raw.objectOrNull("user_info")
        val uid = raw.longOrNull("uid") ?: userInfo?.longOrNull("uid") ?: 0L
        val uname = userInfo?.stringOrNull("uname")
            ?: raw.stringOrNull("uname")
            ?: "未知用户"
        val message = raw.stringOrNull("message") ?: return null
        val startSec = raw.longOrNull("start_time", "startTime") ?: nowSec
        val endSec = raw.longOrNull("end_time", "endTime")
            ?: (startSec + 60L)
        val timestampSec = raw.longOrNull("ts", "timestamp") ?: startSec
        val id = raw.stringOrNull("id_str", "id")
            ?: raw.longOrNull("id")?.toString()
            ?: "sc:$roomId:$uid:$timestampSec:${message.hashCode()}"
        val colors = raw.objectOrNull("background")
        val medal = raw.objectOrNull("uinfo")?.objectOrNull("medal")?.let { parseMedal(it, nowSec) }
        return SuperChatMessage(
            id = id,
            roomId = roomId.takeIf { it > 0L } ?: raw.longOrNull("roomid", "room_id") ?: 0L,
            uid = uid,
            uname = uname,
            face = normalizeLiveMediaUrl(userInfo?.stringOrNull("face") ?: raw.stringOrNull("face")),
            faceFrame = normalizeLiveMediaUrl(userInfo?.stringOrNull("face_frame")),
            nameColor = userInfo?.stringOrNull("name_color") ?: raw.stringOrNull("name_color"),
            message = message,
            price = raw.intOrNull("price") ?: 0,
            startTimeSec = startSec,
            endTimeSec = endSec,
            backgroundImage = normalizeLiveMediaUrl(raw.stringOrNull("background_image")),
            backgroundColor = raw.stringOrNull("background_color")
                ?: colors?.stringOrNull("background_color")
                ?: "#EDF5FF",
            backgroundBottomColor = raw.stringOrNull("background_bottom_color")
                ?: colors?.stringOrNull("background_bottom_color")
                ?: "#2A60B2",
            backgroundPriceColor = raw.stringOrNull("background_price_color")
                ?: colors?.stringOrNull("background_price_color")
                ?: "#7497CD",
            messageFontColor = raw.stringOrNull("message_font_color")
                ?: colors?.stringOrNull("message_font_color")
                ?: "#FFFFFF",
            token = raw.stringOrNull("token").orEmpty(),
            timestampSec = timestampSec,
            medal = medal,
            deleted = raw.boolOrNull("deleted") ?: false,
            source = source,
        )
    }

    fun parseDanmuPreview(raw: JsonObject, roomId: Long = 0L): LiveEvent? = parse(raw, roomId)

    private fun parseDanmaku(root: JsonObject, nowSec: Long): LiveEvent? {
        val info = root.arrayOrNull("info") ?: return null
        val info0 = info.getOrNull(0)
        val content = when (info0) {
            is JsonArray -> info0.getOrNull(15) as? JsonObject
            is JsonObject -> info0.objectOrNull("15", "15_str") ?: info0
            else -> null
        }
        val user = content?.objectOrNull("user")
        val legacyUser = info.getOrNull(2) as? JsonArray
        val uid = user?.longOrNull("uid")
            ?: legacyUser?.getOrNull(0).exactLong()
            ?: 0L
        val uname = user?.objectOrNull("base")?.stringOrNull("name")
            ?: user?.stringOrNull("name")
            ?: legacyUser?.getOrNull(1).stringValue()
            ?: "未知用户"
        val face = normalizeLiveMediaUrl(
            user?.objectOrNull("base")?.stringOrNull("face")
                ?: user?.stringOrNull("face"),
        )
        val text = info.getOrNull(1).stringValue() ?: return null
        val extra = parseExtra(content?.stringOrNull("extra"))
        val checkInfo = info.getOrNull(9) as? JsonObject
        val timestampSec = checkInfo?.longOrNull("ts")
            ?: extra?.longOrNull("ts", "timestamp")
            ?: content?.longOrNull("ts")
            ?: nowSec
        val id = extra?.stringOrNull("id_str", "id")
            ?: checkInfo?.stringOrNull("id_str")
        val medal = user?.objectOrNull("medal")?.let { parseMedal(it, nowSec) }
            ?: parseLegacyMedal(info.getOrNull(3), nowSec)
        val emote = parseUserEmote(info0, content, extra)
        val emotes = parseInlineEmotes(extra)
        val color = extra?.longOrNull("color")
        val replyMid = extra?.longOrNull("reply_mid")?.takeIf { it != 0L }
        return LiveEvent.Danmaku(
            id = id,
            uid = uid,
            uname = uname,
            face = face,
            text = text,
            timestampSec = timestampSec,
            medal = medal,
            emote = emote,
            emotes = emotes,
            color = color,
            replyMid = replyMid,
            replyUname = extra?.stringOrNull("reply_uname"),
        )
    }

    private fun parseUserEmote(info0: JsonElement?, content: JsonObject?, extra: JsonObject?): LiveEmote? {
        val direct = when (info0) {
            is JsonArray -> info0.getOrNull(13) as? JsonObject
            is JsonObject -> info0.objectOrNull("13")
            else -> null
        }
        parseEmote(direct)?.let { return it }
        content?.objectOrNull("emoticon")?.let { parseEmote(it) }?.let { return it }
        return null
    }

    private fun parseInlineEmotes(extra: JsonObject?): Map<String, LiveEmote> {
        val emots = extra?.objectOrNull("emots") ?: return emptyMap()
        val result = linkedMapOf<String, LiveEmote>()
        emots.forEach { (key, value) ->
            val emote = parseEmote(value as? JsonObject) ?: return@forEach
            val normalizedKey = key.trim().takeIf { it.isNotEmpty() } ?: emote.unique.takeIf { it.isNotEmpty() }
            if (normalizedKey != null) result[normalizedKey] = emote
        }
        return result
    }

    private fun parseEmote(raw: JsonObject?): LiveEmote? {
        if (raw == null) return null
        val url = normalizeLiveMediaUrl(raw.stringOrNull("url")).orEmpty()
        if (url.isEmpty()) return null
        return LiveEmote(
            url = url,
            unique = raw.stringOrNull("emoticon_unique", "emoticonUnique").orEmpty(),
            width = raw.intOrNull("width") ?: 0,
            height = raw.intOrNull("height") ?: 0,
            emoji = raw.stringOrNull("emoji", "descript"),
        )
    }

    private fun parseGift(root: JsonObject, nowSec: Long): LiveEvent? {
        val data = root.objectOrNull("data") ?: return null
        val giftName = data.stringOrNull("giftName", "gift_name") ?: return null
        val timestampSec = data.longOrNull("timestamp", "time") ?: nowSec
        val uid = data.longOrNull("uid") ?: 0L
        val id = data.stringOrNull("batch_combo_id", "combo_id", "id_str", "id")
            ?: data.longOrNull("batch_combo_id", "id")?.toString()
        return LiveEvent.Gift(
            id = id,
            uid = uid,
            uname = data.stringOrNull("uname") ?: "未知用户",
            face = normalizeLiveMediaUrl(data.stringOrNull("face")),
            giftName = giftName,
            count = data.intOrNull("num", "count")?.coerceAtLeast(1) ?: 1,
            price = data.intOrNull("price", "total_coin"),
            coinType = data.stringOrNull("coin_type"),
            timestampSec = timestampSec,
            action = data.stringOrNull("action"),
        )
    }

    private fun parseSuperChatEvent(root: JsonObject, roomId: Long, nowSec: Long): LiveEvent? {
        val data = root.objectOrNull("data") ?: return null
        val eventRoomId = root.longOrNull("roomid", "room_id")
            ?: roomId.takeIf { it > 0L }
            ?: data.longOrNull("roomid", "room_id")
            ?: 0L
        val item = parseSuperChat(data, eventRoomId, nowSec, SuperChatSource.Realtime) ?: return null
        return LiveEvent.SuperChat(item)
    }

    private fun parseSuperChatDelete(root: JsonObject, roomId: Long): LiveEvent? {
        val data = root.objectOrNull("data") ?: return null
        val ids = data.arrayOrNull("ids", "id")
            ?.mapNotNull { element ->
                element.stringValue()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: element.exactLong()?.toString()
            }
            .orEmpty()
        if (ids.isEmpty()) return null
        return LiveEvent.SuperChatDeleted(
            ids = ids,
            roomId = root.longOrNull("roomid", "room_id")
                ?: data.longOrNull("roomid", "room_id")
                ?: roomId.takeIf { it > 0L },
        )
    }

    private fun parseInteract(root: JsonObject, nowSec: Long): LiveEvent? {
        val data = root.objectOrNull("data") ?: return null
        val uid = data.longOrNull("uid", "ruid") ?: return null
        val timestampSec = data.longOrNull("timestamp", "time") ?: nowSec
        val type = LiveInteractType.fromCode(data.intOrNull("msg_type", "msgType"))
        val medal = data.objectOrNull("medal")?.let { parseMedal(it, nowSec) }
            ?: data.objectOrNull("uinfo")?.objectOrNull("medal")?.let { parseMedal(it, nowSec) }
        val id = data.stringOrNull("id", "identify")
            ?: data.longOrNull("id")?.toString()
        return LiveEvent.Interact(
            id = id,
            uid = uid,
            uname = data.stringOrNull("uname") ?: "未知用户",
            type = type,
            timestampSec = timestampSec,
            medal = medal,
        )
    }

    private fun parseLive(root: JsonObject): LiveEvent.LiveStarted {
        val data = root.objectOrNull("data")
        return LiveEvent.LiveStarted(
            roomId = data?.longOrNull("roomid", "room_id") ?: root.longOrNull("roomid", "room_id"),
            liveTimeSec = data?.longOrNull("live_time", "liveTime"),
            title = data?.stringOrNull("title"),
        )
    }

    private fun parseRoomStats(root: JsonObject): LiveEvent.RoomStats? {
        val data = root.objectOrNull("data") ?: return null
        return LiveEvent.RoomStats(
            roomId = data.longOrNull("roomid", "room_id") ?: root.longOrNull("roomid", "room_id"),
            online = data.longOrNull("online", "count"),
            fans = data.longOrNull("fans", "fans_club"),
            attention = data.longOrNull("attention"),
            watchedText = data.stringOrNull("text_large", "watched"),
            title = data.stringOrNull("title"),
        )
    }

    private fun parseRoomChange(root: JsonObject): LiveEvent.RoomStats? {
        val data = root.objectOrNull("data") ?: return null
        return LiveEvent.RoomStats(
            roomId = data.longOrNull("roomid", "room_id") ?: root.longOrNull("roomid"),
            title = data.stringOrNull("title"),
        )
    }

    private fun parseOnlineCount(root: JsonObject): LiveEvent.RoomStats? {
        val data = root.objectOrNull("data") ?: return null
        return LiveEvent.RoomStats(
            roomId = root.longOrNull("roomid", "room_id"),
            online = data.longOrNull("count"),
        )
    }

    private fun parseWatchedChange(root: JsonObject): LiveEvent.RoomStats? {
        val data = root.objectOrNull("data") ?: return null
        return LiveEvent.RoomStats(
            roomId = root.longOrNull("roomid", "room_id"),
            watchedText = data.stringOrNull("text_large", "text_small"),
        )
    }

    private fun parseMedalChange(root: JsonObject, nowSec: Long): LiveEvent.MedalChanged? {
        val data = root.objectOrNull("data") ?: return null
        val medal = data.objectOrNull("uinfo_medal")?.let { parseMedal(it, nowSec) }
        val uid = data.longOrNull("uid", "ruid") ?: medal?.anchorUid ?: 0L
        return if (uid == 0L && medal == null) null else LiveEvent.MedalChanged(uid, medal)
    }

    internal fun parseMedal(raw: JsonObject, nowSec: Long): LiveMedal? {
        val name = raw.stringOrNull("medal_name", "name")?.trim().orEmpty()
        if (name.isEmpty()) return null
        val isLight = raw["is_light"]?.let { value -> value.boolValue() ?: (value.exactInt() == 1) } ?: false
        if (!isLight) return null
        val expireAt = raw.longOrNull("expire_at", "expires_at", "expired_at")?.let { value ->
            if (value in 1_000_000_000L..9_999_999_999L) value else value / 1000L
        }?.takeIf { it > nowSec }
        return LiveMedal(
            name = name,
            level = raw.intOrNull("level", "medal_level"),
            anchorName = raw.stringOrNull("anchor_uname", "anchor_name"),
            anchorRoomId = raw.longOrNull("anchor_roomid", "room_id"),
            medalId = raw.longOrNull("id", "medal_id"),
            anchorUid = raw.longOrNull("ruid", "target_id"),
            colorStart = raw.stringOrNull("v2_medal_color_start", "medal_color_start", "medal_color"),
            colorText = raw.stringOrNull("v2_medal_color_text", "medal_color_text", "medal_color_border"),
            guardLevel = raw.intOrNull("guard_level"),
            isLight = isLight,
            expiresAtSec = expireAt,
        )
    }

    private fun parseLegacyMedal(element: JsonElement?, nowSec: Long): LiveMedal? {
        val medal = element as? JsonArray ?: return null
        val name = medal.getOrNull(0).stringValue()?.trim().orEmpty()
        if (name.isEmpty()) return null
        return LiveMedal(
            name = name,
            level = medal.getOrNull(1).exactInt(),
            anchorName = medal.getOrNull(2).stringValue(),
            anchorRoomId = medal.getOrNull(3).exactLong(),
            colorStart = medal.getOrNull(4).stringValue(),
            expiresAtSec = medal.getOrNull(7).exactLong()?.takeIf { it > nowSec },
            isLight = true,
        )
    }

    private fun parseExtra(raw: String?): JsonObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
    }

    private fun safePreview(root: JsonObject): String {
        val sanitized = sanitize(root)
        val compact = sanitized.toString().replace(Regex("[\\u0000-\\u001f]"), " ")
        return if (compact.length <= 512) compact else compact.take(509) + "..."
    }

    private fun sanitize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (key, value) ->
                if (sensitiveKeyPattern.containsMatchIn(key)) JsonPrimitive("[已隐藏]") else sanitize(value)
            },
        )
        is JsonArray -> JsonArray(element.map { sanitize(it) })
        is JsonPrimitive -> element
    }
}

/** Bounded LRU deduplicator used across reconnects to prevent duplicate chat/paid messages. */
class LiveMessageDeduper(
    private val maxEntries: Int = 4096,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val keys = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun accept(event: LiveEvent, roomId: Long): Boolean {
        val key = keyFor(event, roomId) ?: return true
        if (keys.containsKey(key)) return false
        keys[key] = true
        return true
    }

    @Synchronized
    fun acceptKey(key: String): Boolean {
        if (keys.containsKey(key)) return false
        keys[key] = true
        return true
    }

    @Synchronized
    fun clear() {
        keys.clear()
    }

    @Synchronized
    fun size(): Int = keys.size

    companion object {
        fun keyFor(event: LiveEvent, roomId: Long): String? = when (event) {
            is LiveEvent.Danmaku -> event.id?.trim()?.takeIf { it.isNotEmpty() }?.let { "danmu:$roomId:id:$it" }
                ?: "danmu:$roomId:${event.uid}:${event.timestampSec}:${event.text.hashCode()}"
            is LiveEvent.Gift -> event.id?.trim()?.takeIf { it.isNotEmpty() }?.let { "gift:$roomId:id:$it" }
                ?: "gift:$roomId:${event.uid}:${event.timestampSec}:${event.giftName}:${event.count}"
            is LiveEvent.SuperChat -> "sc:${event.item.roomId}:${event.item.id}"
            is LiveEvent.SuperChatDeleted -> "sc-del:${event.roomId ?: roomId}:${event.ids.sorted().joinToString(",")}"
            is LiveEvent.Interact -> event.id?.trim()?.takeIf { it.isNotEmpty() }?.let { "interact:$roomId:id:$it" }
                ?: "interact:$roomId:${event.uid}:${event.type.name}:${event.timestampSec}"
            is LiveEvent.Unknown -> "unknown:$roomId:${event.cmd}:${event.receivedAtSec}:${event.safePreview.hashCode()}"
            is LiveEvent.LiveStarted -> "live:${event.roomId ?: roomId}:${event.liveTimeSec ?: 0L}"
            LiveEvent.Preparing -> null
            is LiveEvent.RoomStats -> null
            is LiveEvent.MedalChanged -> null
        }
    }
}
