package dev.biliglass.designsystem.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The soft, rounded icon set BiliGlass draws on a 24 unit grid.
 */
object BiliIcons {
    val ArrowBack: ImageVector by lazy {
        stroke("ArrowBack", "M20 12H4M11 4.5L3.5 12 11 19.5")
    }
    val FillBelow: ImageVector by lazy {
        stroke("FillBelow", "M20 4L4 20M4 8V20H16")
    }
    val FillAbove: ImageVector by lazy {
        stroke("FillAbove", "M20 20L4 4M4 16V4H16")
    }
    val PlayArrow: ImageVector by lazy {
        fill("PlayArrow", "M6 4.8Q6 2.8 7.8 3.8L20 11Q21.6 12 20 13L7.8 20.2Q6 21.2 6 19.2Z")
    }
    val MoreVert: ImageVector by lazy {
        fill("MoreVert", "M12 3a2 2 0 1 1 0 4a2 2 0 1 1 0 -4M12 10a2 2 0 1 1 0 4a2 2 0 1 1 0 -4M12 17a2 2 0 1 1 0 4a2 2 0 1 1 0 -4")
    }
    val Search: ImageVector by lazy {
        stroke("Search", "M10.5 3a7.5 7.5 0 1 0 0 15a7.5 7.5 0 1 0 0 -15M16 16L21 21")
    }
    val Refresh: ImageVector by lazy {
        stroke("Refresh", "M20.5 10A8.5 8.5 0 1 0 20 15M20.5 4V10H14.5")
    }
    val Home: ImageVector by lazy {
        stroke("Home", "M8 2.5L11 6M16 2.5L13 6M6 6H18Q22 6 22 10V17Q22 21 18 21H6Q2 21 2 17V10Q2 6 6 6ZM7 13L10 12M17 13L14 12M10 16Q12 18 14 16")
    }
    val Dynamic: ImageVector by lazy {
        stroke("Dynamic", "M13 3A9 9 0 1 0 21 11M16 5.5H21M18.5 3V8M8 10H12M8 14H16")
    }
    val Person: ImageVector by lazy {
        stroke("Person", "M12 2.8a4.4 4.4 0 1 0 0 8.8a4.4 4.4 0 1 0 0 -8.8M4 19Q4 14 12 14Q20 14 20 19Q20 21 18 21H6Q4 21 4 19Z")
    }
    val Settings: ImageVector by lazy {
        stroke("Settings", "M10 2H14L15 4.5L17 5.7L19.6 5.5L21.6 9L20 11V13L21.6 15L19.6 18.5L17 18.3L15 19.5L14 22H10L9 19.5L7 18.3L4.4 18.5L2.4 15L4 13V11L2.4 9L4.4 5.5L7 5.7L9 4.5ZM12 8.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0 -7")
    }
    val Sun: ImageVector by lazy {
        stroke("Sun", "M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0 -10M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6.4 6.4M17.6 17.6L19 19M5 19L6.4 17.6M17.6 6.4L19 5")
    }
    val Moon: ImageVector by lazy {
        stroke("Moon", "M10 3A9 9 0 1 0 21 14A8.5 8.5 0 0 1 10 3ZM17 3V8M14.5 5.5H19.5")
    }
    val Favorite: ImageVector by lazy {
        stroke("Favorite", "M12 7C6 -1  -2 9 6 16L12 21L18 16C26 9 18 -1 12 7Z")
    }
    val FavoriteFill: ImageVector by lazy {
        fill("FavoriteFill", "M12 6C5 -2 -3 9 5.5 16.5L12 22L18.5 16.5C27 9 19 -2 12 6Z")
    }
    val Comment: ImageVector by lazy {
        stroke("Comment", "M6 3.5H18Q22 3.5 22 7.5V14Q22 18 18 18H12L7 21V18H6Q2 18 2 14V7.5Q2 3.5 6 3.5ZM7 9H17M7 13H13")
    }
    val Share: ImageVector by lazy {
        fill("Share", "M13 3.8Q13 2 14.5 3.2L22 10Q23 11 22 12L14.5 18.8Q13 20 13 18.2V15C8 15 5 16.5 2.8 20Q1.5 21.5 1.8 19C2.6 11.5 6.3 7.8 13 7Z")
    }
    val Sort: ImageVector by lazy {
        stroke("Sort", "M3 6H21M3 12H16M3 18H11")
    }
    val Reply: ImageVector by lazy {
        stroke("Reply", "M10 4L2 11L10 18V14Q18 14 21 20Q21 8 10 8Z")
    }
    val UnfoldMore: ImageVector by lazy {
        stroke("UnfoldMore", "M7 9L12 4L17 9M7 15L12 20L17 15")
    }
    val ArrowUp: ImageVector by lazy {
        stroke("ArrowUp", "M12 21V3M4 11L12 3L20 11")
    }
    val Live: ImageVector by lazy {
        stroke("Live", "M6 4H18Q22 4 22 8V15Q22 19 18 19H6Q2 19 2 15V8Q2 4 6 4ZM7 10V13M10.4 8V15M13.6 10V13M17 9V14M9 22H15")
    }
    val Pause: ImageVector by lazy {
        fill("Pause", "M5 4H10V20H5ZM14 4H19V20H14Z")
    }
    val Close: ImageVector by lazy {
        stroke("Close", "M5 5L19 19M19 5L5 19")
    }
    val ChevronRight: ImageVector by lazy {
        stroke("ChevronRight", "M9 5L16 12L9 19")
    }
    val ChevronDown: ImageVector by lazy {
        stroke("ChevronDown", "M5 9L12 16L19 9")
    }
    val ChevronUp: ImageVector by lazy {
        stroke("ChevronUp", "M5 15L12 8L19 15")
    }
    val History: ImageVector by lazy {
        stroke("History", "M3 10A9 9 0 1 1 3.5 15M3 4V10H9M12 7V12L16 14")
    }
    val Bookmark: ImageVector by lazy {
        stroke("Bookmark", "M7 3H17Q19 3 19 5V21L12 17L5 21V5Q5 3 7 3Z")
    }
    val Danmaku: ImageVector by lazy {
        stroke("Danmaku", "M5 4H19Q22 4 22 7V17Q22 20 19 20H5Q2 20 2 17V7Q2 4 5 4ZM6 9H13M17 9H18M6 14H8M12 14H18")
    }
    val Fullscreen: ImageVector by lazy {
        stroke("Fullscreen", "M3 9V4H9M15 4H21V9M21 15V20H15M9 20H3V15")
    }
    val Edit: ImageVector by lazy {
        stroke("Edit", "M4 15L16 3Q17 2 18 3L21 6Q22 7 21 8L9 20L3 21ZM14 5L19 10M14 21H21")
    }
    val Filter: ImageVector by lazy {
        stroke("Filter", "M3 7H6M10 7H21M3 17H14M18 17H21M8 5a2 2 0 1 0 0 4a2 2 0 1 0 0 -4M16 15a2 2 0 1 0 0 4a2 2 0 1 0 0 -4")
    }
    val Check: ImageVector by lazy {
        stroke("Check", "M3.5 12L9.5 18L21 6")
    }
    val GridAll: ImageVector by lazy {
        stroke("GridAll", "M5 3H8Q10 3 10 5V8Q10 10 8 10H5Q3 10 3 8V5Q3 3 5 3ZM16 3H19Q21 3 21 5V8Q21 10 19 10H16Q14 10 14 8V5Q14 3 16 3ZM5 14H8Q10 14 10 16V19Q10 21 8 21H5Q3 21 3 19V16Q3 14 5 14ZM16 14H19Q21 14 21 16V19Q21 21 19 21H16Q14 21 14 19V16Q14 14 16 14Z")
    }
    val Trophy: ImageVector by lazy {
        stroke("Trophy", "M6 3H18V10A6 6 0 0 1 6 10ZM6 5H2Q2 12 6 12M18 5H22Q22 12 18 12M12 16V21M7 21H17")
    }
    val Calendar: ImageVector by lazy {
        stroke("Calendar", "M6 5H18Q21 5 21 8V18Q21 21 18 21H6Q3 21 3 18V8Q3 5 6 5ZM8 3V7M16 3V7M3 10H21M8 15H11")
    }
    val BarChart: ImageVector by lazy {
        stroke("BarChart", "M4 20V12M9.3 20V4M14.7 20V9M20 20V6")
    }
    val Star: ImageVector by lazy {
        fill("Star", "M10.9 3Q12 .8 13.1 3L15.7 8L21.2 8.9Q23.4 9.2 21.8 10.9L17.9 14.9L18.8 20.4Q19.1 22.6 17.1 21.5L12 18.9L6.9 21.5Q4.9 22.6 5.2 20.4L6.1 14.9L2.2 10.9Q.6 9.2 2.8 8.9L8.3 8Z")
    }
    val ThumbUp: ImageVector by lazy {
        fill("ThumbUp", "M2 10Q2 9 3 9H6V21H3Q2 21 2 20ZM7.7 9L11 4Q11.6 3 11.6 1.8C15 .8 16 4 14.3 8H20Q22.7 8 22 11L20 19Q19.5 21 17 21H7.7Z")
    }
    val ThumbDown: ImageVector by lazy {
        fill("ThumbDown", "M2 14Q2 15 3 15H6V3H3Q2 3 2 4ZM7.7 15L11 20Q11.6 21 11.6 22.2C15 23.2 16 20 14.3 16H20Q22.7 16 22 13L20 5Q19.5 3 17 3H7.7Z")
    }
    val Coin: ImageVector by lazy {
        stroke("Coin", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0 -20M7.5 7.5H16.5M12 7.5V18M7.8 15.6V11H16.2V15.6")
    }
    val More: ImageVector by lazy {
        fill("More", "M3 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M17 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0")
    }
    val Download: ImageVector by lazy {
        stroke("Download", "M12 3V15M7 10L12 15L17 10M3 15V20H21V15")
    }
    val Eye: ImageVector by lazy {
        stroke("Eye", "M2 12Q12 -3 22 12Q12 27 2 12ZM12 9a3 3 0 1 0 0 6a3 3 0 1 0 0 -6")
    }
    val Spark: ImageVector by lazy {
        stroke("Spark", "M10 3Q11 12 19 13Q11 14 10 22Q9 14 2 13Q9 12 10 3ZM19 2V8M16 5H22")
    }
    val List: ImageVector by lazy {
        stroke("List", "M4 6H5M4 12H5M4 18H5M9 6H21M9 12H21M9 18H21")
    }
    val Collapse: ImageVector by lazy {
        stroke("Collapse", "M3 9H9V3M15 3V9H21M21 15H15V21M9 21V15H3")
    }
    val Volume: ImageVector by lazy {
        stroke("Volume", "M3 9H7L12 4V20L7 15H3ZM16 9Q19 12 16 15M19 6Q25 12 19 18")
    }
    val VolumeOff: ImageVector by lazy {
        stroke("VolumeOff", "M3 9H7L12 4V20L7 15H3ZM16 9L22 15M16 15L22 9")
    }
    val Lock: ImageVector by lazy {
        stroke("Lock", "M6 10H18Q20 10 20 12V19Q20 21 18 21H6Q4 21 4 19V12Q4 10 6 10ZM7 10V7A5 5 0 0 1 17 7V10M12 14V17")
    }
    val Unlock: ImageVector by lazy {
        stroke("Unlock", "M6 10H18Q20 10 20 12V19Q20 21 18 21H6Q4 21 4 19V12Q4 10 6 10ZM7 10V7A5 5 0 0 1 17 7M12 14V17")
    }
    val DanmakuOff: ImageVector by lazy {
        stroke("DanmakuOff", "M3 3L21 21M8 4H19Q22 4 22 7V17M16 20H5Q2 20 2 17V7M6 14H9M15 9H18")
    }
    val Aspect: ImageVector by lazy {
        stroke("Aspect", "M5 4H19Q22 4 22 7V17Q22 20 19 20H5Q2 20 2 17V7Q2 4 5 4ZM6 11V8H10M14 16H18V13")
    }
    val PictureInPicture: ImageVector by lazy {
        stroke("PictureInPicture", "M22 9V6Q22 4 20 4H4Q2 4 2 6V18Q2 20 4 20H8M12 12H22V20H12ZM6 8L9 11")
    }
    val Send: ImageVector by lazy {
        stroke("Send", "M2 11L22 3L15 22L11 14ZM11 14L22 3")
    }
    val Emoji: ImageVector by lazy {
        stroke("Emoji", "M12 2.5a9.5 9.5 0 1 0 0 19a9.5 9.5 0 1 0 0 -19M8.5 9V10M15.5 9V10M8.5 14Q12 19 15.5 14")
    }
    val Timer: ImageVector by lazy {
        stroke("Timer", "M12 5.5a8 8 0 1 0 0 16a8 8 0 1 0 0 -16M9 2H15M12 2V5M12 13.5L15 10M18 7L20 5")
    }
    val Info: ImageVector by lazy {
        stroke("Info", "M12 2.5a9.5 9.5 0 1 0 0 19a9.5 9.5 0 1 0 0 -19M12 7V7.5M11 11H12V17H13")
    }
    val Cast: ImageVector by lazy {
        stroke("Cast", "M2 8V6Q2 4 4 4H20Q22 4 22 6V18Q22 20 20 20H14M2 11A9 9 0 0 1 11 20M2 15A5 5 0 0 1 7 20M2 19L3 20")
    }
    val AudioTrack: ImageVector by lazy {
        stroke("AudioTrack", "M9 17A3 3 0 1 1 6 14H9V6L20 3V14A3 3 0 1 1 17 11H20")
    }
    val TextStyle: ImageVector by lazy {
        stroke("TextStyle", "M4 8V5H20V8M12 5V20M8 20H16")
    }
    val Camera: ImageVector by lazy {
        stroke("Camera", "M4 7H7L9 4H15L17 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18V9Q2 7 4 7ZM12 9.5a4 4 0 1 0 0 8a4 4 0 1 0 0 -8")
    }
    val Gif: ImageVector by lazy {
        stroke("Gif", "M8 8H5Q3 8 3 10V14Q3 16 5 16H8V12H6M12 8V16M16 16V8H21M16 12H20")
    }
    val Equalizer: ImageVector by lazy {
        stroke("Equalizer", "M4 10V14M8 6V18M12 3V21M16 8V16M20 10V14")
    }
    val Repeat: ImageVector by lazy {
        stroke("Repeat", "M3 11V9Q3 6 6 6H20L17 3M20 6L17 9M21 13V15Q21 18 18 18H4L7 21M4 18L7 15")
    }
    val Headphones: ImageVector by lazy {
        stroke("Headphones", "M3 15V12A9 9 0 0 1 21 12V15M3 13H7V20H5Q3 20 3 18ZM21 13H17V20H19Q21 20 21 18Z")
    }
    val Stop: ImageVector by lazy {
        fill("Stop", "M6 4H18Q20 4 20 6V18Q20 20 18 20H6Q4 20 4 18V6Q4 4 6 4Z")
    }
    val Speed: ImageVector by lazy {
        stroke("Speed", "M4 19A10 10 0 1 1 20 19H4ZM12 15L17 9M6 13H7M9 8L9.5 9M14 7L13.5 8")
    }
    val Quality: ImageVector by lazy {
        stroke("Quality", "M2 8V16M8 8V16M2 12H8M13 8H16Q21 8 21 12Q21 16 16 16H13Z")
    }
    val Film: ImageVector by lazy {
        stroke("Film", "M3 4H21V20H3ZM7 4V20M17 4V20M3 9H7M3 15H7M17 9H21M17 15H21")
    }
    val Subtitles: ImageVector by lazy {
        stroke("Subtitles", "M4 4H20Q22 4 22 6V18Q22 20 20 20H4Q2 20 2 18V6Q2 4 4 4ZM6 11H9M13 11H18M6 15H18")
    }
    val Follow: ImageVector by lazy {
        stroke("Follow", "M10 3a4 4 0 1 0 0 8a4 4 0 1 0 0 -8M2 20Q2 14 10 14Q14 14 16 17M19 5V11M16 8H22")
    }
    val Triple: ImageVector by lazy {
        stroke("Triple", "M3 6H11M3 12H9M3 18H11M16 6L17.5 10.5L22 12L17.5 13.5L16 18L14.5 13.5L10 12L14.5 10.5Z")
    }
    val Translate: ImageVector by lazy {
        stroke("Translate", "M2 6H14M8 3V6M5 9Q7 14 12 16M12 6Q11 14 3 17M12 21L17 10L22 21M14 17H20")
    }
    val Image: ImageVector by lazy {
        stroke("Image", "M6 3H18Q21 3 21 6V18Q21 21 18 21H6Q3 21 3 18V6Q3 3 6 3ZM3 17L9 11L14 16L17 13L21 17M15 7a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0 -3")
    }
    val Report: ImageVector by lazy {
        stroke("Report", "M5 22V4Q9 2 13 4Q17 6 21 4V14Q17 16 13 14Q9 12 5 14")
    }
    val Pin: ImageVector by lazy {
        stroke("Pin", "M7 3H17L16 10L20 14V15H4V14L8 10ZM12 15V22")
    }
    val Delete: ImageVector by lazy {
        stroke("Delete", "M3 6H21M9 6V3H15V6M5 6L6 19Q6 21 8 21H16Q18 21 18 19L19 6M10 10V17M14 10V17")
    }
}

private fun parser(path: String) = PathParser().parsePathString(path).toNodes()

private fun fill(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(parser(path), fill = SolidColor(Color.Black))
    }.build()

private fun stroke(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = parser(path),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
