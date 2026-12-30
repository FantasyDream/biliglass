package dev.biliglass.data.cast

import java.net.URI

object CastCompatibilityPolicy {
    fun inferProtocol(uri: String, mimeType: String? = null): CastResourceProtocol {
        val raw = uri.trim()
        val lowerUri = raw.lowercase()
        val mime = mimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return when {
            lowerUri.startsWith("file:") || lowerUri.startsWith("content:") || lowerUri.startsWith("asset:") ->
                CastResourceProtocol.LocalFile
            mime.contains("dash") || lowerUri.substringBefore('?').endsWith(".mpd") -> CastResourceProtocol.Dash
            mime in setOf("application/x-mpegurl", "application/vnd.apple.mpegurl") ||
                lowerUri.substringBefore('?').endsWith(".m3u8") -> CastResourceProtocol.Hls
            lowerUri.startsWith("http://") || lowerUri.startsWith("https://") -> CastResourceProtocol.Progressive
            else -> CastResourceProtocol.Other
        }
    }

    fun evaluate(
        resource: CastResource,
        device: DlnaDevice? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): CastCompatibilityResult {
        val uri = resource.uri.trim()
        val protocol = if (resource.protocol == CastResourceProtocol.Other) {
            inferProtocol(uri, resource.mimeType)
        } else {
            resource.protocol
        }
        if (uri.isEmpty()) {
            return CastCompatibilityResult(false, protocol, "播放地址为空")
        }
        if (protocol == CastResourceProtocol.Dash) {
            return CastCompatibilityResult(
                false,
                protocol,
                "接收端不支持 DASH 投屏，请切换 HLS 或渐进流地址",
            )
        }
        if (protocol == CastResourceProtocol.LocalFile) {
            return CastCompatibilityResult(
                false,
                protocol,
                "本地 file/content 资源无法被 DLNA 接收端直连，请改用远程地址或局域网中继",
            )
        }
        if (protocol == CastResourceProtocol.Other) {
            return CastCompatibilityResult(false, protocol, "不支持的投屏资源协议")
        }
        val parsed = runCatching { URI(uri) }.getOrNull()
            ?: return CastCompatibilityResult(false, protocol, "播放地址格式无效")
        if (!parsed.scheme.equals("http", ignoreCase = true) && !parsed.scheme.equals("https", ignoreCase = true)) {
            return CastCompatibilityResult(false, protocol, "DLNA 仅支持 HTTP/HTTPS 渐进流或 HLS")
        }
        val host = parsed.host.orEmpty().lowercase()
        if (host == "localhost" || host == "::1" || host == "[::1]" || host == "0.0.0.0" ||
            host.startsWith("127.") || host.startsWith("0.0.0.0")
        ) {
            return CastCompatibilityResult(false, protocol, "接收端无法访问仅限本机的播放地址")
        }
        if (resource.expiresAtMillis != null && nowMillis >= resource.expiresAtMillis) {
            return CastCompatibilityResult(false, protocol, "播放地址已过期，请刷新后重试")
        }
        if (device != null && !device.supportsAvTransport) {
            return CastCompatibilityResult(false, protocol, "该设备不提供 AVTransport 播放控制")
        }
        if (device != null &&
            (!device.supportsAvTransportAction("SetAVTransportURI") || !device.supportsAvTransportAction("Play"))
        ) {
            return CastCompatibilityResult(
                false,
                protocol,
                "接收端未声明完整的 AVTransport 播放控制（SetAVTransportURI/Play）",
            )
        }
        if (device != null && !device.sinkProtocolInfo.isNullOrEmpty()) {
            val candidates = mimeCandidates(resource, protocol)
            if (candidates.isNotEmpty() && !supportsAnySinkProtocol(device.sinkProtocolInfo, candidates)) {
                return CastCompatibilityResult(
                    false,
                    protocol,
                    "接收端未声明支持 ${candidates.joinToString("/")}（SinkProtocolInfo 不匹配）",
                )
            }
        }
        val warnings = buildList {
            if (resource.headers.keys.any { it.equals("Referer", true) || it.equals("Authorization", true) || it.equals("Cookie", true) }) {
                add("接收端可能无法携带自定义请求头，源站可能拒绝访问")
            }
        }
        return CastCompatibilityResult(true, protocol, warnings = warnings)
    }

    private fun mimeCandidates(resource: CastResource, protocol: CastResourceProtocol): List<String> {
        val candidates = linkedSetOf<String>()
        resource.mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') }?.let(candidates::add)
        if (protocol == CastResourceProtocol.Hls) {
            candidates.add("application/vnd.apple.mpegurl")
            candidates.add("application/x-mpegurl")
        } else if (resource.mimeType.isNullOrBlank()) {
            val path = resource.uri.substringBefore('?').substringBefore('#').lowercase()
            when {
                path.endsWith(".mp4") || path.endsWith(".m4v") -> candidates.add("video/mp4")
                path.endsWith(".flv") -> candidates.add("video/x-flv")
                path.endsWith(".mkv") -> candidates.add("video/x-matroska")
                path.endsWith(".webm") -> candidates.add("video/webm")
                path.endsWith(".ts") -> candidates.add("video/mp2t")
            }
        }
        return candidates.toList()
    }

    private fun supportsAnySinkProtocol(protocols: Set<String>, candidates: List<String>): Boolean {
        return protocols.any { raw ->
            val parts = raw.split(':')
            if (parts.size < 3) return@any false
            val transport = parts[0].trim().lowercase()
            val contentType = parts[2].trim().lowercase()
            if (transport != "*" && transport != "http-get") return@any false
            candidates.any { candidate ->
                contentType == "*" || contentType == "*/*" || contentType == candidate ||
                    (contentType.endsWith("/*") && candidate.startsWith(contentType.removeSuffix("*")))
            }
        }
    }
}
