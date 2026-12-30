package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.session.AccountRole
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class RpcProtocolException(message: String) : Exception(message)

data class RpcFrameLimits(
    val maxWireBytes: Int = 4 * 1024 * 1024,
    val maxDecodedBytes: Int = 16 * 1024 * 1024,
    val gzipThresholdBytes: Int = 64,
)

object RpcFraming {
    fun encode(payload: ByteArray, limits: RpcFrameLimits = RpcFrameLimits()): ByteArray {
        if (payload.size > limits.maxDecodedBytes) {
            throw RpcProtocolException("请求负载超过上限: ${payload.size} > ${limits.maxDecodedBytes}")
        }
        val compress = payload.size > limits.gzipThresholdBytes
        val body = if (compress) gzip(payload) else payload
        if (body.size > limits.maxWireBytes) {
            throw RpcProtocolException("帧负载超过上限: ${body.size} > ${limits.maxWireBytes}")
        }
        val frame = ByteArray(5 + body.size)
        frame[0] = if (compress) 1 else 0
        writeInt32BigEndian(frame, 1, body.size)
        body.copyInto(frame, 5)
        return frame
    }

    fun decode(frame: ByteArray, limits: RpcFrameLimits = RpcFrameLimits()): ByteArray {
        if (frame.size < 5) throw RpcProtocolException("帧缺少 5 字节前缀")
        val flag = frame[0].toInt() and 0xFF
        if (flag != 0 && flag != 1) throw RpcProtocolException("未知压缩标志: $flag")
        val declaredLength =
            ((frame[1].toLong() and 0xFF) shl 24) or
                ((frame[2].toLong() and 0xFF) shl 16) or
                ((frame[3].toLong() and 0xFF) shl 8) or
                (frame[4].toLong() and 0xFF)
        if (declaredLength > limits.maxWireBytes) {
            throw RpcProtocolException("帧负载长度超过上限: $declaredLength > ${limits.maxWireBytes}")
        }
        val length = declaredLength.toInt()
        if (frame.size < 5 + length) {
            throw RpcProtocolException("帧负载被截断: 声明 $length 字节，实际 ${frame.size - 5}")
        }
        if (frame.size > 5 + length) {
            throw RpcProtocolException("帧包含多余尾部字节: ${frame.size - 5 - length}")
        }
        val body = frame.copyOfRange(5, 5 + length)
        if (flag == 1) return gunzipBounded(body, limits.maxDecodedBytes)
        if (body.size > limits.maxDecodedBytes) {
            throw RpcProtocolException("负载超过解码上限: ${body.size} > ${limits.maxDecodedBytes}")
        }
        return body
    }

    fun gzip(data: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(data) }
        return output.toByteArray()
    }

    private fun gunzipBounded(data: ByteArray, maxBytes: Int): ByteArray {
        try {
            GZIPInputStream(ByteArrayInputStream(data)).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw RpcProtocolException("解压后负载超过上限: $maxBytes")
                    }
                    output.write(buffer, 0, read)
                }
                return output.toByteArray()
            }
        } catch (error: RpcProtocolException) {
            throw error
        } catch (error: IOException) {
            throw RpcProtocolException("gzip 解压失败: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun writeInt32BigEndian(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value ushr 24) and 0xFF).toByte()
        target[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 3] = (value and 0xFF).toByte()
    }
}

