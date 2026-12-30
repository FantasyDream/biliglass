package dev.biliglass.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassSegmentedBar
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

/**
 * Flat, theme-aware live source picker. Quality choices that the active variant
 * cannot serve stay visible and disabled; every protocol, format, codec and endpoint
 * is exposed on the line tab.
 */
@Composable
internal fun LiveStreamPickerDialog(
    state: LiveRoomUiState,
    settings: LiveSettingsData,
    initialTab: Int,
    onDismiss: () -> Unit,
    onSelectQuality: (Int) -> Unit,
    onSelectVariant: (Int, Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val choices = remember(state.variants, state.playInfo, state.selectedVariantIndex, state.selectedQuality) {
        livePlayerQualityChoices(state)
    }
    val groups = remember(state.variants) { buildLiveLineGroups(state.variants) }
    val currentQuality = state.selectedQuality
        ?: state.variants.getOrNull(state.selectedVariantIndex)?.currentQn

    GlassDialog(
        title = "直播源",
        subtitle = "当前 " + (state.variants.getOrNull(state.selectedVariantIndex)?.let(::liveVariantShortLabel) ?: "自动线路"),
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        GlassSegmentedBar(
            labels = listOf("清晰度", "线路与地址"),
            selectedIndex = tab,
            onSelect = { tab = it },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        if (tab == 0) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 132.dp, max = 456.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                if (choices.isEmpty()) {
                    item(key = "no_live_quality") {
                        LivePickerEmpty("暂无可选清晰度")
                    }
                } else {
                    items(choices, key = { "quality_${it.qn}" }) { choice ->
                        val selected = choice.qn == currentQuality
                        LivePickerOptionRow(
                            title = choice.label,
                            subtitle = when {
                                !choice.available -> "当前线路不支持，切换后可尝试重新解析"
                                selected -> "当前播放清晰度"
                                choice.qn in (state.variants.getOrNull(state.selectedVariantIndex)?.acceptQns.orEmpty()) ->
                                    "当前线路可直接切换"
                                else -> "选择后重新解析直播源"
                            },
                            selected = selected,
                            enabled = choice.available,
                            onClick = {
                                if (!selected) onSelectQuality(choice.qn)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 456.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                if (groups.isEmpty()) {
                    item(key = "no_live_line") {
                        LivePickerEmpty("暂无可切换线路")
                    }
                } else {
                    groups.forEachIndexed { protocolIndex, protocol ->
                        item(key = "protocol_${protocolIndex}_${protocol.protocolName}") {
                            LivePickerSectionLabel(
                                title = protocol.protocolName.uppercase(),
                                subtitle = "协议",
                            )
                        }
                        protocol.formats.forEachIndexed { formatIndex, format ->
                            item(key = "format_${protocolIndex}_${formatIndex}_${format.formatName}") {
                                LivePickerSectionLabel(
                                    title = format.formatName.uppercase(),
                                    subtitle = "封装格式",
                                    inset = true,
                                )
                            }
                            format.codecs.forEach { codec ->
                                item(key = "variant_${codec.variantIndex}") {
                                    val variant = state.variants.getOrNull(codec.variantIndex)
                                    val preferred = variant != null && liveVariantMatchesPreference(variant, settings)
                                    LivePickerGroupHeader(
                                        codec = codec.codecName.uppercase(),
                                        quality = codec.quality.takeIf { it > 0 }?.let(::liveQnLabel).orEmpty(),
                                        preferred = preferred,
                                    )
                                }
                                items(
                                    items = codec.endpoints,
                                    key = { endpoint -> "endpoint_${codec.variantIndex}_${endpoint.urlIndex}" },
                                ) { endpoint ->
                                    val selected = codec.variantIndex == state.selectedVariantIndex &&
                                        endpoint.urlIndex == state.selectedUrlIndex
                                    LivePickerOptionRow(
                                        title = endpoint.host,
                                        subtitle = buildString {
                                            append(if (endpoint.isPrimary) "主地址" else "备用地址 ${endpoint.urlIndex + 1}")
                                            append(" · 编码 ")
                                            append(codec.codecName.uppercase())
                                            if (selected) append(" · 正在使用")
                                        },
                                        selected = selected,
                                        enabled = true,
                                        inset = true,
                                        onClick = {
                                            onSelectVariant(codec.variantIndex, endpoint.urlIndex)
                                            onDismiss()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePickerOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    inset: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val contentColor = when {
        !enabled -> colors.textDisabled
        selected -> colors.emphasis
        else -> colors.text
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.emphasis.copy(alpha = 0.08f) else Color.Transparent)
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(start = if (inset) 18.dp else 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = TextStyles.bodyCompact.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyles.footnote,
                    color = if (enabled) colors.textSecondary else colors.textDisabled,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = LivePlayerIcons.Check,
                contentDescription = null,
                tint = colors.emphasis,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun LivePickerSectionLabel(
    title: String,
    subtitle: String,
    inset: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (inset) 18.dp else 0.dp, end = 0.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary,
        )
        Text(text = subtitle, style = TextStyles.micro, color = colors.textDisabled)
    }
}

@Composable
private fun LivePickerGroupHeader(
    codec: String,
    quality: String,
    preferred: Boolean,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 0.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "编码 $codec",
            style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
            color = colors.text,
        )
        if (quality.isNotBlank()) {
            Text(text = quality, style = TextStyles.footnote, color = colors.textSecondary)
        }
        if (preferred) {
            Text(text = "偏好", style = TextStyles.micro, color = colors.emphasis)
        }
    }
}

@Composable
private fun LivePickerEmpty(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = TextStyles.bodyCompact, color = ExtendedTheme.colors.textSecondary)
    }
}
