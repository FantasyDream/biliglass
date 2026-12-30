package dev.biliglass.designsystem.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max
import kotlin.math.min

data class PeekLayoutInput(
    val widthPx: Float,
    val heightPx: Float,
    val safeTopPx: Float,
    val safeBottomPx: Float,
    val pressPoint: Offset,
    val sourceRect: Rect,
    val previewNaturalHeightPx: Float,
    val previewMaxWidthPx: Float,
    val menuNaturalHeightPx: Float,
    val menuPreferredWidthPx: Float,
)

data class PeekLayout(
    val stacked: Boolean,
    val previewRect: Rect,
    val previewVisibleHeightPx: Float,
    val previewFits: Boolean,
    val menuRect: Rect,
    val menuScrollable: Boolean,
    val menuAlignStart: Boolean,
)

internal const val PeekMarginDp = 12f
internal const val PeekGapDp = 12f
internal const val PeekMenuMinWidthDp = 180f
internal const val PeekMenuMaxWidthDp = 280f
internal const val PeekWideThresholdDp = 676f
internal const val PeekCompactCellMinWidthDp = 76f
internal const val PeekCompactRowHeightDp = 60f
internal const val PeekMenuRowHeightDp = 48f
internal const val PeekMenuDividerDp = 1f
internal const val PeekMenuPaddingDp = 6f
internal const val PeekMenuCornerDp = 18f
internal const val PeekPreviewCornerDp = 18f

fun menuNaturalHeightPx(menu: PeekMenuModel, density: Float): Float {
    val sections = menu.sections.filter { it.items.isNotEmpty() }
    if (sections.isEmpty()) return 0f
    var height = PeekMenuPaddingDp * 2f * density
    sections.forEachIndexed { index, section ->
        if (index > 0) height += PeekMenuDividerDp * density
        height += if (section.compact) {
            PeekCompactRowHeightDp * density
        } else {
            section.items.size * PeekMenuRowHeightDp * density
        }
    }
    return height
}

fun computePeekLayout(input: PeekLayoutInput): PeekLayout = computePeekLayout(input, 1f)