/** Minimal protobuf wire reader that preserves unknown fields by skipping them safely. */
class ProtoReader(
    private val data: ByteArray,
    private var position: Int = 0,
    private val end: Int = data.size,
) {
    fun hasNext(): Boolean = position < end

    fun remaining(): Int = end - position

    fun readTag(): Pair<Int, Int> {
        val key = readVarint()
        val wireType = (key and 0x7L).toInt()
        val fieldNumber = (key ushr 3).toInt()
        if (fieldNumber <= 0) throw RpcProtocolException("非法 protobuf 字段编号: $fieldNumber")
        return fieldNumber to wireType
    }

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            if (position >= end) throw RpcProtocolException("protobuf varint 被截断")
            val byte = data[position++].toInt() and 0xFF
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result
            shift += 7
        }
        throw RpcProtocolException("protobuf varint 超过 10 字节")
    }

    fun readBytes(): ByteArray {
        val length = readVarint()
        if (length < 0 || length > Int.MAX_VALUE) throw RpcProtocolException("非法长度: $length")
        val count = length.toInt()
        if (count > remaining()) throw RpcProtocolException("protobuf 字段被截断: 需要 $count 字节，剩余 ${remaining()}")
        val result = data.copyOfRange(position, position + count)
        position += count
        return result
    }

    fun readString(): String = readBytes().decodeToString()

    fun readMessage(): ProtoReader = ProtoReader(readBytes())

    fun skip(wireType: Int) {
        when (wireType) {
            0 -> readVarint()
            1 -> skipBytes(8)
            2 -> readBytes()
            5 -> skipBytes(4)
            else -> throw RpcProtocolException("不支持的 protobuf wire type: $wireType")
        }
    }

    private fun skipBytes(count: Int) {
        if (count < 0 || count > remaining()) throw RpcProtocolException("protobuf 跳过字段越界")
        position += count
    }
}

class ProtoWriter {
    private val output = ByteArrayOutputStream()

    fun writeVarintField(fieldNumber: Int, value: Long) {
        writeTag(fieldNumber, 0)
        writeVarint(value)
    }

    fun writeInt64(fieldNumber: Int, value: Long) = writeVarintField(fieldNumber, value)

    fun writeInt32(fieldNumber: Int, value: Int) = writeVarintField(fieldNumber, value.toLong())

    fun writeString(fieldNumber: Int, value: String) = writeBytes(fieldNumber, value.encodeToByteArray())

    fun writeBytes(fieldNumber: Int, value: ByteArray) {
        writeTag(fieldNumber, 2)
        writeVarint(value.size.toLong())
        output.write(value)
    }

    fun writeMessage(fieldNumber: Int, block: ProtoWriter.() -> Unit) {
        val nested = ProtoWriter().apply(block).toByteArray()
        writeBytes(fieldNumber, nested)
    }

    fun toByteArray(): ByteArray = output.toByteArray()

    private fun writeTag(fieldNumber: Int, wireType: Int) {
        require(fieldNumber > 0) { "field number must be positive" }
        writeVarint(((fieldNumber shl 3) or wireType).toLong())
    }

    private fun writeVarint(value: Long) {
        var current = value
        while (true) {
            if (current and 0x7FL.inv() == 0L) {
                output.write(current.toInt())
                return
            }
            output.write(((current and 0x7FL) or 0x80L).toInt())
            current = current ushr 7
        }
    }
}

data class RpcStatusDetail(
    val code: Int? = null,
    val message: String? = null,
)

data class BilibiliRpcStatus(
    val code: Int,
    val message: String,
    val details: List<RpcStatusDetail> = emptyList(),
)

/** Hand-written codec for bilibili.rpc.Status, traceable to PiliPlus's generated rpc.pb.dart. */
object BilibiliStatusProto {
    fun encode(code: Int, message: String, details: List<RpcStatusDetail> = emptyList()): ByteArray =
        ProtoWriter().apply {
            if (code != 0) writeInt32(1, code)
            if (message.isNotEmpty()) writeString(2, message)
            details.forEach { detail ->
                val detailStatus = ProtoWriter().apply {
                    detail.code?.takeIf { it != 0 }?.let { writeInt32(1, it) }
                    detail.message?.takeIf { it.isNotEmpty() }?.let { writeString(2, it) }
                }.toByteArray()
                // google.protobuf.Any: field 2 is value; PiliPlus decodes it as a nested Status.
                writeMessage(3) { writeBytes(2, detailStatus) }
            }
        }.toByteArray()

