package dev.biliglass.feature.cast

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.biliglass.data.cast.CastResource
import dev.biliglass.data.cast.DlnaHandover
import dev.biliglass.data.cast.DlnaSessionState
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator

@Composable
fun CastPage(
    resource: CastResource,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onHandover: (DlnaHandover) -> Unit = {},
    onSessionState: (DlnaSessionState) -> Unit = {},
) {
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            GlassTopBar(
                title = { Text("投屏", style = TextStyles.title) },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { onBack?.invoke() ?: navigator.navigateUp() },
                    )
                },
            )
        },
    ) { padding ->
        CastSheet(
            resource = resource,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            showHeader = false,
            onHandover = onHandover,
            onSessionState = onSessionState,
        )
    }
}
