package dev.biliglass.feature.shell

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.glass.LocalBarButtons
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.BiliGlassTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowsingGlassTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun browsingTopBarFollowsDistanceFromTopInBothDirections() {
        lateinit var list: LazyListState
        lateinit var scope: CoroutineScope
        lateinit var opacity: () -> Float
        rule.setContent {
            BiliGlassTheme {
                list = rememberLazyListState()
                scope = rememberCoroutineScope()
                GlassScaffold(topBar = {
                    GlassTopBar(title = {
                        val buttons = checkNotNull(LocalBarButtons.current)
                        SideEffect { opacity = buttons.shown }
                    }, browsingEdge = true)
                }) { padding ->
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().pageScroll(list),
                        contentPadding = padding,
                    ) {
                        items(100) { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }
        fun move(dp: Int, expected: Float) {
            val distance = with(rule.density) { dp.dp.toPx() }
            rule.runOnIdle { scope.launch { list.scrollBy(distance) } }
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(250)
            rule.runOnIdle { assertEquals(expected, opacity(), 0.025f) }
        }
        move(0, 0f)
        move(200, 1f)
        move(-80, 1f)
        move(-104, 0.5f)
        move(-24, 0f)
        move(60, 1f)
    }

    @Test
    fun browsingTopBarShrinksInsteadOfDisappearingAtFullCompactProgress() {
        var fraction by mutableFloatStateOf(0f)
        rule.setContent {
            BiliGlassTheme {
                GlassTopBar(
                    title = { Text("推荐", modifier = Modifier.testTag("shrunk_title")) },
                    hiddenFraction = { fraction },
                    browsingEdge = true,
                )
            }
        }
        val expandedBounds = rule.onNodeWithTag("shrunk_title", useUnmergedTree = true)
            .assertExists()
            .assertIsDisplayed()
            .getBoundsInRoot()
        rule.runOnIdle { fraction = 1f }
        rule.waitForIdle()
        val compactBounds = rule.onNodeWithTag("shrunk_title", useUnmergedTree = true)
            .assertExists()
            .assertIsDisplayed()
            .getBoundsInRoot()
        val expandedHeight = expandedBounds.bottom - expandedBounds.top
        val compactHeight = compactBounds.bottom - compactBounds.top
        assertEquals(true, compactHeight > 0.dp && compactHeight < expandedHeight)
    }
}