    fun decode(bytes: ByteArray, depth: Int = 0): BilibiliRpcStatus {
        if (depth > 4) throw RpcProtocolException("Status 嵌套层级超过上限")
        val reader = ProtoReader(bytes)
        var code = 0
        var message = ""
        val details = mutableListOf<RpcStatusDetail>()
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            when {
                field == 1 && wireType == 0 -> code = reader.readVarint().toInt()
                field == 2 && wireType == 2 -> message = reader.readString()
                field == 3 && wireType == 2 -> {
                    val anyReader = reader.readMessage()
                    var valueBytes: ByteArray? = null
                    while (anyReader.hasNext()) {
                        val (anyField, anyWire) = anyReader.readTag()
                        if (anyField == 2 && anyWire == 2) {
                            valueBytes = anyReader.readBytes()
                        } else {
                            anyReader.skip(anyWire)
                        }
                    }
                    if (valueBytes != null) {
                        val detail = decode(valueBytes, depth + 1)
                        details.add(RpcStatusDetail(detail.code, detail.message.ifEmpty { null }))
                    }
                }
                else -> reader.skip(wireType)
            }
        }
        return BilibiliRpcStatus(code, message, details)
    }
}

data class ParsedRpcError(
    val grpcCode: Int,
    val detailCode: Int?,
    val message: String,
    val details: List<RpcStatusDetail>,
)

object RpcStatusHeaders {
    fun parse(
        grpcStatusHeader: String?,
        grpcMessageHeader: String?,
        detailsBinHeader: String?,
    ): ParsedRpcError {
        val grpcCode = grpcStatusHeader?.trim()?.toIntOrNull() ?: -1
        val fallbackMessage = grpcMessageHeader?.let { decodePercent(it) }.orEmpty()
        val detailsBin = detailsBinHeader?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ParsedRpcError(
                grpcCode = grpcCode,
                detailCode = null,
                message = fallbackMessage.ifEmpty { "RPC 失败 ($grpcCode)" },
                details = emptyList(),
            )
        val bytes = decodeBase64(detailsBin)
            ?: return ParsedRpcError(
                grpcCode = grpcCode,
                detailCode = null,
                message = detailsBin,
                details = emptyList(),
            )
        val status = runCatching { BilibiliStatusProto.decode(bytes) }.getOrNull()
            ?: return ParsedRpcError(
                grpcCode = grpcCode,
                detailCode = null,
                message = bytes.decodeToString(),
                details = emptyList(),
            )
        val detailMessages = status.details.mapNotNull { it.message?.takeIf(String::isNotBlank) }
        val message = detailMessages.joinToString("\n").ifBlank {
            status.message.ifBlank { fallbackMessage.ifBlank { "RPC 失败 ($grpcCode)" } }
        }
        return ParsedRpcError(
            grpcCode = grpcCode,
            detailCode = status.details.firstOrNull()?.code,
            message = message,
            details = status.details,
        )
    }

    private fun decodePercent(raw: String): String =
        runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)

    private fun decodeBase64(raw: String): ByteArray? {
        val padded = raw + "=".repeat((-raw.length) and 3)
        return runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
    }
}

object RpcErrorMapper {
    fun map(parsed: ParsedRpcError): DomainError {
        val detailCode = parsed.detailCode?.takeIf { it != 0 }
        if (detailCode != null) {
            return BilibiliErrorMapper.mapBusiness(detailCode, parsed.message)
        }
        val diagnostic = "rpc:${parsed.grpcCode}"
        return when (parsed.grpcCode) {
            16 -> DomainError.LoginExpired(
                message = parsed.message.ifBlank { "登录已过期" },
                diagnosticId = diagnostic,
            )
            7 -> DomainError.Permission(
                message = parsed.message.ifBlank { "没有权限" },
                diagnosticId = diagnostic,
            )
            8 -> DomainError.RateLimited(
                message = parsed.message.ifBlank { "操作过于频繁" },
                diagnosticId = diagnostic,
            )
            4 -> DomainError.Timeout(
                message = parsed.message.ifBlank { "请求超时" },
                diagnosticId = diagnostic,
            )
            5 -> DomainError.Unavailable(
                code = "rpc:5",
                message = parsed.message.ifBlank { "内容不存在" },
                diagnosticId = diagnostic,
            )
            3, 6, 9, 11 -> DomainError.BusinessRejected(
                message = parsed.message.ifBlank { "请求被拒绝" },
                diagnosticId = diagnostic,
            )
            14 -> DomainError.ProtocolFailure(
                message = parsed.message.ifBlank { "服务暂时不可用" },
                diagnosticId = diagnostic,
            )
            else -> DomainError.ProtocolFailure(
                message = parsed.message.ifBlank { "RPC 失败 (${parsed.grpcCode})" },
                diagnosticId = diagnostic,
            )
        }
    }
}

