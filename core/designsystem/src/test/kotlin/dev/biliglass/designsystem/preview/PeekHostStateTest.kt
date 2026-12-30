package dev.biliglass.designsystem.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeekHostStateTest {
    private fun request(
        sequence: Long,
        pressPoint: Offset = Offset(10f, 10f),
        onAction: (String) -> Unit = {},
        onDismiss: () -> Unit = {},
        onOpen: () -> Unit = {},
    ) = PeekRequest(
        sequence = sequence,
        occurrenceId = "occ",
        accountId = 1L,
        mediaId = 2L,
        bvid = "BV1",
        sourceRect = Rect(0f, 0f, 100f, 100f),
        pressPoint = pressPoint,
        menu = PeekMenuModel(
            listOf(
                PeekMenuSection(
                    listOf(
                        PeekMenuItem("save", "稍后看"),
                        PeekMenuItem("blocked", "禁用", enabled = false),
                    ),
                ),
            ),
        ),
        onAction = onAction,
        onDismiss = onDismiss,
        onOpen = onOpen,
        preview = {},
    )

    @Test
    fun staleSequencesAreRejected() {
        val state = PeekHostState()
        assertEquals(1L, state.nextSequence())
        assertEquals(2L, state.nextSequence())
        state.show(request(2L))
        assertTrue(state.hasActive)
        state.show(request(1L))
        assertEquals(2L, state.request?.sequence)
        state.show(request(2L))
        assertEquals(2L, state.request?.sequence)
    }

    @Test
    fun dragExecutesEnabledItemOnceAndDismissesOnce() {
        val state = PeekHostState()
        var actions = 0
        var dismissed = 0
        state.touchSlopPx = 8f
        state.show(request(1L, onAction = { actions++ }, onDismiss = { dismissed++ }))
        state.itemBounds["save"] = Rect(100f, 100f, 200f, 150f)
        state.itemBounds["blocked"] = Rect(100f, 150f, 200f, 200f)

        state.updateDrag(Offset(120f, 120f))
        assertEquals("save", state.highlightedId)
        state.updateDrag(Offset(120f, 170f))
        assertEquals(null, state.highlightedId)
        state.updateDrag(Offset(120f, 120f))
        state.endDrag(Offset(120f, 120f))
        assertEquals(1, actions)
        assertEquals(1, dismissed)
        assertFalse(state.hasActive)

        state.endDrag(Offset(120f, 120f))
        assertEquals(1, actions)
        assertEquals(1, dismissed)
    }

    @Test
    fun releasingInPlaceOffItemOrCancelNeverDispatches() {
        val state = PeekHostState()
        var actions = 0
        var dismissed = 0
        state.touchSlopPx = 8f
        state.show(request(1L, pressPoint = Offset(120f, 120f), onAction = { actions++ }, onDismiss = { dismissed++ }))
        state.itemBounds["save"] = Rect(100f, 100f, 200f, 150f)

        state.endDrag(Offset(120f, 120f))
        assertEquals(0, actions)
        assertEquals(0, dismissed)
        assertTrue(state.hasActive)

        val moved = PeekHostState()
        moved.touchSlopPx = 8f
        moved.show(request(1L, onAction = { actions++ }, onDismiss = { dismissed++ }))
        moved.itemBounds["save"] = Rect(100f, 100f, 200f, 150f)
        moved.endDrag(Offset(20f, 20f))
        assertEquals(0, actions)
        assertEquals(0, dismissed)
        assertTrue(moved.hasActive)

        moved.show(request(2L, onAction = { actions++ }, onDismiss = { dismissed++ }))
        moved.endDrag(Offset(10f, 10f))
        moved.cancelDrag()
        assertEquals(0, actions)
        assertEquals(1, dismissed)
        assertFalse(moved.hasActive)
    }

    @Test
    fun disabledItemDoesNotHighlightOrDispatch() {
        val state = PeekHostState()
        var actions = 0
        state.touchSlopPx = 8f
        state.show(request(1L, onAction = { actions++ }))
        state.itemBounds["blocked"] = Rect(100f, 150f, 200f, 200f)
        state.updateDrag(Offset(120f, 170f))
        assertEquals(null, state.highlightedId)
        state.endDrag(Offset(120f, 170f))
        assertEquals(0, actions)
        assertTrue(state.hasActive)
    }
}
