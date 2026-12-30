package dev.biliglass.feature.live

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.BiliIcons

/** Rounded player chrome icons shared by live rooms. */
internal object LivePlayerIcons {
    val Play: ImageVector by lazy { BiliIcons.PlayArrow }
    val Pause: ImageVector by lazy { BiliIcons.Pause }
    val Volume: ImageVector by lazy {
        stroke(
            "LiveVolume",
            "M4.2,9.6 L7.6,9.6 Q8,9.6 8.3,9.2 L11.2,6.5 Q12.2,5.6 12.2,7 L12.2,17 Q12.2,18.4 11.2,17.5 " +
                "L8.3,14.8 Q8,14.4 7.6,14.4 L4.2,14.4 Q3.5,14.4 3.5,13.7 L3.5,10.3 Q3.5,9.6 4.2,9.6 Z " +
                "M15.2,9.2 Q17.3,12 15.2,14.8 M18,6.8 Q21.2,12 18,17.2",
        )
    }
    val VolumeOff: ImageVector by lazy {
        stroke(
            "LiveVolumeOff",
            "M4.2,9.6 L7.6,9.6 Q8,9.6 8.3,9.2 L11.2,6.5 Q12.2,5.6 12.2,7 L12.2,17 Q12.2,18.4 11.2,17.5 " +
                "L8.3,14.8 Q8,14.4 7.6,14.4 L4.2,14.4 Q3.5,14.4 3.5,13.7 L3.5,10.3 Q3.5,9.6 4.2,9.6 Z " +
                "M15.4,9.5 Q17.6,11.2 19.8,14.5 M19.8,9.5 Q17.6,11.2 15.4,14.5",
        )
    }
    val Brightness: ImageVector by lazy { BiliIcons.Sun }
    val Lock: ImageVector by lazy {
        stroke(
            "LiveLock",
            "M7.2,10 L16.8,10 Q18,10 18,11.2 L18,18.8 Q18,20 16.8,20 L7.2,20 Q6,20 6,18.8 L6,11.2 Q6,10 7.2,10 Z " +
                "M8.7,10 L8.7,7.7 A3.3,3.3 0,0 1,15.3,7.7 L15.3,10 M12,14 L12,16.2",
        )
    }
    val Unlock: ImageVector by lazy {
        stroke(
            "LiveUnlock",
            "M7.2,10 L16.8,10 Q18,10 18,11.2 L18,18.8 Q18,20 16.8,20 L7.2,20 Q6,20 6,18.8 L6,11.2 Q6,10 7.2,10 Z " +
                "M8.7,10 L8.7,7.5 A3.4,3.4 0,0 1,15.3,6.6 M12,14 L12,16.2",
        )
    }
    val Danmaku: ImageVector by lazy { BiliIcons.Danmaku }
    val DanmakuOff: ImageVector by lazy {
        stroke(
            "LiveDanmakuOff",
            "M6,5.8 L18,5.8 Q20,5.8 20,7.8 L20,16.2 Q20,18.2 18,18.2 L10.5,18.2 L7.4,20.6 " +
                "Q6.5,21.2 6.5,20 L6.5,18.2 L6,18.2 Q4,18.2 4,16.2 L4,7.8 Q4,5.8 6,5.8 Z " +
                "M5.8,5.2 Q11.3,11.8 18.3,19.4",
        )
    }
    val Fullscreen: ImageVector by lazy { BiliIcons.Fullscreen }
    val FullscreenExit: ImageVector by lazy {
        stroke(
            "LiveFullscreenExit",
            "M9.2,4.6 L9.2,8.4 Q9.2,9.2 8.4,9.2 L4.6,9.2 M14.8,4.6 L14.8,8.4 Q14.8,9.2 15.6,9.2 L19.4,9.2 " +
                "M19.4,14.8 L15.6,14.8 Q14.8,14.8 14.8,15.6 L14.8,19.4 " +
                "M8.4,14.8 L4.6,14.8 M9.2,15.6 L9.2,19.4",
        )
    }
    val Aspect: ImageVector by lazy {
        stroke(
            "LiveAspect",
            "M6.2,4.8 L17.8,4.8 Q20,4.8 20,7 L20,17 Q20,19.2 17.8,19.2 L6.2,19.2 Q4,19.2 4,17 L4,7 Q4,4.8 6.2,4.8 Z " +
                "M9.2,8.5 L14.8,8.5 Q15.5,8.5 15.5,9.2 L15.5,14.8 Q15.5,15.5 14.8,15.5 L9.2,15.5 " +
                "Q8.5,15.5 8.5,14.8 L8.5,9.2 Q8.5,8.5 9.2,8.5 Z",
        )
    }
    val AudioOnly: ImageVector by lazy {
        stroke(
            "LiveAudioOnly",
            "M5.2,14.1 L5.2,12 A6.8,6.8 0,0 1,18.8,12 L18.8,14.1 " +
                "M5.2,13.5 L8.2,13.5 Q9,13.5 9,14.3 L9,18.3 Q9,19.1 8.2,19.1 L6.1,19.1 Q5.2,19.1 5.2,18.3 Z " +
                "M18.8,13.5 L15.8,13.5 Q15,13.5 15,14.3 L15,18.3 Q15,19.1 15.8,19.1 L17.9,19.1 Q18.8,19.1 18.8,18.3 Z",
        )
    }
    val PictureInPicture: ImageVector by lazy {
        stroke(
            "LivePictureInPicture",
            "M6,5.2 L18,5.2 Q20,5.2 20,7.2 L20,16.8 Q20,18.8 18,18.8 L6,18.8 Q4,18.8 4,16.8 L4,7.2 Q4,5.2 6,5.2 Z " +
                "M12.4,11 L17,11 Q18,11 18,12 L18,15.3 Q18,16.3 17,16.3 L12.4,16.3 Q11.4,16.3 11.4,15.3 L11.4,12 Q11.4,11 12.4,11 Z",
        )
    }
    val Send: ImageVector by lazy {
        stroke(
            "LiveSend",
            "M19.9,4.5 C20.6,4.2 21.3,4.9 21,5.6 L15,20 C14.6,20.8 13.5,20.6 13.3,19.7 " +
                "L11.7,13.3 L5.1,11.7 C4.2,11.5 4.1,10.4 4.9,10 Z M11.7,13.3 L20.9,4.6",
        )
    }
    val Emoji: ImageVector by lazy {
        stroke(
            "LiveEmoji",
            "M12,4.2 A7.8,7.8 0,1 0 12,19.8 A7.8,7.8 0,1 0 12,4.2 " +
                "M8.7,9.6 L8.7,10.6 M15.3,9.6 L15.3,10.6 M8.2,13.8 Q12,17.2 15.8,13.8",
        )
    }
    val Timer: ImageVector by lazy {
        stroke(
            "LiveTimer",
            "M12,5.2 A7.4,7.4 0,1 0 12,20 A7.4,7.4 0,1 0 12,5.2 " +
                "M9.5,3.3 L14.5,3.3 M12,9 L12,12.9 Q12,13.5 12.5,13.8 L15,15.1",
        )
    }
    val Info: ImageVector by lazy {
        stroke(
            "LiveInfo",
            "M12,4.2 A7.8,7.8 0,1 0 12,19.8 A7.8,7.8 0,1 0 12,4.2 " +
                "M12,10.8 L12,15.6 M12,7.8 L12,8.4",
        )
    }
    val ChevronRight: ImageVector by lazy { BiliIcons.ChevronRight }
    val Check: ImageVector by lazy { BiliIcons.Check }
}

private fun liveParser(path: String) = PathParser().parsePathString(path).toNodes()

private fun liveStroke(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = liveParser(path),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

private fun stroke(name: String, path: String): ImageVector = liveStroke(name, path)
