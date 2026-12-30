package dev.biliglass.feature.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.data.live.LiveMessageType
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.video.player.PlayerPanelActionRow
import dev.biliglass.feature.video.player.PlayerPanelChoiceGrid
import dev.biliglass.feature.video.player.PlayerPanelDivider
import dev.biliglass.feature.video.player.PlayerPanelIconButton
import dev.biliglass.feature.video.player.PlayerPanelInfoRow
import dev.biliglass.feature.video.player.PlayerPanelSliderRow
import dev.biliglass.feature.video.player.PlayerPanelSwitchRow
import dev.biliglass.feature.video.player.PlayerPanelTextButton
import dev.biliglass.feature.video.player.PlayerPanelTextField
import dev.biliglass.feature.video.player.PlayerPanelTextOption
import dev.biliglass.feature.video.player.PlayerSettingsDialog
import dev.biliglass.feature.video.player.PlayerSettingsGroupCard
import dev.biliglass.feature.video.player.PlayerSettingsSection
import dev.biliglass.feature.video.player.playerPanelPalette
import kotlin.math.roundToInt

/**
 * Full live-room preferences sheet. Existing follow/medal, keyword, user, type,
 * and SuperChat controls are retained, alongside the player surface, danmaku
 * and gesture settings.
 */
@Composable
internal fun LiveRoomSettingsDialog(
    state: LiveRoomUiState,
    settings: LiveSettingsData,
    onDismiss: () -> Unit,
    onAddKeyword: (String) -> Unit,
    onRemoveKeyword: (String) -> Unit,
    onBlockUser: (Long) -> Unit,
    onUnblockUser: (Long) -> Unit,
    onToggleType: (LiveMessageType) -> Unit,
    onToggleFollow: () -> Unit,
    onToggleMedal: () -> Unit,
    onUpdateSuperChat: (Float, Float, Float, Boolean) -> Unit,
    onUpdateSettings: ((LiveSettingsData) -> LiveSettingsData) -> Unit,
    onToggleAudioOnly: () -> Unit,
    playerVolumeBoost: Float,
    onPlayerVolumeBoostChange: (Float) -> Unit,
    notice: String? = null,
    onDismissNotice: () -> Unit = {},
) {
    val palette = playerPanelPalette()
    var keyword by remember { mutableStateOf("") }
    var uidText by remember { mutableStateOf("") }
    var danmakuOpacity by remember(settings.danmakuOpacity) { mutableFloatStateOf(settings.danmakuOpacity) }
    var danmakuScale by remember(settings.danmakuFontScale) { mutableFloatStateOf(settings.danmakuFontScale) }
    var superChatOpacity by remember(settings.superChatOpacity) { mutableFloatStateOf(settings.superChatOpacity) }
    var superChatScale by remember(settings.superChatScale) { mutableFloatStateOf(settings.superChatScale) }
    var superChatWidth by remember(settings.superChatWidthFraction) { mutableFloatStateOf(settings.superChatWidthFraction) }
    var playerVolume by remember(playerVolumeBoost) { mutableFloatStateOf(quantizeLivePlayerVolumeBoost(playerVolumeBoost)) }
    val blockedKeywords = (settings.blockedKeywords + state.cloudBlockedKeywords).distinct()
    val blockedUids = (settings.blockedUids + state.cloudBlockedUids).distinct()
    val submitKeyword: () -> Unit = {
        val value = keyword.trim()
        if (value.isNotEmpty()) {
            onAddKeyword(value)
            keyword = ""
        }
    }
    val submitUid: () -> Unit = {
        uidText.toLongOrNull()?.takeIf { it > 0L }?.let(onBlockUser)
        uidText = ""
    }

    PlayerSettingsDialog(
        title = "直播设置",
        subtitle = "画面、弹幕、手势与直播间偏好",
        onDismiss = onDismiss,
        actions = {
            PlayerPanelTextButton(text = "完成", onClick = onDismiss)
        },
    ) {
        notice?.takeIf { it.isNotBlank() }?.let { message ->
            LiveSettingsNotice(message = message, onDismiss = onDismissNotice)
        }

        PlayerSettingsSection(
            title = "播放与画面",
            description = "直播源、播放器音量与画面显示",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "画面比例",
                    style = TextStyles.bodyCompact,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = settings.videoFitMode.label,
                    style = TextStyles.caption,
                    color = palette.accent,
                )
            }
            PlayerPanelChoiceGrid(
                options = LiveVideoFit.entries.map { fit ->
                    PlayerPanelTextOption(
                        label = fit.label,
                        selected = settings.videoFitMode == fit,
                    )
                },
                columns = 2,
                onSelect = { index ->
                    val fit = LiveVideoFit.entries[index]
                    onUpdateSettings { current -> current.copy(videoFit = fit.storageKey) }
                },
            )
            Text(
                text = settings.videoFitMode.description,
                style = TextStyles.footnote,
                color = palette.secondary,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            PlayerPanelSwitchRow(
                label = "水平镜像",
                description = "左右翻转直播画面",
                checked = settings.mirrorHorizontal,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(mirrorHorizontal = checked) }
                },
            )
            PlayerPanelSwitchRow(
                label = "仅播放直播音频",
                description = "隐藏画面以节省流量，声音保持播放",
                checked = state.audioOnly,
                onCheckedChange = { onToggleAudioOnly() },
            )
            PlayerPanelSliderRow(
                label = "播放器音量",
                valueText = "${(playerVolume * 100f).roundToInt()}%",
                value = playerVolume,
                range = LIVE_PLAYER_VOLUME_BOOST_MIN..LIVE_PLAYER_VOLUME_BOOST_MAX,
                steps = 39,
                onValueChange = { value ->
                    playerVolume = quantizeLivePlayerVolumeBoost(value)
                },
                onValueChangeFinished = {
                    onPlayerVolumeBoostChange(playerVolume)
                },
            )
            Text(
                text = "与点播共用，范围 100%–300%。手势和静音仍调节系统音量。",
                style = TextStyles.footnote,
                color = palette.secondary,
            )
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "画面弹幕",
            description = "仅控制浮层，不改变聊天区",
        ) {
            PlayerPanelSwitchRow(
                label = "显示画面弹幕",
                description = "将直播聊天实时叠加到视频画面",
                checked = settings.danmakuOverlayEnabled,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(danmakuOverlayEnabled = checked) }
                },
            )
            PlayerPanelSliderRow(
                label = "弹幕透明度",
                valueText = "${(danmakuOpacity * 100f).roundToInt()}%",
                value = danmakuOpacity,
                range = 0.2f..1f,
                enabled = settings.danmakuOverlayEnabled,
                onValueChange = { danmakuOpacity = it },
                onValueChangeFinished = {
                    onUpdateSettings { it.copy(danmakuOpacity = danmakuOpacity) }
                },
            )
            PlayerPanelSliderRow(
                label = "弹幕字号",
                valueText = "${"%.2f".format(danmakuScale)}x",
                value = danmakuScale,
                range = 0.7f..1.5f,
                enabled = settings.danmakuOverlayEnabled,
                onValueChange = { danmakuScale = it },
                onValueChangeFinished = {
                    onUpdateSettings { it.copy(danmakuFontScale = danmakuScale) }
                },
            )
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "播放器手势",
            description = "左侧调亮度，右侧调音量",
        ) {
            PlayerPanelSwitchRow(
                label = "亮度手势",
                description = "在画面左侧上下滑动",
                checked = settings.gestureBrightnessEnabled,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(gestureBrightnessEnabled = checked) }
                },
            )
            PlayerPanelSwitchRow(
                label = "音量手势",
                description = "在画面右侧上下滑动",
                checked = settings.gestureVolumeEnabled,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(gestureVolumeEnabled = checked) }
                },
            )
            PlayerPanelSwitchRow(
                label = "中间全屏手势",
                description = "画面上滑进入全屏，下滑退出",
                checked = settings.centerFullscreenGestureEnabled,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(centerFullscreenGestureEnabled = checked) }
                },
            )
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "SuperChat 浮层",
            description = "醒目留言卡片显示方式",
        ) {
            PlayerPanelSwitchRow(
                label = "全屏 SuperChat 浮层",
                description = "在全屏播放器显示付费留言卡片",
                checked = settings.fullScreenSuperChatEnabled,
                onCheckedChange = { checked ->
                    onUpdateSuperChat(
                        superChatOpacity,
                        superChatScale,
                        superChatWidth,
                        checked,
                    )
                },
            )
            PlayerPanelSliderRow(
                label = "卡片透明度",
                valueText = "${(superChatOpacity * 100f).roundToInt()}%",
                value = superChatOpacity,
                range = 0.25f..1f,
                enabled = settings.fullScreenSuperChatEnabled,
                onValueChange = { superChatOpacity = it },
                onValueChangeFinished = {
                    onUpdateSuperChat(
                        superChatOpacity,
                        superChatScale,
                        superChatWidth,
                        settings.fullScreenSuperChatEnabled,
                    )
                },
            )
            PlayerPanelSliderRow(
                label = "卡片缩放",
                valueText = "${"%.2f".format(superChatScale)}x",
                value = superChatScale,
                range = 0.7f..1.6f,
                enabled = settings.fullScreenSuperChatEnabled,
                onValueChange = { superChatScale = it },
                onValueChangeFinished = {
                    onUpdateSuperChat(
                        superChatOpacity,
                        superChatScale,
                        superChatWidth,
                        settings.fullScreenSuperChatEnabled,
                    )
                },
            )
            PlayerPanelSliderRow(
                label = "卡片宽度",
                valueText = "${(superChatWidth * 100f).roundToInt()}%",
                value = superChatWidth,
                range = 0.25f..0.8f,
                enabled = settings.fullScreenSuperChatEnabled,
                onValueChange = { superChatWidth = it },
                onValueChangeFinished = {
                    onUpdateSuperChat(
                        superChatOpacity,
                        superChatScale,
                        superChatWidth,
                        settings.fullScreenSuperChatEnabled,
                    )
                },
            )
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "直播间互动",
            description = "主播与粉丝勋章",
        ) {
            PlayerSettingsGroupCard {
                if ((state.room?.uid ?: 0L) > 0L) {
                    PlayerPanelActionRow(
                        label = "关注主播",
                        description = if (state.followed == true) "已关注" else "关注后更容易找到这场直播",
                        trailingText = if (state.followed == true) "取消关注" else "关注",
                        enabled = !state.followBusy,
                        onClick = onToggleFollow,
                    )
                }
                val userMedal = state.userMedal
                val medal = userMedal?.anchorMedal
                PlayerPanelActionRow(
                    label = "粉丝勋章",
                    description = if (medal == null) {
                        if (state.loggedIn) "当前账号在本房间暂无可用勋章" else "登录后可查看和佩戴粉丝勋章"
                    } else {
                        "${medal.name.orEmpty()} Lv.${medal.level ?: 0}"
                    },
                    trailingText = if (userMedal?.wearingAnchor == true) "取下" else "佩戴",
                    enabled = medal?.medalId != null && !state.medalBusy,
                    onClick = onToggleMedal,
                )
            }
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "聊天屏蔽",
            description = "仅在当前直播聊天中过滤",
        ) {
            LiveSettingsInputGroup(
                title = "屏蔽词",
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = "输入关键词",
                actionText = "添加",
                actionEnabled = keyword.isNotBlank(),
                keyboardType = KeyboardType.Text,
                onSubmit = submitKeyword,
            )
            if (blockedKeywords.isNotEmpty()) {
                PlayerSettingsGroupCard {
                    blockedKeywords.forEachIndexed { index, item ->
                        LiveSettingsRemoveRow(
                            text = item,
                            actionDescription = "移除屏蔽词 $item",
                            onClick = { onRemoveKeyword(item) },
                        )
                        if (index < blockedKeywords.lastIndex) {
                            PlayerPanelDivider()
                        }
                    }
                }
            }
            LiveSettingsInputGroup(
                title = "屏蔽用户 UID",
                value = uidText,
                onValueChange = { uidText = it.filter(Char::isDigit) },
                placeholder = "输入 UID",
                actionText = "添加",
                actionEnabled = uidText.toLongOrNull()?.let { it > 0L } == true,
                keyboardType = KeyboardType.Number,
                onSubmit = submitUid,
            )
            if (blockedUids.isNotEmpty()) {
                PlayerSettingsGroupCard {
                    blockedUids.forEachIndexed { index, uid ->
                        LiveSettingsRemoveRow(
                            text = uid.toString(),
                            actionDescription = "解除屏蔽用户 $uid",
                            onClick = { onUnblockUser(uid) },
                        )
                        if (index < blockedUids.lastIndex) {
                            PlayerPanelDivider()
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "屏蔽消息类型",
                    style = TextStyles.bodyCompact.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "已屏蔽 ${settings.blockedTypes.size}",
                    style = TextStyles.caption,
                    color = palette.secondary,
                )
            }
            PlayerSettingsGroupCard {
                LiveMessageType.entries.forEachIndexed { index, type ->
                    PlayerPanelSwitchRow(
                        label = type.label,
                        checked = type.name in settings.blockedTypes,
                        onCheckedChange = { onToggleType(type) },
                    )
                    if (index < LiveMessageType.entries.lastIndex) {
                        PlayerPanelDivider()
                    }
                }
            }
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "键盘快捷键",
            description = "连接实体键盘或安卓电视遥控器时可用",
        ) {
            val shortcuts = livePlayerShortcutHintItems()
            shortcuts.forEachIndexed { index, hint ->
                PlayerPanelInfoRow(
                    label = hint.keys,
                    value = hint.action,
                )
                if (index < shortcuts.lastIndex) {
                    PlayerPanelDivider()
                }
            }
        }
        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "播放信息",
            description = "当前解码与直播源状态",
        ) {
            val infoItems = livePlayerInfoItems(state)
            infoItems.forEachIndexed { index, info ->
                PlayerPanelInfoRow(
                    label = info.title,
                    value = info.value,
                )
                if (index < infoItems.lastIndex) {
                    PlayerPanelDivider()
                }
            }
        }
    }
}