/** A traceable protocol definition: every generated/hand-written type records its source. */
data class ProtoDescriptor(
    val fullName: String,
    val source: String,
) {
    init {
        require(fullName.isNotBlank()) { "fullName must not be blank" }
        require(source.isNotBlank()) { "source must not be blank" }
    }
}

object BiliGrpcDescriptors {
    val STATUS = ProtoDescriptor(
        fullName = "bilibili.rpc.Status",
        source = "PiliPlus/lib/grpc/bilibili/rpc.pb.dart (generated from bilibili/rpc.proto)",
    )
    val VIEW = ProtoDescriptor(
        fullName = "bilibili.app.viewunite.v1.ViewReq",
        source = "PiliPlus/lib/grpc/bilibili/app/viewunite/v1.pb.dart (generated from bilibili/app/viewunite/v1.proto)",
    )
    val VIEW_REPLY = ProtoDescriptor(
        fullName = "bilibili.app.viewunite.v1.ViewReply",
        source = "PiliPlus/lib/grpc/bilibili/app/viewunite/v1.pb.dart (generated from bilibili/app/viewunite/v1.proto)",
    )

    // A10 queued protocol definitions: reply MainList (reply/v1), playurl (playershared), and
    // rcmd app feed. Their generated Dart types exist in PiliPlus but are not wired in A08; the
    // exact blocked fields are recorded in docs/evidence/a08-handoff.md.
}

data class RpcMethod(
    val path: String,
    val requestType: ProtoDescriptor,
    val responseType: ProtoDescriptor,
    val readOnly: Boolean = true,
) {
    init {
        require(path.startsWith("/")) { "RPC path must start with /" }
    }
}

