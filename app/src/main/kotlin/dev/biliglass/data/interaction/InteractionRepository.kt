package dev.biliglass.data.interaction

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.library.FavFolder
import dev.biliglass.data.library.LibraryMappers
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.settings.BiliAppSign
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

data class VideoEngagement(
    val like: Boolean = false,
    val dislike: Boolean = false,
    val favorite: Boolean = false,
    val coinCount: Int = 0,
    val followed: Boolean = false,
    val seasonFav: Boolean = false,
)

data class UserRelation(
    val followed: Boolean = false,
    val followedBy: Boolean = false,
    val specialFollow: Boolean = false,
    val blocked: Boolean = false,
    val attribute: Int = 0,
)

data class InteractionFolder(
    val id: Long,
    val title: String,
    val mediaCount: Int,
    val isDefault: Boolean,
    val isPublic: Boolean,
    val contains: Boolean,
) {
    val capacity: Int get() = if (isDefault) 50_000 else 1_000
    val isFull: Boolean get() = mediaCount >= capacity
}

data class TripleResult(
    val liked: Boolean,
    val coined: Boolean,
    val favorited: Boolean,
    val multiply: Int,
)

/**
 * Video/user interaction writes over the shared ApiClient. Every write uses ApiClient.write with a
 * WriteOutcome; csrf comes from the Main account cookie and denomination-sensitive operations query
 * authoritative relation state instead of replaying a timed-out request.
 */