internal fun computePeekLayout(input: PeekLayoutInput, density: Float): PeekLayout {
    val d = density.coerceAtLeast(0.0001f)
    val margin = PeekMarginDp * d
    val gap = PeekGapDp * d
    val menuMinWidth = PeekMenuMinWidthDp * d
    val menuMaxWidth = PeekMenuMaxWidthDp * d
    val wideThreshold = PeekWideThresholdDp * d
    val menuRowMin = PeekMenuRowHeightDp * d
    val width = input.widthPx.coerceAtLeast(0f)
    val height = input.heightPx.coerceAtLeast(0f)
    val topLimit = input.safeTopPx.coerceAtLeast(0f) + margin
    val bottomLimit = (height - input.safeBottomPx.coerceAtLeast(0f) - margin).coerceAtLeast(topLimit)
    val room = (bottomLimit - topLimit).coerceAtLeast(0f)
    val previewNatural = input.previewNaturalHeightPx.coerceAtLeast(0f)
    val previewMaxWidth = input.previewMaxWidthPx.coerceAtLeast(0f)
    val menuNatural = input.menuNaturalHeightPx.coerceAtLeast(0f)
    val availableWidth = (width - 2f * margin).coerceAtLeast(0f)
    val menuWidthMax = min(menuMaxWidth, availableWidth)
    val menuWidthMin = min(menuMinWidth, menuWidthMax)
    val menuWidth = input.menuPreferredWidthPx.coerceIn(menuWidthMin, menuWidthMax)
    val stacked = width < wideThreshold

    if (stacked) {
        val previewWidth = min(availableWidth, previewMaxWidth)
        val previewLeft = (width - previewWidth) / 2f
        val maxPreviewHeight = max(room - gap - menuNatural, 0.4f * room).coerceAtLeast(0f)
        val previewVisible = min(previewNatural, maxPreviewHeight).coerceIn(0f, room)
        val menuAvailable = (room - previewVisible - gap).coerceAtLeast(0f)
        val menuVisible = min(menuNatural, menuAvailable)
        val menuScrollable = menuNatural > menuAvailable + 0.001f
        val total = previewVisible + gap + menuVisible
        val maxTop = (bottomLimit - total).coerceAtLeast(topLimit)
        val previewTop = input.sourceRect.top.coerceIn(topLimit, maxTop)
        val previewRect = Rect(previewLeft, previewTop, previewLeft + previewWidth, previewTop + previewVisible)
        val alignStart = input.pressPoint.x <= width / 2f
        val menuLeft = if (alignStart) previewLeft else previewRect.right - menuWidth
        val menuTop = (previewRect.bottom + gap).coerceAtMost(bottomLimit)
        val menuRect = Rect(Offset(menuLeft, menuTop), Size(menuWidth, menuVisible))
        return PeekLayout(
            stacked = true,
            previewRect = previewRect,
            previewVisibleHeightPx = previewVisible,
            previewFits = previewVisible + 0.001f >= previewNatural,
            menuRect = menuRect,
            menuScrollable = menuScrollable,
            menuAlignStart = alignStart,
        )
    }

    val previewWidth = min(previewMaxWidth, (width - 2f * margin - gap - menuMaxWidth).coerceAtLeast(0f))
    val groupWidth = previewWidth + gap + menuWidth
    val groupLeft = ((width - groupWidth) / 2f).coerceAtLeast(margin)
    val menuHeight = min(menuNatural, room)
    val menuScrollable = menuNatural > room + 0.001f
    val menuCannotFitRow = menuNatural > 0f && room < menuRowMin
    var previewVisible = min(previewNatural, room)
    var previewFits = previewVisible + 0.001f >= previewNatural
    if (menuCannotFitRow) {
        previewFits = false
        previewVisible = min(previewVisible, (room - menuRowMin).coerceAtLeast(0f))
    }
    val previewTop = input.sourceRect.top.coerceIn(topLimit, (bottomLimit - previewVisible).coerceAtLeast(topLimit))
    val menuTop = previewTop.coerceAtMost((bottomLimit - menuHeight).coerceAtLeast(topLimit))
    val previewRect = Rect(groupLeft, previewTop, groupLeft + previewWidth, previewTop + previewVisible)
    val menuLeft = groupLeft + previewWidth + gap
    val menuRect = Rect(menuLeft, menuTop, menuLeft + menuWidth, menuTop + menuHeight)
    return PeekLayout(
        stacked = false,
        previewRect = previewRect,
        previewVisibleHeightPx = previewVisible,
        previewFits = previewFits,
        menuRect = menuRect,
        menuScrollable = menuScrollable,
        menuAlignStart = true,
    )
}

fun peekContentAlpha(lift: Float): Float = (lift / 0.35f).coerceIn(0f, 1f)

fun peekContentBlurDp(lift: Float): Float = 20f * (1f - ((lift - 0.35f) / 0.50f).coerceIn(0f, 1f))

fun peekMenuContentAlpha(grow: Float): Float = ((grow - 0.20f) / 0.30f).coerceIn(0f, 1f)

fun peekMenuBlurDp(grow: Float): Float = 20f * (1f - ((grow - 0.45f) / 0.40f).coerceIn(0f, 1f))

fun lerpRect(from: Rect, to: Rect, t: Float): Rect {
    val p = t.coerceIn(0f, 1f)
    return Rect(
        left = from.left + (to.left - from.left) * p,
        top = from.top + (to.top - from.top) * p,
        right = from.right + (to.right - from.right) * p,
        bottom = from.bottom + (to.bottom - from.bottom) * p,
    )
}

fun pivotRect(pivot: Offset, to: Rect, t: Float): Rect {
    val p = t.coerceIn(0f, 1f)
    return Rect(
        left = pivot.x + (to.left - pivot.x) * p,
        top = pivot.y + (to.top - pivot.y) * p,
        right = pivot.x + (to.right - pivot.x) * p,
        bottom = pivot.y + (to.bottom - pivot.y) * p,
    )
}
