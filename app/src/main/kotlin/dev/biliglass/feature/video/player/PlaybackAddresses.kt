package dev.biliglass.feature.video.player

import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun Playable.replaceAddresses(changes: Map<MediaTrack, String>): Playable? {
    if (localManifestId != null || manifestUrl != null || changes.isEmpty()) return null
    val replacements = changes.mapValues { (track, input) ->
        if (track !in tracks) return null
        val address = input.trim()
        val url = address.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
        // A different representation may have incompatible byte offsets. Only edit the CDN for this resource.
        if (track.urls.none { it.toHttpUrlOrNull()?.encodedPath == url.encodedPath }) return null
        track.copy(urls = (listOf(address) + track.urls).distinct())
    }
    return copy(
        tracks = tracks.map { replacements[it] ?: it },
        headers = headers.filterKeys { it.lowercase() in setOf("user-agent", "referer", "origin", "accept") },
    )
}

@Composable
internal fun PlaybackAddresses(state: VideoDetailUiState, vm: VideoDetailViewModel, close: () -> Unit) {
    val media = state.currentPlayable ?: return
    if (media.localManifestId != null || media.manifestUrl != null) return
    val snapshot = state.playback
    val tracks = remember(media, snapshot.videoTrackId, snapshot.audioTrackId) {
        listOfNotNull(
            media.videoTracks.firstOrNull { it.stableId == snapshot.videoTrackId } ?: media.videoTracks.singleOrNull(),
            media.audioTracks.firstOrNull { it.stableId == snapshot.audioTrackId } ?: media.audioTracks.singleOrNull(),
        ).filter { !it.primaryUrl.isNullOrBlank() }
    }
    if (tracks.isEmpty()) return
    var editing by remember(media) { mutableStateOf(false) }
    PlayerPanelActionRow("播放地址", { editing = true }, enabled = !state.loadingPlayback,
        description = "查看音视频地址或切换备用线路")
    if (!editing) return
    val inputs = remember(media, tracks) { mutableStateMapOf<MediaTrack, String>() }
    val changes = inputs.filter { (track, value) -> value.trim() != track.primaryUrl }
    val updated = remember(media, changes) { media.replaceAddresses(changes) }
    val colors = playerPanelPalette()
    PlayerSettingsDialog("播放地址", { editing = false }, subtitle = "仅本次播放生效。地址可能包含临时凭证，请勿分享。",
        actions = {
            PlayerPanelTextButton("取消", { editing = false })
            PlayerPanelTextButton("应用", {
                if (updated != null && vm.switchPlaybackSource(media, updated)) {
                    editing = false
                    close()
                }
            }, enabled = updated != null && !state.loadingPlayback)
        }) {
        tracks.forEach { track ->
            val label = if (track.kind == TrackKind.Video) "视频" else "音频"
            val value = inputs[track] ?: track.primaryUrl.orEmpty()
            Text(label, color = colors.ink, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            PlayerPanelTextField(value, { inputs[track] = it }, "HTTPS 地址", contentDescription = label + "地址")
            track.urls.forEachIndexed { index, address ->
                val host = address.toHttpUrlOrNull()?.host ?: return@forEachIndexed
                PlayerPanelOptionRow(if (index == 0) "当前线路" else "备用线路 $index",
                    value == address, { inputs[track] = address }, description = host)
            }
            Spacer(Modifier.height(12.dp))
        }
        if (changes.isNotEmpty() && updated == null) {
            Text("请输入同一媒体路径的 HTTPS 地址，不能包含用户名、密码或片段。", color = colors.accent)
        }
    }
}
