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
        stroke("ArrowBack", "M14.7,5.5 L8.1,12.1 L14.7,18.7")
    }
    val FillBelow: ImageVector by lazy {
        stroke(
            "FillBelow",
            "M18.2,5.8 L6.4,17.6 M6.2,9 L6.2,17.5 C6.2,18.2 6.7,18.7 7.4,18.7 L15.8,18.7",
        )
    }
    val FillAbove: ImageVector by lazy {
        stroke("FillAbove", "M18.2,18.2 L6.4,6.4 M6.2,15 L6.2,6.5 C6.2,5.8 6.7,5.3 7.4,5.3 L15.8,5.3")
    }
    val PlayArrow: ImageVector by lazy {
        fill(
            "PlayArrow",
            "M8.3,5.8 C8.3,4.9 9.2,4.3 10,4.8 L18.4,10.6 C19.4,11.2 19.4,12.8 18.4,13.4 L10,19.2 " +
            "C9.2,19.7 8.3,19.1 8.3,18.2 Z",
        )
    }
    val MoreVert: ImageVector by lazy {
        fill(
            "MoreVert",
            "M12,5.35 m-1.65,0 a1.65,1.65 0,1 1,3.3 0 a1.65,1.65 0,1 1,-3.3 0 M12,12 m-1.65,0 " +
            "a1.65,1.65 0,1 1,3.3 0 a1.65,1.65 0,1 1,-3.3 0 M12,18.65 m-1.65,0 a1.65,1.65 0,1 " +
            "1,3.3 0 a1.65,1.65 0,1 1,-3.3 0",
        )
    }
    val Search: ImageVector by lazy {
        stroke(
            "Search",
            "M10.5,4.5 a6,6 0,1 0,0 12 a6,6 0,1 0,0 -12 M15.1,15.1 L19.4,19.4 M8,8.8 C8.4,7.8 " +
            "9.2,7 10.2,6.6",
        )
    }
    val Refresh: ImageVector by lazy {
        stroke(
            "Refresh",
            "M19.2,9.2 C18.6,6.3 15.8,4.1 12.4,4.2 C8,4.3 4.5,7.8 4.5,12.1 C4.5,16.4 8,19.8 " +
            "12.3,19.8 C15.7,19.8 18.5,17.6 19.3,14.5 M19.2,9.2 L19.2,4.6 M19.2,9.2 L14.6,9.2",
        )
    }
    val Home: ImageVector by lazy {
        stroke(
            "Home",
            "M4.2,10.9 C3.8,10.6 3.9,10 4.4,9.6 L10.6,4.4 C11.4,3.7 12.6,3.7 13.4,4.4 L19.6,9.6 " +
            "C20.1,10 20.2,10.6 19.8,10.9 M6.3,9.4 L6.3,17.9 C6.3,19.1 7.3,20.1 8.5,20.1 " +
            "L15.5,20.1 C16.7,20.1 17.7,19.1 17.7,17.9 L17.7,9.4 M10.2,20 L10.2,15.7 C10.2,14.8 " +
            "11,14 11.9,14 C12.8,14 13.6,14.8 13.6,15.7 L13.6,20",
        )
    }
    val Dynamic: ImageVector by lazy {
        stroke(
            "Dynamic",
            "M12.2,4.2 C7.5,4.2 3.8,7.7 3.8,12.1 C3.8,16.6 7.5,20.2 12.2,20.2 C16.7,20.2 20.3,16.6 " +
            "20.3,12.1 C20.3,10.2 19.6,8.3 18.7,6.8 M18.9,4.4 L18.7,8.8 L14.3,8.5 M12.2,4.2 " +
            "C15.1,4.5 16.1,7.7 13,11.2 M12,10.5 a1.55,1.55 0,1 0,0 3.1 a1.55,1.55 0,1 0,0 -3.1",
        )
    }
    val Person: ImageVector by lazy {
        stroke(
            "Person",
            "M12,8.2 a3.5,3.5 0,1 1,0 7 a3.5,3.5 0,1 1,0 -7 M5,19.4 C5.4,16.2 8.1,14.3 12,14.3 " +
            "C15.9,14.3 18.6,16.2 19,19.4 M10.5,14.6 Q12,15.9 13.5,14.6",
        )
    }
    val Settings: ImageVector by lazy {
        stroke(
            "Settings",
            "M20,12 Q20,13.2 18.8,13.6 Q17.7,14.1 17.1,15.1 Q16.6,16.2 16.2,17.1 Q15.6,18.2 " +
            "14.5,18.2 Q13.4,18.2 12.8,19.1 Q12.4,20 12,20 Q11.6,20 11.2,19.1 Q10.6,18.2 9.5,18.2 " +
            "Q8.4,18.2 7.8,17.1 Q7.4,16.2 6.9,15.1 Q6.3,14.1 5.2,13.6 Q4,13.2 4,12 Q4,10.8 " +
            "5.2,10.4 Q6.3,9.9 6.9,8.9 Q7.4,7.8 7.8,6.9 Q8.4,5.8 9.5,5.8 Q10.6,5.8 11.2,4.9 " +
            "Q11.6,4 12,4 Q12.4,4 12.8,4.9 Q13.4,5.8 14.5,5.8 Q15.6,5.8 16.2,6.9 Q16.6,7.8 " +
            "17.1,8.9 Q17.7,9.9 18.8,10.4 Q20,10.8 20,12 Z M12,8.6 a3.4,3.4 0,1 0,0 6.8 a3.4,3.4 " +
            "0,1 0,0 -6.8",
        )
    }
    val Sun: ImageVector by lazy {
        stroke(
            "Sun",
            "M12,7.4 a4.6,4.6 0,1 0,0 9.2 a4.6,4.6 0,1 0,0 -9.2 M12,3.1 L12,4.5 M12,19.5 L12,20.9 " +
            "M3.1,12 L4.5,12 M19.5,12 L20.9,12 M5.7,5.7 L6.7,6.7 M17.3,17.3 L18.3,18.3 M18.3,5.7 " +
            "L17.3,6.7 M6.7,17.3 L5.7,18.3",
        )
    }
    val Moon: ImageVector by lazy {
        stroke(
            "Moon",
            "M19.1,14.1 C17.9,17.8 14.2,20 10.3,19.3 C6.8,18.7 4.1,15.9 3.7,12.4 C3.3,9.2 4.9,6.1 " +
            "7.7,4.6 C8.3,4.2 9,4.6 9,5.3 C8.7,7.6 9.6,9.8 11.4,11.4 C13.2,13 15.6,13.7 18,13.2 " +
            "C18.6,13.1 19.2,13.5 19.1,14.1 Z",
        )
    }
    val Favorite: ImageVector by lazy {
        stroke(
            "Favorite",
            "M12,19.4 C10.4,18.3 5.1,14.5 4.8,10.2 C4.6,7.6 6.4,5.4 8.9,5.4 C10.4,5.4 11.5,6.2 " +
            "12,7.4 C12.5,6.2 13.6,5.4 15.1,5.4 C17.6,5.4 19.4,7.6 19.2,10.2 C18.9,14.5 13.6,18.3 " +
            "12,19.4 Z",
        )
    }
    val FavoriteFill: ImageVector by lazy {
        fill(
            "FavoriteFill",
            "M12,19.4 C10.4,18.3 5.1,14.5 4.8,10.2 C4.6,7.6 6.4,5.4 8.9,5.4 C10.4,5.4 11.5,6.2 " +
            "12,7.4 C12.5,6.2 13.6,5.4 15.1,5.4 C17.6,5.4 19.4,7.6 19.2,10.2 C18.9,14.5 13.6,18.3 " +
            "12,19.4 Z",
        )
    }
    val Comment: ImageVector by lazy {
        stroke(
            "Comment",
            "M7,5.5 L17,5.5 C18.8,5.5 20.2,6.9 20.2,8.7 L20.2,13.7 C20.2,15.5 18.8,16.9 17,16.9 " +
            "L10.4,16.9 L7.4,19.3 C6.8,19.8 5.9,19.4 5.9,18.6 L5.9,16.6 C4.8,16 4,14.9 4,13.7 " +
            "L4,8.7 C4,6.9 5.2,5.5 7,5.5 Z M8.8,10.6 Q12,12.7 15.2,10.6",
        )
    }
    val Share: ImageVector by lazy {
        stroke(
            "Share",
            "M12,14.5 L12,4.5 M8.1,7.8 L12,4 L15.9,7.8 M5.2,13 L5.2,17.3 C5.2,18.9 6.5,20.1 " +
            "8.1,20.1 L15.9,20.1 C17.5,20.1 18.8,18.9 18.8,17.3 L18.8,13",
        )
    }
    val Sort: ImageVector by lazy {
        stroke("Sort", "M6,7 L18,7 M6,12 L14.8,12 M6,17 L10.5,17")
    }
    val Reply: ImageVector by lazy {
        stroke(
            "Reply",
            "M8.8,14.2 L4,9.5 C3.8,9.3 3.8,9.1 4,8.9 L8.8,4.2 M4.3,9.4 L14,9.4 C17.8,9.4 20.2,11.8 " +
            "20.2,15.4 L20.2,19.3",
        )
    }
    val UnfoldMore: ImageVector by lazy {
        stroke(
            "UnfoldMore",
            "M7.7,9.3 L11.7,5.4 C11.8,5.3 12.2,5.3 12.3,5.4 L16.3,9.3 M7.7,14.7 L11.7,18.6 " +
            "C11.8,18.7 12.2,18.7 12.3,18.6 L16.3,14.7",
        )
    }
    val ArrowUp: ImageVector by lazy {
        stroke("ArrowUp", "M6.7,10.7 L12,5.4 C12.2,5.2 12.6,5.2 12.8,5.4 L18.1,10.7 M12,5.4 L12,19.2")
    }
    val Live: ImageVector by lazy {
        stroke(
            "Live",
            "M8.7,4.2 C8.9,4.8 9.4,5.4 10.1,6.1 M15.3,4.2 C15.1,4.8 14.6,5.4 13.9,6.1 M6,7.2 " +
            "L18,7.2 C19.6,7.2 20.5,8.2 20.5,9.7 L20.5,16.5 C20.5,18.2 19.5,19.3 17.8,19.3 " +
            "L6.2,19.3 C4.5,19.3 3.5,18.2 3.5,16.5 L3.5,9.7 C3.5,8.2 4.4,7.2 6,7.2 Z M9.2,11.6 " +
            "L9.2,14.2 M14.8,11.6 L14.8,14.2",
        )
    }
    val Pause: ImageVector by lazy {
        fill(
            "Pause",
            "M8.25,4.9 C9.22,4.9 10,5.68 10,6.65 L10,17.35 C10,18.32 9.22,19.1 8.25,19.1 " +
            "C7.28,19.1 6.5,18.32 6.5,17.35 L6.5,6.65 C6.5,5.68 7.28,4.9 8.25,4.9 Z M15.75,4.9 " +
            "C16.72,4.9 17.5,5.68 17.5,6.65 L17.5,17.35 C17.5,18.32 16.72,19.1 15.75,19.1 " +
            "C14.78,19.1 14,18.32 14,17.35 L14,6.65 C14,5.68 14.78,4.9 15.75,4.9 Z",
        )
    }
    val Close: ImageVector by lazy {
        stroke("Close", "M6.3,6.3 L17.7,17.7 M17.7,6.3 L6.3,17.7")
    }
    val ChevronRight: ImageVector by lazy {
        stroke("ChevronRight", "M9.5,5.7 L15.7,11.7 C15.9,11.9 15.9,12.1 15.7,12.3 L9.5,18.3")
    }
    val ChevronDown: ImageVector by lazy {
        stroke("ChevronDown", "M6,9.3 L11.7,15 C11.8,15.1 12.2,15.1 12.3,15 L18,9.3")
    }
    val ChevronUp: ImageVector by lazy {
        stroke("ChevronUp", "M6,14.7 L11.7,9 C11.8,8.9 12.2,8.9 12.3,9 L18,14.7")
    }
    val History: ImageVector by lazy {
        stroke(
            "History",
            "M5.2,8.4 C6.5,5.9 9.1,4.2 12.1,4.2 C16.4,4.2 19.9,7.7 19.9,12 C19.9,16.3 16.4,19.8 " +
            "12.1,19.8 C7.8,19.8 4.3,16.3 4.3,12 C4.3,10.7 4.6,9.5 5.2,8.4 M5.2,4.7 L5.2,8.4 " +
            "L8.9,8.4 M12.1,8.2 L12.1,12.2 L15.1,14.1",
        )
    }
    val Bookmark: ImageVector by lazy {
        stroke(
            "Bookmark",
            "M7.6,4.6 L16.4,4.6 C17.8,4.6 18.8,5.6 18.8,7 L18.8,18 C18.8,19.3 17.4,20 16.3,19.3 " +
            "L12.5,16.7 C12.2,16.5 11.8,16.5 11.5,16.7 L7.7,19.3 C6.6,20 5.2,19.3 5.2,18 L5.2,7 " +
            "C5.2,5.6 6.2,4.6 7.6,4.6 Z",
        )
    }
    val Danmaku: ImageVector by lazy {
        stroke(
            "Danmaku",
            "M5.5,5.6 L18.5,5.6 C19.7,5.6 20.5,6.4 20.5,7.6 L20.5,16.4 C20.5,17.6 19.7,18.4 " +
            "18.5,18.4 L5.5,18.4 C4.3,18.4 3.5,17.6 3.5,16.4 L3.5,7.6 C3.5,6.4 4.3,5.6 5.5,5.6 Z " +
            "M7.6,9.9 L16.4,9.9 M7.6,14.1 L13.4,14.1 M17.2,13.2 a0.7,0.7 0,1 0,0 1.4 a0.7,0.7 0,1 " +
            "0,0 -1.4",
        )
    }
    val Fullscreen: ImageVector by lazy {
        stroke(
            "Fullscreen",
            "M4,9 L4,6.2 C4,5.1 4.9,4.2 6,4.2 L8.8,4.2 M15.2,4.2 L18,4.2 C19.1,4.2 20,5.1 20,6.2 " +
            "L20,9 M20,15 L20,17.8 C20,18.9 19.1,19.8 18,19.8 L15.2,19.8 M8.8,19.8 L6,19.8 " +
            "C4.9,19.8 4,18.9 4,17.8 L4,15",
        )
    }
    val Edit: ImageVector by lazy {
        stroke(
            "Edit",
            "M11.5,5.6 L6.5,5.6 C5.2,5.6 4.2,6.6 4.2,7.9 L4.2,17.5 C4.2,18.8 5.2,19.8 6.5,19.8 " +
            "L16.1,19.8 C17.4,19.8 18.4,18.8 18.4,17.5 L18.4,12.3 M16.1,4.2 L18.3,6.6 L10.3,16.1 " +
            "L6.9,17.7 L8.1,13.7 Z M15.4,4.9 L17.6,7.1 M8.4,14 L10.1,15.9",
        )
    }
    val Filter: ImageVector by lazy {
        stroke(
            "Filter",
            "M4.4,8 L7.9,8 M12.5,8 L19.6,8 M10.2,5.85 a2.15,2.15 0,1 0,0 4.3 a2.15,2.15 0,1 0,0 " +
            "-4.3 M4.4,16 L12.7,16 M17.3,16 L19.6,16 M15,13.85 a2.15,2.15 0,1 0,0 4.3 a2.15,2.15 " +
            "0,1 0,0 -4.3",
        )
    }
    val Check: ImageVector by lazy {
        stroke("Check", "M5,12.1 L9.4,16.5 L19,6.9")
    }
    val GridAll: ImageVector by lazy {
        stroke(
            "GridAll",
            "M6,4 L8.8,4 C9.9,4 10.8,4.9 10.8,6 L10.8,8.8 C10.8,9.9 9.9,10.8 8.8,10.8 L6,10.8 " +
            "C4.9,10.8 4,9.9 4,8.8 L4,6 C4,4.9 4.9,4 6,4 Z M15.2,4 L18,4 C19.1,4 20,4.9 20,6 " +
            "L20,8.8 C20,9.9 19.1,10.8 18,10.8 L15.2,10.8 C14.1,10.8 13.2,9.9 13.2,8.8 L13.2,6 " +
            "C13.2,4.9 14.1,4 15.2,4 Z M6,13.2 L8.8,13.2 C9.9,13.2 10.8,14.1 10.8,15.2 L10.8,18 " +
            "C10.8,19.1 9.9,20 8.8,20 L6,20 C4.9,20 4,19.1 4,18 L4,15.2 C4,14.1 4.9,13.2 6,13.2 Z " +
            "M15.2,13.2 L18,13.2 C19.1,13.2 20,14.1 20,15.2 L20,18 C20,19.1 19.1,20 18,20 L15.2,20 " +
            "C14.1,20 13.2,19.1 13.2,18 L13.2,15.2 C13.2,14.1 14.1,13.2 15.2,13.2 Z",
        )
    }
    val Trophy: ImageVector by lazy {
        stroke(
            "Trophy",
            "M8,4.8 L16,4.8 C16.6,4.8 17,5.2 17,5.8 L16.8,9.7 C16.6,12.1 14.6,14 12,14 C9.4,14 " +
            "7.4,12.1 7.2,9.7 L7,5.8 C7,5.2 7.4,4.8 8,4.8 Z M7.2,6.5 L5.5,6.5 C4.6,6.5 4,7.1 4.1,8 " +
            "C4.3,10.2 6,11.5 7.6,11.5 M16.8,6.5 L18.5,6.5 C19.4,6.5 20,7.1 19.9,8 C19.7,10.2 " +
            "18,11.5 16.4,11.5 M12,14 L12,18.5 M8.6,19 L15.4,19",
        )
    }
    val Calendar: ImageVector by lazy {
        stroke(
            "Calendar",
            "M6.2,6.1 L17.8,6.1 C19.1,6.1 20.2,7.2 20.2,8.5 L20.2,17.4 C20.2,18.7 19.1,19.8 " +
            "17.8,19.8 L6.2,19.8 C4.9,19.8 3.8,18.7 3.8,17.4 L3.8,8.5 C3.8,7.2 4.9,6.1 6.2,6.1 Z " +
            "M8,3.7 L8,7.2 M16,3.7 L16,7.2 M3.8,10.5 L20.2,10.5 M8.1,14.4 L9.2,14.4 M14.8,14.4 " +
            "L15.9,14.4",
        )
    }
    val BarChart: ImageVector by lazy {
        stroke(
            "BarChart",
            "M5.7,18.8 L5.7,13.8 M10.1,18.8 L10.1,7.1 M14.5,18.8 L14.5,10.4 M18.9,18.8 L18.9,14.2",
        )
    }
    val Star: ImageVector by lazy {
        stroke(
            "Star",
            "M11.62,4.6 Q12.0,3.8 12.38,4.6 L14.02,8.0 Q14.4,8.8 15.26,8.91 L18.94,9.39 Q19.8,9.5 " +
            "19.18,10.16 L16.52,12.94 Q15.9,13.6 16.06,14.51 L16.74,18.39 Q16.9,19.3 16.12,18.88 " +
            "L12.78,17.12 Q12.0,16.7 11.22,17.12 L7.88,18.88 Q7.1,19.3 7.26,18.39 L7.94,14.51 " +
            "Q8.1,13.6 7.48,12.94 L4.82,10.16 Q4.2,9.5 5.06,9.39 L8.74,8.91 Q9.6,8.8 9.98,8.0 Z",
        )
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
