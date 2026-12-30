package dev.biliglass.feature.interaction

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.BiliIcons

/** Rounded interaction icons that are not part of the shared BiliIcons set yet. */
internal object InteractionIcons {
    val ThumbUp: ImageVector by lazy {
        stroke(
            "ThumbUp",
            "M7.1,10.7 L10.2,5.3 C10.7,4.5 11.5,4.1 12.3,4.5 C13.1,4.9 13.5,5.7 13.4,6.6 " +
                "L13.1,9.5 L17.9,9.5 C19.4,9.5 20.5,10.8 20.2,12.3 L18.9,18.1 C18.6,19.3 17.6,20.1 16.4,20.1 " +
                "L7.1,20.1 Z M7.1,10.7 L4.8,10.7 C4.1,10.7 3.6,11.2 3.6,11.9 L3.6,18.9 C3.6,19.6 4.1,20.1 4.8,20.1 L7.1,20.1",
        )
    }
    val ThumbDown: ImageVector by lazy {
        stroke(
            "ThumbDown",
            "M7.1,13.3 L10.2,18.7 C10.7,19.5 11.5,19.9 12.3,19.5 C13.1,19.1 13.5,18.3 13.4,17.4 " +
                "L13.1,14.5 L17.9,14.5 C19.4,14.5 20.5,13.2 20.2,11.7 L18.9,5.9 C18.6,4.7 17.6,3.9 16.4,3.9 " +
                "L7.1,3.9 Z M7.1,13.3 L4.8,13.3 C4.1,13.3 3.6,12.8 3.6,12.1 L3.6,5.1 C3.6,4.4 4.1,3.9 4.8,3.9 L7.1,3.9",
        )
    }
    val Coin: ImageVector by lazy {
        stroke(
            "Coin",
            "M12,4.2 A7.8,7.8 0,1 0 12,19.8 A7.8,7.8 0,1 0 12,4.2 " +
                "M8.5,8.6 Q12,7.8 15.5,8.6 M8.5,12.1 Q12,11.3 15.5,12.1 " +
                "M8.5,15.5 Q12,14.7 15.5,15.5 M12,6.6 L12,17.4",
        )
    }
    val Star: ImageVector by lazy { BiliIcons.Star }
    val Triple: ImageVector by lazy {
        stroke(
            "Triple",
            "M4.5,7 Q7,6.6 9.6,7 M4.5,12 Q7,11.6 9.6,12 M4.5,17 Q7,16.6 9.6,17 " +
                "M15.5,5.5 L15.5,10.8 M12.7,8.1 L18.3,7.9 " +
                "M13.9,13.4 Q16.8,14.8 19.7,16.6 Q16.8,18.4 13.9,19.8 M13.1,16.4 L17.4,16.4",
        )
    }
    val Follow: ImageVector by lazy {
        stroke(
            "Follow",
            "M10.4,4.7 A3.3,3.3 0,1 0 10.4,11.3 A3.3,3.3 0,1 0 10.4,4.7 " +
                "M4.7,19.6 C4.7,16.2 7.2,14.4 10.4,14.4 C12,14.4 13.5,14.8 14.7,15.6 " +
                "M18.4,4.7 L18.4,10.2 M15.6,7.4 L21.1,7.4",
        )
    }
    val Translate: ImageVector by lazy {
        stroke(
            "Translate",
            "M4.3,6.2 Q7.9,5.8 11.8,6.2 M8,4.4 L8,7.6 " +
                "M5.2,8.1 C5.5,11.4 7,13.8 10.7,15.6 M10.6,8.2 C10.4,11.5 8.8,13.8 5.1,15.6 " +
                "M13.2,18.7 L16.2,11.1 Q16.4,10.6 16.7,11.1 L19.7,18.7 M14.2,16.3 Q16.4,15.9 18.7,16.3",
        )
    }
    val Image: ImageVector by lazy {
        stroke(
            "Image",
            "M6.3,4.8 L17.7,4.8 Q20,4.8 20,7.1 L20,16.9 Q20,19.2 17.7,19.2 L6.3,19.2 Q4,19.2 4,16.9 L4,7.1 Q4,4.8 6.3,4.8 Z " +
                "M4.8,16.7 L9,11.8 Q9.6,11 10.3,11.8 L13.7,15.3 L15.3,13.6 Q15.9,12.9 16.6,13.6 L19.4,16.5 " +
                "M15.6,9.2 A1.2,1.2 0,1 0 18,9.2 A1.2,1.2 0,1 0 15.6,9.2",
        )
    }
    val Send: ImageVector by lazy {
        stroke(
            "Send",
            "M20.2,4.4 C20.9,4.1 21.6,4.8 21.3,5.5 L14.7,20.1 C14.3,20.9 13.2,20.7 13,19.8 " +
                "L11.4,13.2 L4.6,11.5 C3.7,11.3 3.6,10.2 4.4,9.8 Z M11.4,13.2 L21.2,4.5",
        )
    }
    val Report: ImageVector by lazy {
        stroke(
            "Report",
            "M6,4.8 L6,19.2 M6,5.4 L16.6,5.4 C17.4,5.4 17.8,6.3 17.3,6.9 L15.7,8.7 " +
                "L17.3,10.5 C17.8,11.1 17.4,12 16.6,12 L6,12",
        )
    }
    val Pin: ImageVector by lazy {
        stroke(
            "Pin",
            "M8.7,4.6 L15.3,4.6 Q16.4,4.6 16.1,5.7 L14.9,10.1 Q14.7,10.8 15.2,11.4 " +
                "L17.3,13.5 Q18.2,14.4 17,14.6 L7,14.6 Q5.8,14.4 6.7,13.5 L8.8,11.4 " +
                "Q9.3,10.8 9.1,10.1 L7.9,5.7 Q7.6,4.6 8.7,4.6 Z M12,14.6 L12,19.4",
        )
    }
    val Delete: ImageVector by lazy {
        stroke(
            "Delete",
            "M5.4,7.1 Q11.9,6.6 18.6,7.1 M9.1,7.1 L9.1,5.4 Q9.1,4.3 10.2,4.3 L13.8,4.3 Q14.9,4.3 14.9,5.4 L14.9,7.1 " +
                "M7.3,7.1 L8,18.3 Q8.1,19.7 9.5,19.7 L14.5,19.7 Q15.9,19.7 16,18.3 L16.7,7.1 " +
                "M10.3,10.8 Q10.5,13.5 10.5,16.1 M13.7,10.8 Q13.5,13.5 13.5,16.1",
        )
    }
}

private fun parser(path: String) = PathParser().parsePathString(path).toNodes()

private fun stroke(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = parser(path),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
