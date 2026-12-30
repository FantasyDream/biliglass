package dev.biliglass.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * A rectangle with smooth corners: each corner leaves the straight edge on a curve whose curvature
 * starts at zero, runs through a circular arc of the corner's radius and leaves the same way.
 * Adapted from Oolong `core/designsystem/.../theme/SmoothCornerShape.kt` (GPL v3).
 */
@Immutable
class SmoothCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    val smoothing: Float = DefaultSmoothing,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    constructor(corner: CornerSize, smoothing: Float = DefaultSmoothing) : this(corner, corner, corner, corner, smoothing)

    constructor(radius: Dp, smoothing: Float = DefaultSmoothing, top: Boolean = true, bottom: Boolean = true) : this(
        topStart = CornerSize(if (top) radius else 0.dp),
        topEnd = CornerSize(if (top) radius else 0.dp),
        bottomEnd = CornerSize(if (bottom) radius else 0.dp),
        bottomStart = CornerSize(if (bottom) radius else 0.dp),
        smoothing = smoothing,
    )

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
        val ltr = layoutDirection == LayoutDirection.Ltr
        return Outline.Generic(
            Path().apply {
                addSmoothRect(
                    width = size.width,
                    height = size.height,
                    topLeft = if (ltr) topStart else topEnd,
                    topRight = if (ltr) topEnd else topStart,
                    bottomRight = if (ltr) bottomEnd else bottomStart,
                    bottomLeft = if (ltr) bottomStart else bottomEnd,
                    smoothing = smoothing,
                )
            }
        )
    }

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize): SmoothCornerShape =
        SmoothCornerShape(topStart, topEnd, bottomEnd, bottomStart, smoothing)

    fun toCircular(): RoundedCornerShape = RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?): Boolean =
        other is SmoothCornerShape && other.topStart == topStart && other.topEnd == topEnd &&
            other.bottomEnd == bottomEnd && other.bottomStart == bottomStart && other.smoothing == smoothing

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return 31 * result + smoothing.hashCode()
    }

    override fun toString(): String =
        "SmoothCornerShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, bottomStart=$bottomStart, smoothing=$smoothing)"

    companion object {
        const val DefaultSmoothing = 0.6f
        val Capsule = SmoothCornerShape(CornerSize(percent = 50))
    }
}

fun Path.addSmoothRect(width: Float, height: Float, radius: Float, smoothing: Float) =
    addSmoothRect(width, height, radius, radius, radius, radius, smoothing)

fun Path.addSmoothRect(
    width: Float,
    height: Float,
    topLeft: Float,
    topRight: Float,
    bottomRight: Float,
    bottomLeft: Float,
    smoothing: Float,
) {
    fun fit(length: Float, a: Float, b: Float) = if (a + b > length) length / (a + b) else 1f
    val scale = minOf(
        fit(width, topLeft, topRight),
        fit(height, topRight, bottomRight),
        fit(width, bottomLeft, bottomRight),
        fit(height, topLeft, bottomLeft),
    )
    val tl = max(0f, topLeft * scale)
    val tr = max(0f, topRight * scale)
    val br = max(0f, bottomRight * scale)
    val bl = max(0f, bottomLeft * scale)

    fun side(length: Float, r: Float, other: Float): Float {
        if (r <= 0f) return 0f
        val share = length * r / (r + other)
        return max(0f, min(smoothing.coerceIn(0f, 1f), share / r - 1))
    }
    smoothCorner(Offset(width, 0f), Offset(1f, 0f), Offset(0f, 1f), tr, side(width, tr, tl), side(height, tr, br), first = true)
    smoothCorner(Offset(width, height), Offset(0f, 1f), Offset(-1f, 0f), br, side(height, br, tr), side(width, br, bl), first = false)
    smoothCorner(Offset(0f, height), Offset(-1f, 0f), Offset(0f, -1f), bl, side(width, bl, br), side(height, bl, tl), first = false)
    smoothCorner(Offset(0f, 0f), Offset(0f, -1f), Offset(1f, 0f), tl, side(height, tl, bl), side(width, tl, tr), first = false)
    close()
}

private fun Path.smoothCorner(
    corner: Offset,
    inward: Offset,
    outward: Offset,
    radius: Float,
    sIn: Float,
    sOut: Float,
    first: Boolean,
) {
    val r = radius
    if (r <= 0f) {
        if (first) moveTo(corner.x, corner.y) else lineTo(corner.x, corner.y)
        return
    }
    val turnIn = 45f * sIn
    val turnOut = 45f * sOut
    val arcAngle = 90f - turnIn - turnOut

    val radTurnIn = rad(turnIn)
    val cosTurnIn = cos(radTurnIn)
    val sinTurnIn = sin(radTurnIn)
    val reachIn = (1 + sIn) * r
    val cIn = r * tan(rad(turnIn / 2)) * cosTurnIn
    val dIn = cIn * tan(radTurnIn)
    val bIn = (reachIn - r * (1 - sinTurnIn) - cIn) / 3
    val aIn = 2 * bIn

    val radTurnOut = rad(turnOut)
    val cosTurnOut = cos(radTurnOut)
    val sinTurnOut = sin(radTurnOut)
    val reachOut = (1 + sOut) * r
    val cOut = r * tan(rad(turnOut / 2)) * cosTurnOut
    val dOut = cOut * tan(radTurnOut)
    val bOut = (reachOut - r * (1 - sinTurnOut) - cOut) / 3
    val aOut = 2 * bOut

    val start = corner - inward * reachIn
    val end = corner + outward * reachOut
    val arcStart = start + inward * (aIn + bIn + cIn) + outward * dIn
    val arcEnd = end - outward * (aOut + bOut + cOut) - inward * dOut
    val handle = 4f / 3f * tan(rad(arcAngle) / 4) * r
    val startTangent = inward * cosTurnIn + outward * sinTurnIn
    val endTangent = inward * sin(rad(turnOut)) + outward * cos(rad(turnOut))

    if (first) moveTo(start.x, start.y) else lineTo(start.x, start.y)
    cubicTo(start + inward * aIn, start + inward * (aIn + bIn), arcStart)
    cubicTo(arcStart + startTangent * handle, arcEnd - endTangent * handle, arcEnd)
    cubicTo(end - outward * (aOut + bOut), end - outward * aOut, end)
}

private fun Path.cubicTo(c1: Offset, c2: Offset, to: Offset) = cubicTo(c1.x, c1.y, c2.x, c2.y, to.x, to.y)

private fun rad(degrees: Float): Float = degrees * (Math.PI.toFloat() / 180f)