class InteractionRepository(
    private val api: ApiClient,
    private val accountStore: AccountStore,
    private val appBaseUrl: HttpUrl = "https://app.bilibili.com/".toHttpUrl(),
) {
    private fun snapshot(role: AccountRole = AccountRole.Main) = accountStore.snapshot(role)

    private fun csrf(role: AccountRole = AccountRole.Main): String? =
        snapshot(role).credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }

    private fun loginRejected(message: String = "请先登录"): WriteOutcome<Nothing> =
        WriteOutcome.Rejected(
            error = DomainError.LoginExpired(message = message, diagnosticId = "login-required"),
            layer = FailureLayer.Business,
        )

    private fun writeContext(
        role: AccountRole = AccountRole.Main,
    ): Pair<String, WriteOutcome<Nothing>?> {
        if (!snapshot(role).isAuthenticated) return "" to loginRejected()
        val token = csrf(role)
            ?: return "" to loginRejected("当前登录缺少 bili_jct，请重新登录或导入 Cookie")
        return token to null
    }

    suspend fun queryVideoRelation(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<VideoEngagement> {
        if (!snapshot(role).isAuthenticated) {
            return ApiResult.Failure(
                error = DomainError.LoginExpired("登录后可查看互动状态", "login-required"),
                layer = FailureLayer.Business,
                diagnostic = "login-required",
            )
        }
        val query = idQuery(aid, bvid)
            ?: return contractFailure("缺少视频标识", "missing-video-id")
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/archive/relation",
            query = query,
            queryKey = "video-relation:${aid ?: bvid}",
        ).mapContract { envelope ->
            val data = envelope.data as? JsonObject ?: throw dev.biliglass.data.contract.ContractParseException("缺少互动状态数据")
            VideoEngagement(
                like = data.optBool("like"),
                dislike = data.optBool("dislike"),
                favorite = data.optBool("favorite"),
                coinCount = data.optLong("coin")?.toInt() ?: 0,
                followed = data.optBool("attention"),
                seasonFav = data.optBool("season_fav"),
            )
        }
    }

    suspend fun queryUserRelation(
        mid: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<UserRelation> {
        if (mid <= 0L) return contractFailure("缺少用户 ID", "missing-user-mid")
        return api.getEnvelope(
            role = role,
            path = "/x/relation",
            query = mapOf("fid" to mid.toString()),
            queryKey = "user-relation:$mid",
        ).mapContract { envelope ->
            val data = envelope.data as? JsonObject ?: throw dev.biliglass.data.contract.ContractParseException("缺少用户关系数据")
            val rawAttribute = data.optLong("attribute")?.toInt() ?: 0
            val special = data.optLong("special") == 1L
            val attribute = if (special) -10 else rawAttribute
            UserRelation(
                followed = attribute != 0 && attribute != 128,
                followedBy = (rawAttribute and 4) != 0,
                specialFollow = attribute == -10 || special,
                blocked = attribute == 128,
                attribute = attribute,
            )
        }
    }

    suspend fun like(
        aid: Long? = null,
        bvid: String? = null,
        liked: Boolean,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val query = idQuery(aid, bvid) ?: return rejectedBusiness("缺少视频标识", "missing-video-id")
        val form = buildMap {
            putAll(query)
            put("like", if (liked) "1" else "2")
            put("csrf", token)
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/web-interface/archive/like",
            form = form,
            parse = { ApiResult.Success(liked) },
            statusQuery = {
                when (val check = queryVideoRelation(aid, bvid, role)) {
                    is ApiResult.Success -> if (check.value.like == liked) {
                        WriteOutcome.Confirmed(liked)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("点赞状态尚未确认", "like-unconfirmed"),
                            "like-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "like-check-failed",
                    )
                }
            },
        )
    }

    suspend fun dislike(
        aid: Long? = null,
        bvid: String? = null,
        disliked: Boolean,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val resolvedAid = when (val resolved = resolveAid(aid, bvid, role)) {
            is ApiResult.Success -> resolved.value
            is ApiResult.Failure -> return WriteOutcome.Rejected(resolved.error, resolved.layer)
        }
        val accessKey = snapshot(role).credentials?.accessKey?.takeIf { it.isNotBlank() }
        if (accessKey == null) {
            return rejectedBusiness(
                "点踩需要 App 登录凭据（access_key）；当前登录方式不支持，请在官方 App 登录后重试",
                "dislike-needs-access-key",
            )
        }
        val url = appBaseUrl.resolve("x/v2/view/dislike")?.toString()
            ?: return rejectedBusiness("点踩接口地址无效", "dislike-invalid-url")
        val form = BiliAppSign.sign(
            mapOf(
                "aid" to resolvedAid.toString(),
                // PiliPlus app endpoint sends 0 to select dislike and 1 to cancel it.
                "dislike" to if (disliked) "0" else "1",
                "access_key" to accessKey,
                "csrf" to token,
            ),
        )
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = url,
            query = mapOf("access_key" to accessKey),
            form = form,
            parse = { ApiResult.Success(disliked) },
            statusQuery = {
                when (val check = queryVideoRelation(aid ?: resolvedAid, bvid, role)) {
                    is ApiResult.Success -> if (check.value.dislike == disliked) {
                        WriteOutcome.Confirmed(disliked)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("点踩状态尚未确认", "dislike-unconfirmed"),
                            "dislike-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "dislike-check-failed",
                    )
                }
            },
        )
    }

    suspend fun coin(
        aid: Long? = null,
        bvid: String? = null,
        count: Int,
        alsoLike: Boolean = false,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Int> {
        if (count !in 1..2) {
            return rejectedBusiness("单次投币数量只能为 1 或 2 枚", "coin-count-invalid")
        }
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val resolvedAid = when (val resolved = resolveAid(aid, bvid, role)) {
            is ApiResult.Success -> resolved.value
            is ApiResult.Failure -> return WriteOutcome.Rejected(resolved.error, resolved.layer)
        }
        val currentRelation = queryVideoRelation(resolvedAid, bvid, role)
        val previousCoins = when (currentRelation) {
            is ApiResult.Success -> currentRelation.value.coinCount
            is ApiResult.Failure -> if (currentRelation.error is DomainError.LoginExpired) {
                return WriteOutcome.Rejected(currentRelation.error, currentRelation.layer)
            } else {
                0
            }
        }
        if (previousCoins >= 2 || previousCoins + count > 2) {
            return rejectedBusiness(
                "每个稿件最多投 2 枚硬币，当前已投 $previousCoins 枚",
                "coin-limit",
            )
        }
        val expectedCoins = (previousCoins + count).coerceAtMost(2)
        val accessKey = snapshot(role).credentials?.accessKey?.takeIf { it.isNotBlank() }
        val path = if (accessKey != null) {
            appBaseUrl.resolve("x/v2/view/coin/add")?.toString()
                ?: return rejectedBusiness("投币接口地址无效", "coin-invalid-url")
        } else {
            "/x/web-interface/coin/add"
        }
        val baseForm = buildMap {
            put("aid", resolvedAid.toString())
            put("multiply", count.toString())
            put("select_like", if (alsoLike) "1" else "0")
            put("csrf", token)
            accessKey?.let {
                put("access_key", it)
            }
        }
        val form = if (accessKey != null) BiliAppSign.sign(baseForm) else baseForm
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = path,
            form = form,
            parse = { ApiResult.Success(expectedCoins) },
            statusQuery = {
                when (val check = queryVideoRelation(resolvedAid, bvid, role)) {
                    is ApiResult.Success -> {
                        val relation = check.value
                        val coinOk = relation.coinCount >= expectedCoins
                        val likeOk = !alsoLike || relation.like
                        if (coinOk && likeOk) {
                            WriteOutcome.Confirmed(relation.coinCount)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("投币状态尚未确认", "coin-unconfirmed"),
                                "coin-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "coin-check-failed",
                    )
                }
            },
        )
    }

    suspend fun favorite(
        aid: Long? = null,
        bvid: String? = null,
        addMediaIds: List<Long> = emptyList(),
        removeMediaIds: List<Long> = emptyList(),
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        val addIds = addMediaIds.filter { it > 0L }.distinct()
        val removeIds = removeMediaIds.filter { it > 0L }.distinct()
        if (addIds.isEmpty() && removeIds.isEmpty()) {
            return rejectedBusiness("请选择收藏夹", "fav-folder-empty")
        }
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val resolvedAid = when (val resolved = resolveAid(aid, bvid, role)) {
            is ApiResult.Success -> resolved.value
            is ApiResult.Failure -> return WriteOutcome.Rejected(resolved.error, resolved.layer)
        }
        val expectedFavorite = addIds.isNotEmpty()
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/resource/batch-deal",
            form = mapOf(
                "resources" to "$resolvedAid:2",
                "add_media_ids" to addIds.joinToString(","),
                "del_media_ids" to removeIds.joinToString(","),
                "csrf" to token,
            ),
            parse = { ApiResult.Success(expectedFavorite) },
            statusQuery = {
                when (val check = favoriteFolders(aid = resolvedAid, role = role)) {
                    is ApiResult.Success -> {
                        val folders = check.value
                        val addOk = addIds.all { id ->
                            folders.firstOrNull { it.id == id }?.contains == true
                        }
                        val removeOk = removeIds.all { id ->
                            folders.firstOrNull { it.id == id }?.contains != true
                        }
                        if (addOk && removeOk) {
                            WriteOutcome.Confirmed(folders.any { it.contains })
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏夹状态尚未完全确认", "fav-unconfirmed"),
                                "fav-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "fav-check-failed",
                    )
                }
            },
        )
    }

    suspend fun favoriteFolders(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<InteractionFolder>> {
        val resolvedAid = when (val resolved = resolveAid(aid, bvid, role)) {
            is ApiResult.Success -> resolved.value
            is ApiResult.Failure -> return resolved
        }
        val mid = snapshot(role).accountId ?: return ApiResult.Failure(
            error = DomainError.LoginExpired("登录后查看收藏夹", "login-required"),
            layer = FailureLayer.Business,
            diagnostic = "login-required",
        )
        return api.getEnvelope(
            role = role,
            path = "/x/v3/fav/folder/created/list-all",
            query = mapOf(
                "up_mid" to mid.toString(),
                "rid" to resolvedAid.toString(),
                "type" to "2",
            ),
            queryKey = "fav-folders-for:$resolvedAid",
        ).mapContract { envelope ->
            LibraryMappers.parseFavFolders(envelope).map { folder ->
                folder.toInteractionFolder()
            }
        }
    }

    suspend fun triple(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<TripleResult> {
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val resolvedAid = when (val resolved = resolveAid(aid, bvid, role)) {
            is ApiResult.Success -> resolved.value
            is ApiResult.Failure -> return WriteOutcome.Rejected(resolved.error, resolved.layer)
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/web-interface/archive/like/triple",
            form = mapOf(
                "aid" to resolvedAid.toString(),
                "eab_x" to "2",
                "ramval" to "0",
                "source" to "web_normal",
                "ga" to "1",
                "csrf" to token,
                "spmid" to "333.788.0.0",
                "statistics" to "{\"appId\":100,\"platform\":5}",
            ),
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                ApiResult.Success(
                    TripleResult(
                        liked = data.optBool("like"),
                        coined = data.optBool("coin"),
                        favorited = data.optBool("fav"),
                        multiply = data.optLong("multiply")?.toInt() ?: 0,
                    ),
                )
            },
            statusQuery = {
                when (val check = queryVideoRelation(resolvedAid, bvid, role)) {
                    is ApiResult.Success -> {
                        val relation = check.value
                        val partial = TripleResult(
                            liked = relation.like,
                            coined = relation.coinCount > 0,
                            favorited = relation.favorite,
                            multiply = relation.coinCount,
                        )
                        if (partial.liked || partial.coined || partial.favorited) {
                            WriteOutcome.Confirmed(partial)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("三连结果未确认，请刷新状态", "triple-unconfirmed"),
                                "triple-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "triple-check-failed",
                    )
                }
            },
        )
    }

    suspend fun share(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
        baselineShareCount: Int? = null,
    ): WriteOutcome<Int> {
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        val query = idQuery(aid, bvid) ?: return rejectedBusiness("缺少视频标识", "missing-video-id")
        val form = buildMap {
            putAll(query)
            put("csrf", token)
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/web-interface/share/add",
            form = form,
            parse = { envelope ->
                val data = envelope.data
                val count = when (data) {
                    is JsonPrimitive -> data.content.toIntOrNull()
                    is JsonObject -> data.optLong("count")?.toInt() ?: data.optLong("share")?.toInt()
                    else -> null
                } ?: 1
                ApiResult.Success(count.coerceAtLeast(1))
            },
            statusQuery = {
                when (val check = queryShareCount(aid, bvid, role)) {
                    is ApiResult.Success -> {
                        val current = check.value
                        if (baselineShareCount != null && current > baselineShareCount) {
                            WriteOutcome.Confirmed(current)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure(
                                    "分享结果未确认（当前分享计数 $current）",
                                    "share-unconfirmed",
                                ),
                                "share-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "share-check-failed",
                    )
                }
            },
        )
    }

    /** Reads the authoritative share counter from view detail; used to refresh after an uncertain share. */
    suspend fun queryShareCount(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Int> {
        val query = idQuery(aid, bvid)
            ?: return contractFailure("缺少视频标识", "missing-video-id")
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/view",
            query = query,
            queryKey = "share-count:${aid ?: bvid}",
        ).mapContract { envelope ->
            val data = envelope.data as? JsonObject
                ?: throw dev.biliglass.data.contract.ContractParseException("缺少视频数据")
            val stat = data["stat"] as? JsonObject
            val count = stat?.optLong("share")?.toInt() ?: 0
            count.coerceAtLeast(0)
        }
    }

    suspend fun follow(
        mid: Long,
        followed: Boolean,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        if (mid <= 0L) return rejectedBusiness("缺少用户 ID", "missing-user-mid")
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        return relationModify(
            mid = mid,
            act = if (followed) 1 else 2,
            csrf = token,
            role = role,
            expected = followed,
            diagnostic = if (followed) "follow-unconfirmed" else "unfollow-unconfirmed",
        )
    }

    suspend fun block(
        mid: Long,
        blocked: Boolean,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        if (mid <= 0L) return rejectedBusiness("缺少用户 ID", "missing-user-mid")
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        return relationModify(
            mid = mid,
            act = if (blocked) 5 else 6,
            csrf = token,
            role = role,
            expected = blocked,
            diagnostic = if (blocked) "block-unconfirmed" else "unblock-unconfirmed",
            checkBlocked = true,
        )
    }

    suspend fun removeFollower(mid: Long, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        if (mid <= 0L) return rejectedBusiness("缺少用户 ID", "missing-user-mid")
        val (token, rejected) = writeContext(role)
        if (rejected != null) return rejected
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/relation/modify",
            query = relationModifyQuery(),
            form = mapOf(
                "fid" to mid.toString(),
                "act" to "7",
                "re_src" to "11",
                "gaia_source" to "web_main",
                "spmid" to "333.1387",
                "extend_content" to relationExtendContent(mid),
                "csrf" to token,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val check = queryUserRelation(mid, role)) {
                    is ApiResult.Success -> if (!check.value.followedBy) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("移除粉丝状态尚未确认", "remove-fan-unconfirmed"),
                            "remove-fan-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "remove-fan-check-failed",
                    )
                }
            },
        )
    }

    private suspend fun relationModify(
        mid: Long,
        act: Int,
        csrf: String,
        role: AccountRole,
        expected: Boolean,
        diagnostic: String,
        checkBlocked: Boolean = false,
    ): WriteOutcome<Boolean> = api.write(
        role = role,
        method = ApiHttpMethod.POST,
        path = "/x/relation/modify",
        query = relationModifyQuery(),
        form = mapOf(
            "fid" to mid.toString(),
            "act" to act.toString(),
            "re_src" to "11",
            "gaia_source" to "web_main",
            "spmid" to "333.1387",
            "extend_content" to relationExtendContent(mid),
            "csrf" to csrf,
        ),
        parse = { ApiResult.Success(expected) },
        statusQuery = {
            when (val check = queryUserRelation(mid, role)) {
                is ApiResult.Success -> {
                    val actual = if (checkBlocked) check.value.blocked else check.value.followed
                    if (actual == expected) {
                        WriteOutcome.Confirmed(expected)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("关系状态尚未确认", diagnostic),
                            diagnostic,
                        )
                    }
                }
                is ApiResult.Failure -> WriteOutcome.Uncertain(
                    check.error,
                    check.diagnostic ?: "$diagnostic-check",
                )
            }
        },
    )

    private suspend fun resolveAid(
        aid: Long?,
        bvid: String?,
        role: AccountRole,
    ): ApiResult<Long> {
        if (aid != null && aid > 0L) return ApiResult.Success(aid)
        val videoId = bvid?.trim()?.takeIf { it.isNotBlank() }
            ?: return contractFailure("缺少视频标识", "missing-video-id")
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/view",
            query = mapOf("bvid" to videoId),
            queryKey = "resolve-aid:$videoId",
        ).mapContract { envelope ->
            val data = envelope.data as? JsonObject
                ?: throw dev.biliglass.data.contract.ContractParseException("缺少视频数据")
            data["aid"].asExactLong()?.takeIf { it > 0L }
                ?: throw dev.biliglass.data.contract.ContractParseException("缺少 aid")
        }
    }

    private fun idQuery(aid: Long?, bvid: String?): Map<String, String>? {
        val query = buildMap {
            aid?.takeIf { it > 0L }?.let { put("aid", it.toString()) }
            bvid?.trim()?.takeIf { it.isNotBlank() }?.let { put("bvid", it) }
        }
        return query.takeIf { it.isNotEmpty() }
    }

    private fun relationModifyQuery(): Map<String, String> = mapOf(
        "statistics" to "{\"appId\":100,\"platform\":5}",
        "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}",
    )

    private fun relationExtendContent(mid: Long): String =
        "{\"entity\":\"user\",\"entity_id\":$mid}"

    private fun rejectedBusiness(message: String, diagnostic: String): WriteOutcome<Nothing> =
        WriteOutcome.Rejected(
            error = DomainError.BusinessRejected(message = message, diagnosticId = diagnostic),
            layer = FailureLayer.Business,
        )

    private fun FavFolder.toInteractionFolder(): InteractionFolder = InteractionFolder(
        id = id,
        title = title,
        mediaCount = mediaCount,
        isDefault = isDefault,
        isPublic = isPublic,
        contains = favState == 1,
    )

    private fun JsonObject?.optBool(key: String): Boolean {
        val value = this?.get(key) ?: return false
        if (value is JsonNull) return false
        val primitive = value as? JsonPrimitive ?: return false
        return primitive.content.equals("true", ignoreCase = true) || primitive.content == "1"
    }

    private fun JsonObject?.optLong(key: String): Long? {
        val value = this?.get(key) ?: return null
        if (value is JsonNull) return null
        return value.asExactLong()
    }
}
