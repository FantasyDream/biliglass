package dev.biliglass.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.ui.NavDisplay
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.MotionConfig

/**
 * Navigation 3 host for one root stack. On expanded windows a detail above a list shows side by
 * side. A single pane uses a short directional transition.
 */
@Composable
fun AppNavDisplay(
    backStack: NavBackStack<NavKey>,
    modifier: Modifier = Modifier,
    twoPane: Boolean = false,
    content: @Composable (Destination) -> Unit,
) {
    AppNavDisplay(
        stacks = mapOf("single" to backStack),
        activeTabId = "single",
        modifier = modifier,
        twoPane = twoPane,
        content = content,
    )
}

@Composable
fun AppNavDisplay(
    stacks: Map<String, NavBackStack<NavKey>>,
    activeTabId: String,
    modifier: Modifier = Modifier,
    twoPane: Boolean = false,
    content: @Composable (Destination) -> Unit,
) {
    val navigator = LocalNavigator.current
    val motion = LocalMotionConfig.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val background = ExtendedTheme.colors.background
    val sceneStrategy = remember(twoPane) { TwoPaneSceneStrategy(twoPane) }
    val entryDecorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
        rememberViewModelStoreNavEntryDecorator<NavKey>(),
    )
    val activeStack = stacks[activeTabId] ?: stacks.values.first()
    val activePageIdState = rememberUpdatedState((activeStack.lastOrNull() as? NavPage)?.id)
    val provider = entryProvider<NavKey> {
        entry<NavPage>(
            metadata = { page ->
                mapOf(
                    "videoDetail" to (page.key is VideoDetail),
                )
            },
        ) { page ->
            val isActive = activePageIdState.value == page.id
            Box(Modifier.fillMaxSize().background(background)) {
                CompositionLocalProvider(LocalNavPageActive provides isActive) {
                    content(page.key)
                }
            }
        }
    }
    val decoratedStacks = stacks.mapValues { (tabId, stack) ->
        key(tabId) {
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = entryDecorators,
                entryProvider = provider,
            )
        }
    }
    val activeEntries = decoratedStacks[activeTabId] ?: decoratedStacks.values.first()
    NavDisplay<NavKey>(
        entries = activeEntries,
        modifier = modifier,
        onBack = { navigator.navigateUp() },
        sceneStrategies = listOf(sceneStrategy),
        transitionSpec = { pageTransition(motion, rtl = rtl, hold = ExitTransition.KeepUntilTransitionsFinished) },
        popTransitionSpec = { pageTransition(motion, back = true, rtl = rtl) },
        predictivePopTransitionSpec = { pageTransition(motion, back = true, rtl = rtl) },
    )
}

/** Shows a VideoDetail next to the list beneath it while keeping NavDisplay's entry decorators. */
private class TwoPaneSceneStrategy(
    private val enabled: Boolean,
) : SceneStrategy<NavKey> {
    override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
        if (!enabled || entries.size < 2) return null
        val top = entries.last()
        val below = entries[entries.lastIndex - 1]
        if (
            !shouldUseTwoPaneScene(
                enabled = enabled,
                topIsVideoDetail = top.metadata["videoDetail"] == true,
                belowIsVideoDetail = below.metadata["videoDetail"] == true,
            )
        ) {
            return null
        }
        return TwoPaneScene(below = below, top = top, previousEntries = entries.dropLast(1))
    }
}

private data class TwoPaneScene(
    private val below: NavEntry<NavKey>,
    private val top: NavEntry<NavKey>,
    override val previousEntries: List<NavEntry<NavKey>>,
) : Scene<NavKey> {
    override val key: Any = listOf(below.contentKey, top.contentKey)
    override val entries: List<NavEntry<NavKey>> = listOf(below, top)
    override val content: @Composable () -> Unit = {
        Row(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(0.95f).fillMaxHeight()) { below.Content() }
            Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(ExtendedTheme.colors.divider))
            Box(modifier = Modifier.weight(1.05f).fillMaxHeight()) { top.Content() }
        }
    }
}

internal fun shouldUseTwoPaneScene(
    enabled: Boolean,
    topIsVideoDetail: Boolean,
    belowIsVideoDetail: Boolean,
): Boolean = enabled && topIsVideoDetail && !belowIsVideoDetail

private val PageEnterEase = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val PageExitEase = CubicBezierEasing(0.3f, 0f, 0.65f, 1f)

internal fun pageTransition(
    motion: MotionConfig,
    back: Boolean = false,
    rtl: Boolean = false,
    hold: ExitTransition = ExitTransition.None,
): ContentTransform {
    if (motion.instant) return EnterTransition.None togetherWith ExitTransition.None
    if (motion.reduceMotion) return fadeIn(motion.fadeIn()) togetherWith fadeOut(motion.fadeOut())

    // Keep the underlying page opaque. Only the foreground slides and fades, even on a predictive pop.
    val direction = if (rtl) -1 else 1
    return if (back) {
        val leave = slideOutHorizontally(tween(195, easing = PageExitEase)) { direction * (it / 10) }
        (EnterTransition.None togetherWith (leave + fadeOut(tween(165, delayMillis = 30))))
            .apply { targetContentZIndex = -1f }
    } else {
        val arrive = slideInHorizontally(tween(255, easing = PageEnterEase)) { direction * (it / 10) }
        (arrive + fadeIn(tween(145))) togetherWith hold
    }
}