@Composable
private fun LiveSettingsInputGroup(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    actionText: String,
    actionEnabled: Boolean,
    keyboardType: KeyboardType,
    onSubmit: () -> Unit,
) {
    val palette = playerPanelPalette()
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(title, style = TextStyles.bodyCompact, color = palette.ink)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PlayerPanelTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (actionEnabled) onSubmit() },
                ),
            )
            PlayerPanelTextButton(
                text = actionText,
                onClick = onSubmit,
                enabled = actionEnabled,
            )
        }
    }
}

@Composable
private fun LiveSettingsRemoveRow(
    text: String,
    actionDescription: String,
    onClick: () -> Unit,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = TextStyles.bodyCompact,
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PlayerPanelIconButton(
            icon = BiliIcons.Close,
            contentDescription = actionDescription,
            onClick = onClick,
            tint = palette.secondary,
        )
    }
}

@Composable
private fun LiveSettingsNotice(
    message: String,
    onDismiss: () -> Unit,
) {
    val palette = playerPanelPalette()
    PlayerSettingsGroupCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = message,
                style = TextStyles.caption,
                color = ExtendedTheme.colors.warning,
                modifier = Modifier.weight(1f),
            )
            PlayerPanelTextButton(
                text = "知道了",
                onClick = onDismiss,
            )
        }
    }
}