class RpcTransport(
    private val clients: HttpClients,
    private val environment: NetworkEnvironment = clients.environment,
    private val limits: RpcFrameLimits = RpcFrameLimits(),
) {
    suspend fun <T> unary(
        role: AccountRole,
        method: RpcMethod,
        payload: ByteArray,
        frameLimits: RpcFrameLimits = limits,
        decode: (ByteArray) -> T,
    ): ApiResult<T> {
        val frame = try {
            RpcFraming.encode(payload, frameLimits)
        } catch (error: RpcProtocolException) {
            return frameFailure("rpc-frame-encode", error.message ?: "RPC 帧编码失败")
        }
        val url = environment.appBaseUrl.resolve(method.path)
            ?: return frameFailure("rpc-invalid-path", "无法解析 RPC 路径: ${method.path}")
        val request = Request.Builder()
            .url(url)
            .post(frame.toRequestBody(NetworkHeaders.GRPC_CONTENT_TYPE.toMediaType()))
            .build()
        return when (
            val executed = clients.execute(
                client = clients.rpc,
                kind = RequestKind.Rpc,
                bareRequest = request,
                role = role,
                readOnly = method.readOnly,
                followRedirects = false,
            )
        ) {
            is ExecuteResult.Failure -> executed.failure
            is ExecuteResult.Ok -> parseResponse(executed, method, frameLimits, decode)
        }
    }

    private fun <T> parseResponse(
        executed: ExecuteResult.Ok,
        method: RpcMethod,
        frameLimits: RpcFrameLimits,
        decode: (ByteArray) -> T,
    ): ApiResult<T> {
        val contentType = executed.headers["Content-Type"]
        val mimeType = contentType?.substringBefore(';')?.trim()?.lowercase()
        if (mimeType != NetworkHeaders.GRPC_CONTENT_TYPE && mimeType != "application/grpc+proto") {
            return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = "响应类型不是 gRPC: ${contentType ?: "无"}",
                    diagnosticId = "rpc-content-type",
                ),
                layer = FailureLayer.Protocol,
                diagnostic = "rpc-content-type",
            )
        }
        val grpcStatusHeader = executed.headers["Grpc-Status"]
            ?: return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = "缺少 Grpc-Status 响应头",
                    diagnosticId = "rpc-missing-status",
                ),
                layer = FailureLayer.Rpc,
                diagnostic = "rpc-missing-status",
            )
        val grpcStatus = grpcStatusHeader.trim().toIntOrNull()
            ?: return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = "非法 Grpc-Status: ${grpcStatusHeader.take(32)}",
                    diagnosticId = "rpc-invalid-status",
                ),
                layer = FailureLayer.Rpc,
                diagnostic = "rpc-invalid-status",
            )
        if (grpcStatus != 0) {
            val parsed = RpcStatusHeaders.parse(
                grpcStatusHeader = grpcStatusHeader,
                grpcMessageHeader = executed.headers["Grpc-Message"],
                detailsBinHeader = executed.headers["Grpc-Status-Details-Bin"],
            )
            val error = RpcErrorMapper.map(parsed)
            return failure(
                executed,
                error = error,
                layer = FailureLayer.Rpc,
                diagnostic = error.diagnosticId ?: "rpc:$grpcStatus",
                rpcStatus = grpcStatus,
            )
        }
        if (executed.body.isEmpty()) {
            return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = "gRPC 返回空响应",
                    diagnosticId = "rpc-empty-response",
                ),
                layer = FailureLayer.EmptyResponse,
                diagnostic = "rpc-empty-response",
                rpcStatus = 0,
            )
        }
        val payload = try {
            RpcFraming.decode(executed.body, frameLimits)
        } catch (error: RpcProtocolException) {
            return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = error.message ?: "RPC 帧解码失败",
                    diagnosticId = "rpc-frame-decode",
                ),
                layer = FailureLayer.Protocol,
                diagnostic = "rpc-frame-decode",
                rpcStatus = 0,
            )
        }
        val value = try {
            decode(payload)
        } catch (error: RpcProtocolException) {
            return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = error.message ?: "RPC 消息解码失败",
                    diagnosticId = "rpc-message-decode:${method.responseType.fullName}",
                ),
                layer = FailureLayer.Protocol,
                diagnostic = "rpc-message-decode:${method.responseType.fullName}",
                rpcStatus = 0,
            )
        } catch (error: Exception) {
            return failure(
                executed,
                error = DomainError.ProtocolFailure(
                    message = "RPC 消息解码失败",
                    diagnosticId = "rpc-message-decode:${method.responseType.fullName}",
                ),
                layer = FailureLayer.Protocol,
                diagnostic = "rpc-message-decode:${method.responseType.fullName}",
                rpcStatus = 0,
            )
        }
        return ApiResult.Success(value, httpStatus = executed.status, businessCode = 0)
    }

    private fun <T> failure(
        executed: ExecuteResult.Ok,
        error: DomainError,
        layer: FailureLayer,
        diagnostic: String,
        rpcStatus: Int? = null,
    ): ApiResult<T> {
        clients.logFailure(executed.request, RequestKind.Rpc, executed.status, diagnostic)
        return ApiResult.Failure(
            error = error,
            layer = layer,
            httpStatus = executed.status,
            rpcStatus = rpcStatus,
            diagnostic = diagnostic,
        )
    }

    private fun <T> frameFailure(diagnostic: String, message: String): ApiResult<T> =
        ApiResult.Failure(
            error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
            layer = FailureLayer.Protocol,
            diagnostic = diagnostic,
        )
}
