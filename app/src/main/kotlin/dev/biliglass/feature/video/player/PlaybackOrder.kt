package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.PlaybackRepeatMode

/** Preserve existing queue repeat flags while giving every end-of-video choice a single meaning. */
internal enum class PlaybackOrder(
    val label: String, val hint: String, val repeat: PlaybackRepeatMode, val advance: Boolean,
) {
    Pause("播完暂停", "当前视频或分 P 结束后停止", PlaybackRepeatMode.Off, false),
    Sequence("顺序播放", "按列表顺序播放，到最后一集停止", PlaybackRepeatMode.Off, true),
    Single("单集循环", "反复播放当前一集", PlaybackRepeatMode.One, false),
    Repeat("列表循环", "最后一集播完后回到第一集", PlaybackRepeatMode.All, true),
    Continuous("自动连播", "普通视频播完后继续播放相关推荐", PlaybackRepeatMode.Off, true);

    companion object {
        fun resolve(repeat: PlaybackRepeatMode, next: Boolean, related: Boolean): PlaybackOrder = when {
            repeat == PlaybackRepeatMode.One -> Single
            repeat == PlaybackRepeatMode.All -> Repeat
            !next -> Pause
            related -> Continuous
            else -> Sequence
        }
    }
}
