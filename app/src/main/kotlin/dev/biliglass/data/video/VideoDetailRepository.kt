package dev.biliglass.data.video

import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole

class VideoDetailRepository(
    private val api: ApiClient,
) {
    suspend fun load(
        bvid: String?,
        aid: Long?,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<VideoDetailDto> {
        val query = buildMap {
            if (!bvid.isNullOrBlank()) put("bvid", bvid.trim())
            if (bvid.isNullOrBlank() && aid != null && aid > 0L) put("aid", aid.toString())
        }
        if (query.isEmpty()) {
            return contractFailure("缺少视频标识", "missing-video-id")
        }
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/view",
            query = query,
            queryKey = "video-detail",
        ).mapContract(BiliContractMappers::parseVideoDetail)
    }
}
