package dev.biliglass.feature.video.player

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.biliglass.BiliGlassApp
import dev.biliglass.feature.interaction.VideoInteractionState
import dev.biliglass.feature.video.VideoDetailCoverSaveResult
import dev.biliglass.feature.video.VideoDetailNotesDialog
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.feature.video.saveVideoDetailCover
import dev.biliglass.navigation.History
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.RootTab
import dev.biliglass.navigation.ShellNavigator
import dev.biliglass.navigation.Web
import kotlinx.coroutines.launch

internal val LocalPlayerInteraction = staticCompositionLocalOf<VideoInteractionState?> { null }

@Composable
internal fun PlayerVideoActions(state: VideoDetailUiState, vm: VideoDetailViewModel, close: () -> Unit) {
    val detail = state.detail ?: return
    val interaction = LocalPlayerInteraction.current
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var notes by remember(detail.aid) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val online = detail.aid > 0L && state.currentPlayable?.localManifestId == null
    fun leavePlayer(action: () -> Unit) {
        close()
        if (state.isFullscreen) vm.setFullscreen(false)
        action()
    }
    PlayerPanelExpandableSection("视频操作", "稍后再看、笔记、封面与历史记录", expanded, { expanded = !expanded }) {
        if (online && interaction != null) {
            PlayerPanelActionRow(if (interaction.inLater == true) "移出稍后再看" else "稍后再看", {
                interaction.toggleLater()
                close()
            })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                PlayerPanelTextButton("投币", { close(); interaction.openCoinPanel() })
                PlayerPanelTextButton("收藏", { close(); interaction.openFavoritePanel() })
                PlayerPanelTextButton("分享", { close(); interaction.openSharePanel() })
            }
            if (!vm.isPgcMode) PlayerPanelActionRow("视频笔记", { notes = true })
        }
        if (detail.pic != null || state.offlineCoverPath != null) {
            PlayerPanelActionRow(if (saving) "正在保存封面" else "保存封面", {
                saving = true
                scope.launch {
                    try {
                        val result = saveVideoDetailCover(context, context.applicationContext as BiliGlassApp,
                            state.offlineCoverPath, detail.pic, detail.bvid)
                        val message = when (result) {
                            is VideoDetailCoverSaveResult.Saved -> "封面已保存到 " + result.displayName
                            is VideoDetailCoverSaveResult.Failed -> result.message
                        }
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    } finally { saving = false }
                }
            }, enabled = !saving)
        }
        PlayerPanelActionRow("历史记录", { leavePlayer { navigator.navigate(History) } })
        PlayerPanelActionRow("返回首页", {
            leavePlayer {
                if (navigator.selectRootTab(RootTab.Home)) (navigator as? ShellNavigator)?.popToRoot()
            }
        })
        if (online) PlayerPanelActionRow("举报视频", {
            leavePlayer { navigator.navigate(Web("https://www.bilibili.com/appeal/?avid=" + detail.aid)) }
        })
    }
    if (notes) VideoDetailNotesDialog(detail.title, detail.aid, detail.interactionGraphVersion != null, onDismiss = { notes = false })
}
