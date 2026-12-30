package dev.biliglass.data.comments

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.ReplyPageDto
import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.library.LocalReplyStore
import dev.biliglass.data.library.SavedReply
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BilibiliErrorMapper
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.RequestKind
import dev.biliglass.data.network.RpcProtocolException
import dev.biliglass.data.network.RpcTransport
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Comment read/write repository: legacy REST, main/reply pagination, writes and anti-fraud checks. */
class CommentRepository(
    private val api: ApiClient,
    private val uploadClients: HttpClients? = null,
    private val rpc: RpcTransport? = null,
    private val accountStore: AccountStore? = null,
    private val replyStore: LocalReplyStore? = null,
    private val recordSettings: CommentRecordSettings? = null,
) {
    private val effectiveRecordSettings: CommentRecordSettings? by lazy {
        recordSettings ?: replyStore?.rootDir?.let { CommentRecordSettings(it) }
    }

    /** Legacy `/x/v2/reply` path kept compatible with existing detail callers and parseReplyPage tests. */
    suspend fun loadRoot(
        oid: Long,
        page: Int = 1,
        sort: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<ReplyPageDto> {
        if (oid <= 0L) {
            return contractFailure("缺少评论对象", "missing-comment-oid")
        }
        return api.getEnvelope(
            role = role,
            path = "/x/v2/reply",
            query = mapOf(
                "oid" to oid.toString(),
                "type" to "1",
                "sort" to sort.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.coerceIn(1, 40).toString(),
            ),
            queryKey = "comments:$oid:sort=$sort:page=$page",
        ).mapContract(BiliContractMappers::parseReplyPage)
    }

    /** Loads the signed-in user's reply emote panel; anonymous uses bundled fallback chips. */
    suspend fun loadEmotePackages(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<CommentEmotePackage>> = api.getEnvelope(
        role = role,
        path = "/x/emote/user/panel/web",
        query = mapOf(
            "business" to "reply",
            "web_location" to "333.1245",
        ),
        queryKey = "emotes:reply",
    ).mapContract(CommentEmoteParser::parse)

    suspend fun loadMain(
        oid: Long,
        type: Int = 1,
        sort: CommentSort = CommentSort.Hot,
        offset: String? = null,
        seekRpid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CommentPage> {
        if (oid <= 0L) return contractFailure("缺少评论对象", "missing-comment-oid")
        val legacyPage = offset?.takeIf { it.startsWith("page:") }?.removePrefix("page:")?.toIntOrNull()
        if (legacyPage != null && legacyPage > 0) {
            return loadLegacyPage(oid, type, sort, legacyPage, role)
        }
        val escaped = (offset ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
        val query = buildMap {
            put("oid", oid.toString())
            put("type", type.toString())
            put("mode", sort.mode.toString())
            put("pagination_str", "{\"offset\":\"$escaped\"}")
            put("plat", "1")
            put("seek_rpid", (seekRpid ?: 0L).toString())
            put("web_location", "1315875")
        }
        val result = api.getEnvelope(
            role = role,
            path = "/x/v2/reply/main",
            query = query,
            queryKey = "comments-main:$oid:$type:${sort.name}:${offset.orEmpty()}:${seekRpid ?: 0}",
        ).mapContract(CommentMappers::parseMainPage)
        if (result is ApiResult.Failure && result.error is DomainError.Verification) {
            return loadLegacyPage(oid = oid, type = type, sort = sort, page = 1, role = role)
        }
        if (result is ApiResult.Success && offset != null) {
            val page = result.value
            if (page.hasMore && page.nextOffset == offset) {
                return ApiResult.Success(
                    page.copy(hasMore = false),
                    httpStatus = result.httpStatus,
                    businessCode = result.businessCode,
                )
            }
        }
        return result
    }

    private suspend fun loadLegacyPage(
        oid: Long,
        type: Int,
        sort: CommentSort,
        page: Int,
        role: AccountRole,
    ): ApiResult<CommentPage> {
        val legacySort = if (sort == CommentSort.Time) 0 else 1
        val result = api.getEnvelope(
            role = role,
            path = "/x/v2/reply",
            query = mapOf(
                "oid" to oid.toString(),
                "type" to type.toString(),
                "sort" to legacySort.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to "20",
            ),
            queryKey = "comments-legacy:$oid:$type:$legacySort:$page",
        ).mapContract(CommentMappers::parseLegacyPage)
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val parsed = result.value
                val hasMore = parsed.hasMore
                ApiResult.Success(
                    parsed.copy(
                        nextOffset = if (hasMore) "page:${page + 1}" else null,
                        hasMore = hasMore,
                    ),
                    httpStatus = result.httpStatus,
                    businessCode = result.businessCode,
                )
            }
        }
    }

    /** Loads one main page and applies the requested UP/user/VIP/link projection. */
    suspend fun loadMainFor(
        query: CommentQueryState,
        offset: String? = null,
        seekRpid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CommentPage> = when (
        val result = loadMain(
            oid = query.oid,
            type = query.type,
            sort = query.sort,
            offset = offset,
            seekRpid = seekRpid,
            role = role,
        )
    ) {
        is ApiResult.Success -> ApiResult.Success(
            CommentProjector.apply(result.value, query),
            httpStatus = result.httpStatus,
            businessCode = result.businessCode,
        )
        is ApiResult.Failure -> result
    }

    suspend fun loadReplies(
        oid: Long,
        root: Long,
        page: Int = 1,
        pageSize: Int = 20,
        type: Int = 1,
        sort: Int = 1,
        dialogRpid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CommentReplyPage> {
        if (oid <= 0L || root <= 0L) return contractFailure("缺少评论定位参数", "missing-comment-root")
        val csrf = accountStore?.snapshot(role)?.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
        val query = buildMap {
            put("oid", oid.toString())
            put("root", root.toString())
            put("pn", page.coerceAtLeast(1).toString())
            put("ps", pageSize.coerceIn(1, 40).toString())
            put("type", type.toString())
            put("sort", sort.toString())
            dialogRpid?.takeIf { it > 0L }?.let { put("dialog", it.toString()) }
            csrf?.let { put("csrf", it) }
        }
        return api.getEnvelope(
            role = role,
            path = "/x/v2/reply/reply",
            query = query,
            queryKey = "comments-reply:$oid:$root:$page:$sort:$dialogRpid",
        ).mapContract { envelope -> CommentMappers.parseReplyList(envelope, page, pageSize) }
    }

    suspend fun locateReply(
        oid: Long,
        rpid: Long,
        sort: CommentSort = CommentSort.Hot,
        dialogRpid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CommentPage> {
        if (oid <= 0L || rpid <= 0L) return contractFailure("缺少评论定位参数", "missing-comment-locate")
        return loadMain(oid = oid, sort = sort, seekRpid = rpid, role = role)
    }

    suspend fun translateComment(
        oid: Long,
        rpid: Long,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<String> {
        if (oid <= 0L || rpid <= 0L) return contractFailure("缺少评论翻译参数", "translate-missing-id")
        val transport = rpc ?: return ApiResult.Failure(
            error = DomainError.Unavailable(
                code = "translate-unconfigured",
                message = "评论翻译需要 RPC 客户端，当前功能不可用",
                diagnosticId = "translate-no-rpc",
            ),
            layer = FailureLayer.Protocol,
            diagnostic = "translate-no-rpc",
        )
        val payload = ReplyTranslationProto.encodeRequest(type.toLong(), oid, listOf(rpid))
        return when (
            val result = transport.unary(
                role = role,
                method = ReplyTranslationProto.method,
                payload = payload,
            ) { bytes ->
                val map = ReplyTranslationProto.decodeResponse(bytes)
                map[rpid] ?: throw RpcProtocolException("翻译响应缺少目标评论")
            }
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val text = result.value.trim()
                if (text.isEmpty()) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure("翻译服务未返回译文", "translate-empty"),
                        layer = FailureLayer.Protocol,
                        diagnostic = "translate-empty",
                    )
                } else {
                    ApiResult.Success(text)
                }
            }
        }
    }

    // ---------------------------- Image upload ----------------------------

    suspend fun uploadImage(
        bytes: ByteArray,
        filename: String = "comment.jpg",
        mimeType: String = "image/jpeg",
        role: AccountRole = AccountRole.Main,
    ): ApiResult<UploadedCommentImage> {
        if (bytes.isEmpty()) return contractFailure("图片内容为空", "image-upload-empty")
        if (bytes.size > MaxImageBytes) {
            return ApiResult.Failure(
                error = DomainError.BusinessRejected("图片不能超过 8 MiB", "image-upload-too-large"),
                layer = FailureLayer.Business,
                diagnostic = "image-upload-too-large",
            )
        }
        val clients = uploadClients ?: return ApiResult.Failure(
            error = DomainError.Unavailable(
                code = "image-upload-unconfigured",
                message = "图片上传客户端未配置",
                diagnosticId = "image-upload-unconfigured",
            ),
            layer = FailureLayer.Protocol,
            diagnostic = "image-upload-unconfigured",
        )
        val snapshot = accountStore?.snapshot(role)
        val csrf = snapshot?.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
        if (snapshot?.isAuthenticated != true || csrf == null) {
            return ApiResult.Failure(
                error = DomainError.LoginExpired("请先登录后上传图片", "login-required"),
                layer = FailureLayer.Business,
                diagnostic = "login-required",
            )
        }
        val sanitized = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "comment.jpg" }
        val mediaType = mimeType.toMediaType()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file_up", sanitized, bytes.toRequestBody(mediaType))
            .addFormDataPart("category", "daily")
            .addFormDataPart("biz", "new_dyn")
            .addFormDataPart("csrf", csrf)
            .build()
        val url = clients.environment.apiBaseUrl.resolve("x/dynamic/feed/draw/upload_bfs")
            ?: return contractFailure("图片上传地址无效", "image-upload-url")
        val request = Request.Builder().url(url).post(body).build()
        val bound = clients.bind(RequestKind.Api, role, request)
        val response = try {
            awaitUploadClients(clients.api.newCall(bound))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val mapped = BilibiliErrorMapper.mapTransport(error)
            return ApiResult.Failure(
                error = mapped,
                layer = FailureLayer.Transport,
                diagnostic = mapped.diagnosticId,
            )
        }
        if (response.code !in 200..299) {
            val error = BilibiliErrorMapper.mapHttp(response.code)
            return ApiResult.Failure(
                error = error,
                layer = FailureLayer.Http,
                httpStatus = response.code,
                diagnostic = error.diagnosticId,
            )
        }
        return when (val parsed = api.parser.parse(response.body.decodeToString(), allowNullData = false)) {
            is ApiResult.Failure -> parsed
            is ApiResult.Success -> {
                val data = parsed.value.data as? JsonObject
                val imageUrl = data?.optString("image_url")?.takeIf { it.isNotBlank() }
                    ?: return ApiResult.Failure(
                        error = DomainError.ProtocolFailure("图片上传响应缺少地址", "image-upload-missing-url"),
                        layer = FailureLayer.Protocol,
                        diagnostic = "image-upload-missing-url",
                    )
                ApiResult.Success(
                    UploadedCommentImage(
                        url = imageUrl,
                        width = data.optLong("image_width")?.toInt() ?: 0,
                        height = data.optLong("image_height")?.toInt() ?: 0,
                        sizeBytes = data.optString("img_size")?.toDoubleOrNull() ?: 0.0,
                    ),
                    httpStatus = response.code,
                )
            }
        }
    }

    private data class UploadResponse(val code: Int, val body: ByteArray)

    private suspend fun awaitUploadClients(call: Call): UploadResponse = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val code = response.code
                        val bytes = response.body?.bytes() ?: ByteArray(0)
                        response.close()
                        if (continuation.isActive) continuation.resume(UploadResponse(code, bytes))
                    } catch (error: IOException) {
                        response.close()
                        if (continuation.isActive) continuation.resumeWithException(error)
                    } catch (error: Throwable) {
                        response.close()
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            },
        )
    }

    // ---------------------------- Comment writes ----------------------------

    suspend fun addComment(
        oid: Long,
        type: Int = 1,
        message: String,
        root: Long = 0L,
        parent: Long = 0L,
        pictures: List<UploadedCommentImage> = emptyList(),
        atNameToMid: Map<String, Long> = emptyMap(),
        syncToDynamic: Boolean = false,
        bvid: String? = null,
        videoTitle: String? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<CommentItem?> {
        val text = message.trim()
        if (oid <= 0L) return rejectedBusiness("缺少评论对象", "comment-missing-oid")
        if (text.isEmpty()) return rejectedBusiness("评论内容不能为空", "comment-empty")
        if (text.length > MaxCommentLength) {
            return rejectedBusiness("评论内容不能超过 $MaxCommentLength 个字符", "comment-too-long")
        }
        if (pictures.size > MaxCommentPictures) {
            return rejectedBusiness("评论最多携带 $MaxCommentPictures 张图片", "comment-too-many-pictures")
        }
        if (parent > 0L && root <= 0L) {
            return rejectedBusiness("楼中楼评论缺少根评论", "comment-missing-root")
        }
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = buildMap {
            put("type", type.toString())
            put("oid", oid.toString())
            put("message", text)
            if (root > 0L) put("root", root.toString())
            if (parent > 0L) put("parent", parent.toString())
            if (pictures.isNotEmpty()) {
                put("pictures", buildJsonArray { pictures.forEach { add(it.toWireJson()) } }.toString())
            }
            if (atNameToMid.isNotEmpty()) {
                put(
                    "at_name_to_mid",
                    buildJsonObject {
                        atNameToMid.forEach { (name, mid) -> put(name, JsonPrimitive(mid)) }
                    }.toString(),
                )
            }
            if (syncToDynamic) put("sync_to_dynamic", "1")
            put("csrf", csrf)
        }
        val accountMid = accountStore?.snapshot(role)?.accountId
        val outcome = api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/add",
            form = form,
            parse = { envelope ->
                ApiResult.Success(CommentMappers.parseAddedReply(envelope))
            },
            statusQuery = {
                val checked = checkPublished(oid, type, root, parent, text, accountMid, role)
                if (checked is WriteOutcome.Confirmed) {
                    checked.value?.let { posted ->
                        recordSavedReply(accountMid, posted, oid, type, root, parent, text, bvid, videoTitle)
                    }
                }
                checked
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            val reply = outcome.value
            if (reply != null) {
                recordSavedReply(accountMid, reply, oid, type, root, parent, text, bvid, videoTitle)
            }
        }
        return outcome
    }

    suspend fun deleteComment(
        oid: Long,
        rpid: Long,
        type: Int = 1,
        rootRpid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (oid <= 0L || rpid <= 0L) return rejectedBusiness("缺少评论标识", "comment-missing-id")
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/del",
            form = mapOf(
                "type" to type.toString(),
                "oid" to oid.toString(),
                "rpid" to rpid.toString(),
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                val rootForCheck = rootRpid?.takeIf { it > 0L } ?: rpid
                when (val presence = replyPresence(oid, rootForCheck, rpid, type, role)) {
                    is ApiResult.Success -> if (!presence.value) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("评论仍然存在", "comment-delete-unconfirmed"),
                            "comment-delete-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        presence.error,
                        presence.diagnostic ?: "comment-delete-check-failed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            runCatching {
                replyStore?.remove(accountStore?.snapshot(role)?.accountId, rpid)
            }
        }
        return outcome
    }

    suspend fun toggleCommentLike(
        oid: Long,
        rpid: Long,
        like: Boolean,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        if (oid <= 0L || rpid <= 0L) return rejectedBusiness("缺少评论标识", "comment-missing-id")
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/action",
            form = mapOf(
                "type" to type.toString(),
                "oid" to oid.toString(),
                "rpid" to rpid.toString(),
                "action" to if (like) "1" else "0",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(like) },
        )
    }

    suspend fun toggleCommentDislike(
        oid: Long,
        rpid: Long,
        dislike: Boolean,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        if (oid <= 0L || rpid <= 0L) return rejectedBusiness("缺少评论标识", "comment-missing-id")
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/hate",
            form = mapOf(
                "type" to type.toString(),
                "oid" to oid.toString(),
                "rpid" to rpid.toString(),
                "action" to if (dislike) "1" else "0",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(dislike) },
        )
    }

    suspend fun setCommentPinned(
        oid: Long,
        rpid: Long,
        pinned: Boolean,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Boolean> {
        if (oid <= 0L || rpid <= 0L) return rejectedBusiness("缺少评论标识", "comment-missing-id")
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/top",
            form = mapOf(
                "oid" to oid.toString(),
                "type" to type.toString(),
                "rpid" to rpid.toString(),
                "action" to if (pinned) "1" else "0",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(pinned) },
            statusQuery = {
                when (val check = fetchMainPage(oid, type, CommentSort.Hot, null, null, role)) {
                    is ApiResult.Success -> {
                        val isPinnedNow = check.value.topItems.any { it.rpid == rpid }
                        if (isPinnedNow == pinned) {
                            WriteOutcome.Confirmed(pinned)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("置顶状态尚未确认", "comment-pin-unconfirmed"),
                                "comment-pin-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "comment-pin-check-failed",
                    )
                }
            },
        )
    }

    suspend fun reportComment(
        oid: Long,
        rpid: Long,
        reasonType: Int,
        reasonDesc: String? = null,
        banUid: Boolean = true,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (oid <= 0L || rpid <= 0L) return rejectedBusiness("缺少评论标识", "comment-missing-id")
        if (reasonType < 0) return rejectedBusiness("请选择举报理由", "comment-report-reason")
        val description = reasonDesc?.trim().orEmpty()
        if ((reasonType == 0 || reasonType == 22) && description.isEmpty()) {
            return rejectedBusiness("该举报理由需要填写补充说明", "comment-report-description")
        }
        val (csrf, rejectedOutcome) = writeCsrf(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = buildMap {
            put("add_blacklist", banUid.toString())
            put("csrf", csrf)
            put("gaia_source", "main_h5")
            put("oid", oid.toString())
            put("platform", "android")
            put("reason", reasonType.toString())
            put("rpid", rpid.toString())
            put("scene", "main")
            put("type", type.toString())
            description.takeIf { it.isNotEmpty() }?.let { put("content", it) }
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/report",
            form = form,
            parse = { ApiResult.Success(Unit) },
        )
    }

    // ---------------------------- Anti-fraud check ----------------------------

    /** Authoritative lookup used before allowing a user to resend after an uncertain timeout. */
    suspend fun checkPublishedComment(
        oid: Long,
        type: Int = 1,
        root: Long = 0L,
        parent: Long = 0L,
        message: String,
        bvid: String? = null,
        videoTitle: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CommentItem?> {
        val text = message.trim()
        if (oid <= 0L || text.isEmpty()) return contractFailure("缺少评论核查参数", "comment-check-missing")
        val accountMid = accountStore?.snapshot(role)?.accountId
        return when (val outcome = checkPublished(oid, type, root, parent, text, accountMid, role)) {
            is WriteOutcome.Confirmed -> {
                val item = outcome.value
                if (item != null) {
                    recordSavedReply(accountMid, item, oid, type, root, parent, text, bvid, videoTitle)
                }
                ApiResult.Success(item)
            }
            is WriteOutcome.Rejected -> ApiResult.Failure(
                error = outcome.error,
                layer = outcome.layer,
                diagnostic = outcome.error.diagnosticId,
            )
            is WriteOutcome.Uncertain -> ApiResult.Failure(
                error = outcome.error,
                layer = FailureLayer.Protocol,
                diagnostic = outcome.diagnosticId,
            )
        }
    }

    suspend fun verifyCommentStatus(
        oid: Long,
        rpid: Long,
        type: Int = 1,
        root: Long = 0L,
        parent: Long = 0L,
        mid: Long? = null,
        message: String = "",
    ): ApiResult<AntiFraudResult> {
        if (oid <= 0L || rpid <= 0L) return contractFailure("缺少评论核查参数", "antifraud-missing-id")
        val anonRole = anonymousRole()
        if (root == 0L) {
            val anonymousVisible = if (anonRole != null) {
                when (val lookup = lookupRootInMainList(oid, type, rpid, anonRole)) {
                    is ApiResult.Success -> lookup.value
                    is ApiResult.Failure -> return lookup
                }
            } else {
                null
            }
            if (anonymousVisible == true) {
                return ApiResult.Success(
                    AntiFraudResult(
                        visibleAnonymously = true,
                        visibleLoggedIn = true,
                        shadowBanned = false,
                        conclusion = "匿名状态下可见该评论，评论状态正常。",
                    ),
                )
            }
            val loggedIn = when (val lookup = lookupReplies(oid, rpid, rpid, type, AccountRole.Main)) {
                is ApiResult.Success -> lookup.value.found
                is ApiResult.Failure -> return lookup
            }
            if (!loggedIn) {
                return ApiResult.Success(
                    AntiFraudResult(
                        visibleAnonymously = anonymousVisible,
                        visibleLoggedIn = false,
                        shadowBanned = false,
                        conclusion = "无法找到你的评论，可能已删除或仅自己不可见；如仍认为已发布，可前往安全中心申诉。",
                    ),
                )
            }
            val anonymousReply = if (anonRole != null) {
                when (val lookup = lookupReplies(oid, rpid, rpid, type, anonRole)) {
                    is ApiResult.Success -> lookup.value
                    is ApiResult.Failure -> null
                }
            } else {
                null
            }
            val shadowBanned = anonymousReply?.errorCode == 12022
            val conclusion = when {
                shadowBanned -> "匿名状态下不可见、登录状态下可见，疑似 shadow ban（仅自己可见），可前往安全中心申诉。"
                anonymousReply?.found == true ->
                    "登录状态下可见，且匿名接口仍可获取该评论，疑似评论区受限或为你的视频，请以公开页面为准。"
                anonymousReply?.errorCode != null ->
                    "匿名状态下未找到该评论（错误码 ${anonymousReply.errorCode}），登录状态下可见，疑似仅自己可见。"
                anonymousVisible == null ->
                    "当前没有匿名角色，仅确认登录状态下可见。"
                else ->
                    "匿名列表未展示、登录状态下可见，疑似 shadow ban 或评论区过滤，可前往安全中心申诉。"
            }
            return ApiResult.Success(
                AntiFraudResult(
                    visibleAnonymously = anonymousVisible ?: anonymousReply?.found,
                    visibleLoggedIn = true,
                    shadowBanned = shadowBanned,
                    conclusion = conclusion,
                ),
            )
        }
        val anonLookup = if (anonRole != null) {
            when (val lookup = lookupReplies(oid, root, rpid, type, anonRole)) {
                is ApiResult.Success -> lookup.value
                is ApiResult.Failure -> return lookup
            }
        } else {
            null
        }
        if (anonLookup?.found == true) {
            return ApiResult.Success(
                AntiFraudResult(
                    visibleAnonymously = true,
                    visibleLoggedIn = true,
                    shadowBanned = false,
                    conclusion = "匿名状态下找到了你的评论，评论正常。",
                ),
            )
        }
        val loggedLookup = when (val lookup = lookupReplies(oid, root, rpid, type, AccountRole.Main)) {
            is ApiResult.Success -> lookup.value
            is ApiResult.Failure -> return lookup
        }
        if (loggedLookup.found) {
            return ApiResult.Success(
                AntiFraudResult(
                    visibleAnonymously = anonLookup?.found,
                    visibleLoggedIn = true,
                    shadowBanned = true,
                    conclusion = "匿名状态下不可见、登录状态下可见，疑似 shadow ban（仅自己可见），可前往安全中心申诉。",
                ),
            )
        }
        val conclusion = when {
            anonLookup == null -> "登录状态下未找到该评论，可能已删除或不可见。"
            anonLookup.errorCode == 12022 ->
                "匿名状态下不可见（错误码 12022），登录状态下也未找到，可能已删除或仍处于 shadow ban 状态。"
            else -> "在匿名与登录状态下均未找到该评论，可能已删除或处于不可见状态。"
        }
        return ApiResult.Success(
            AntiFraudResult(
                visibleAnonymously = anonLookup?.found,
                visibleLoggedIn = false,
                shadowBanned = false,
                conclusion = conclusion,
            ),
        )
    }

    private fun anonymousRole(): AccountRole? {
        val store = accountStore ?: return null
        return AccountRole.entries.firstOrNull { role ->
            val snapshot = store.snapshot(role)
            snapshot.isAnonymous && !(role == AccountRole.History && snapshot.resolvedFrom == AccountRole.Main)
        }
    }

    private data class ReplyLookup(val found: Boolean, val errorCode: Int? = null)

    private suspend fun lookupRootInMainList(
        oid: Long,
        type: Int,
        rpid: Long,
        role: AccountRole,
    ): ApiResult<Boolean> = when (
        val result = fetchMainPage(oid, type, CommentSort.Time, "", null, role)
    ) {
        is ApiResult.Success -> {
            val page = result.value
            ApiResult.Success(page.topItems.any { it.rpid == rpid } || page.items.any { it.rpid == rpid })
        }
        is ApiResult.Failure -> {
            val code = result.businessCode
            if (code == 12022 || code == 12002 || code == -404 || code == 62002 ||
                result.error is DomainError.Unavailable
            ) {
                ApiResult.Success(false)
            } else {
                result
            }
        }
    }

    private suspend fun lookupReplies(
        oid: Long,
        root: Long,
        rpid: Long,
        type: Int,
        role: AccountRole,
    ): ApiResult<ReplyLookup> {
        for (page in 1..MaxAntifraudPages) {
            when (val result = fetchRepliesPage(oid, root, page, type, role)) {
                is ApiResult.Success -> {
                    val data = result.value
                    if (data.root?.rpid == rpid || data.items.any { it.rpid == rpid }) {
                        return ApiResult.Success(ReplyLookup(found = true))
                    }
                    if (!data.hasMore || data.items.isEmpty()) return ApiResult.Success(ReplyLookup(found = false))
                }
                is ApiResult.Failure -> {
                    val code = result.businessCode
                    if (code == 12022 || code == 12002 || code == -404 || code == 62002 ||
                        result.error is DomainError.Unavailable
                    ) {
                        return ApiResult.Success(ReplyLookup(found = false, errorCode = code))
                    }
                    return result
                }
            }
        }
        return ApiResult.Failure(
            error = DomainError.ProtocolFailure("楼中楼较多，评论状态尚未确认", "comment-check-incomplete"),
            layer = FailureLayer.Protocol,
            diagnostic = "comment-check-incomplete",
        )
    }

    private suspend fun replyPresence(
        oid: Long,
        root: Long,
        rpid: Long,
        type: Int,
        role: AccountRole,
    ): ApiResult<Boolean> {
        for (page in 1..MaxAntifraudPages) {
            when (val result = fetchRepliesPage(oid, root, page, type, role)) {
                is ApiResult.Success -> {
                    val data = result.value
                    if (data.root?.rpid == rpid || data.items.any { it.rpid == rpid }) {
                        return ApiResult.Success(true)
                    }
                    if (!data.hasMore || data.items.isEmpty()) return ApiResult.Success(false)
                }
                is ApiResult.Failure -> {
                    val code = result.businessCode
                    if (code == 12022 || code == 12002 || code == -404 || code == 62002 ||
                        result.error is DomainError.Unavailable
                    ) {
                        return ApiResult.Success(false)
                    }
                    return result
                }
            }
        }
        return ApiResult.Failure(
            error = DomainError.ProtocolFailure("楼中楼较多，评论状态尚未确认", "comment-check-incomplete"),
            layer = FailureLayer.Protocol,
            diagnostic = "comment-check-incomplete",
        )
    }

    private suspend fun checkPublished(
        oid: Long,
        type: Int,
        root: Long,
        parent: Long,
        message: String,
        accountMid: Long?,
        role: AccountRole,
    ): WriteOutcome<CommentItem?> {
        if (root > 0L) {
            for (page in 1..3) {
                when (val result = fetchRepliesPage(oid, root, page, type, role)) {
                    is ApiResult.Success -> {
                        val match = result.value.items.firstOrNull { item ->
                            item.message.trim() == message && (accountMid == null || item.mid == accountMid)
                        }
                        if (match != null) return WriteOutcome.Confirmed(match)
                        if (!result.value.hasMore) break
                    }
                    is ApiResult.Failure -> if (page == 1) {
                        return WriteOutcome.Uncertain(
                            result.error,
                            result.diagnostic ?: "comment-publish-check-failed",
                        )
                    } else {
                        break
                    }
                }
            }
            return WriteOutcome.Uncertain(
                DomainError.ProtocolFailure("未在楼中楼中确认到刚提交的评论", "comment-publish-unconfirmed"),
                "comment-publish-unconfirmed",
            )
        }
        var offset: String? = null
        var pages = 0
        while (pages < 3) {
            when (val result = fetchMainPage(oid, type, CommentSort.Time, offset, null, role)) {
                is ApiResult.Success -> {
                    val page = result.value
                    val candidates = page.topItems + page.items
                    val match = candidates.firstOrNull { item ->
                        item.message.trim() == message && (accountMid == null || item.mid == accountMid)
                    }
                    if (match != null) return WriteOutcome.Confirmed(match)
                    val next = page.nextOffset
                    if (!page.hasMore || next == null || next == offset) break
                    offset = next
                    pages++
                }
                is ApiResult.Failure -> {
                    if (pages == 0) {
                        return WriteOutcome.Uncertain(
                            result.error,
                            result.diagnostic ?: "comment-publish-check-failed",
                        )
                    }
                    break
                }
            }
        }
        return WriteOutcome.Uncertain(
            DomainError.ProtocolFailure("未在最新评论中确认到刚提交的评论", "comment-publish-unconfirmed"),
            "comment-publish-unconfirmed",
        )
    }

    private suspend fun fetchMainPage(
        oid: Long,
        type: Int,
        sort: CommentSort,
        offset: String?,
        seekRpid: Long?,
        role: AccountRole,
    ): ApiResult<CommentPage> {
        val escaped = (offset ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
        return api.getEnvelope(
            role = role,
            path = "/x/v2/reply/main",
            query = mapOf(
                "oid" to oid.toString(),
                "type" to type.toString(),
                "mode" to sort.mode.toString(),
                "pagination_str" to "{\"offset\":\"$escaped\"}",
                "plat" to "1",
                "seek_rpid" to (seekRpid ?: 0L).toString(),
            ),
            queryKey = "comment-check-main:$oid:$type:${sort.name}:${offset.orEmpty()}",
        ).mapContract(CommentMappers::parseMainPage)
    }

    private suspend fun fetchRepliesPage(
        oid: Long,
        root: Long,
        page: Int,
        type: Int,
        role: AccountRole,
    ): ApiResult<CommentReplyPage> = api.getEnvelope(
        role = role,
        path = "/x/v2/reply/reply",
        query = mapOf(
            "oid" to oid.toString(),
            "root" to root.toString(),
            "pn" to page.toString(),
            "ps" to "20",
            "type" to type.toString(),
            "sort" to "1",
        ),
        queryKey = "comment-check-reply:$oid:$root:$page",
    ).mapContract { envelope -> CommentMappers.parseReplyList(envelope, page, 20) }

    private suspend fun recordSavedReply(
        accountMid: Long?,
        item: CommentItem,
        oid: Long,
        type: Int,
        root: Long,
        parent: Long,
        message: String,
        bvid: String? = null,
        videoTitle: String? = null,
    ) {
        val store = replyStore ?: return
        val accountId = accountMid ?: accountStore?.snapshot(AccountRole.Main)?.accountId ?: return
        if (item.rpid <= 0L) return
        val settings = effectiveRecordSettings
        if (settings != null && !runCatching { settings.isEnabled(accountId) }.getOrDefault(true)) return
        runCatching {
            store.add(
                accountId,
                SavedReply(
                    accountId = accountId,
                    rpid = item.rpid,
                    oid = oid,
                    type = type,
                    root = root,
                    parent = parent,
                    message = item.message.ifBlank { message },
                    ctime = item.ctime.takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000L),
                    like = item.like,
                    pictures = item.pictures,
                    videoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() },
                    bvid = bvid?.trim()?.takeIf { it.isNotEmpty() },
                ),
            )
        }
    }

    private fun writeCsrf(role: AccountRole): Pair<String, WriteOutcome<Nothing>?> {
        val snap = accountStore?.snapshot(role)
            ?: return "" to rejectedLogin("登录状态不可用")
        if (!snap.isAuthenticated) return "" to rejectedLogin("请先登录后操作")
        val csrf = snap.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
            ?: return "" to rejectedLogin("当前登录缺少 bili_jct，请重新登录或导入 Cookie")
        return csrf to null
    }

    private fun rejectedLogin(message: String): WriteOutcome<Nothing> = WriteOutcome.Rejected(
        error = DomainError.LoginExpired(message = message, diagnosticId = "login-required"),
        layer = FailureLayer.Business,
    )

    private fun rejectedBusiness(message: String, diagnostic: String): WriteOutcome<Nothing> = WriteOutcome.Rejected(
        error = DomainError.BusinessRejected(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Business,
    )

    private fun JsonObject?.optString(key: String): String? {
        val value = this?.get(key) ?: return null
        if (value is JsonNull) return null
        return value.asStringOrNull()
    }

    private fun JsonObject?.optLong(key: String): Long? {
        val value = this?.get(key) ?: return null
        if (value is JsonNull) return null
        return value.asExactLong()
    }

    private companion object {
        const val MaxCommentLength = 1_000
        const val MaxCommentPictures = 9
        const val MaxImageBytes = 8 * 1024 * 1024
        const val MaxAntifraudPages = 5
    }
}
