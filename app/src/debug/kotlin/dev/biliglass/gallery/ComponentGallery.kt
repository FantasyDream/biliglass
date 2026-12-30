package dev.biliglass.gallery

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.GlassAvatar
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSettingsGroup
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.verticalScrollUnderBar
import dev.biliglass.designsystem.theme.BiliGlassTheme
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.ThemeOptions

class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val options = optionsFrom(intent)
        val barStyle = if (options.dark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        setContent {
            BiliGlassTheme(options) { ComponentGallery() }
        }
    }

    private fun optionsFrom(intent: Intent?): ThemeOptions {
        val dark = intent?.getStringExtra("theme")?.let { it == "dark" || it == "black" } ?: false
        val pureBlack = intent?.getStringExtra("theme") == "black"
        val largeFont = intent?.getBooleanExtra("largeFont", false) ?: false
        return ThemeOptions(
            dark = dark,
            pureBlack = pureBlack,
            textScale = if (largeFont) 1.3f else null,
        )
    }

    companion object {
        fun intent(context: Context, theme: String = "light", largeFont: Boolean = false): Intent =
            Intent(context, GalleryActivity::class.java)
                .putExtra("theme", theme)
                .putExtra("largeFont", largeFont)
    }
}

@Composable
fun ComponentGallery(modifier: Modifier = Modifier) {
    val colors = ExtendedTheme.colors
    val scroll = rememberScrollState()
    var enabled by remember { mutableStateOf(true) }
    var selectedChip by remember { mutableStateOf("推荐") }
    var menuOpen by remember { mutableStateOf(false) }
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            GlassTopBar(
                title = { Text("组件样板") },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.PlayArrow,
                        contentDescription = "播放",
                        onClick = {},
                    )
                },
                actions = {
                    Box {
                        GlassIconButton(
                            icon = BiliIcons.MoreVert,
                            contentDescription = "更多",
                            onClick = { menuOpen = true },
                        )
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(onClick = { menuOpen = false }) { Text("菜单项一") }
                            DropdownMenuItem(onClick = { menuOpen = false }) { Text("菜单项二") }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollUnderBar(scroll)
                .padding(padding)
                .padding(horizontal = Dimens.PageGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("标题 Title", style = TextStyles.display, color = colors.text)
            Text(
                "普通文字与 Mixed 中英文混排，长标题测试示例：这是一个用于验证两行截断和换行表现的很长很长的视频标题",
                style = TextStyles.body,
                color = colors.text,
            )
            Text("次级文字 12:34 · 1.2 万播放", style = TextStyles.caption, color = colors.textSecondary)

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassAvatar(initials = "玻", size = 44.dp)
                GlassAvatar(initials = "璃", size = 32.dp, color = colors.warning)
                Spacer(Modifier.weight(1f))
                GlassSwitch(checked = enabled, onCheckedChange = { enabled = it })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassButton(text = "主要操作", onClick = {}, prominent = true)
                GlassButton(text = "次要操作", onClick = {}, prominent = false)
                GlassChip(text = "已选", selected = selectedChip == "已选", onClick = { selectedChip = "已选" })
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF4F8CFF), Color(0xFF9B6BFF), Color(0xFFFF8FB1)),
                            ),
                            Corners.md,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(48.dp),
                    )
                }
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("图片与卡片", style = TextStyles.videoTitle, color = colors.text)
                    Text("卡片内容与次级说明", style = TextStyles.caption, color = colors.textSecondary)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip("推荐", selected = selectedChip == "推荐", onClick = { selectedChip = "推荐" })
                GlassChip("热门", selected = selectedChip == "热门", onClick = { selectedChip = "热门" })
                GlassChip("直播", selected = selectedChip == "直播", onClick = { selectedChip = "直播" })
            }

            GlassSettingsGroup(title = "设置分组") {
                GlassSettingsRow(
                    title = "设置项标题",
                    subtitle = "说明文字，验证多行与最小 52 dp 行高",
                    leading = { Box(Modifier.size(28.dp).clip(CircleShape).background(colors.accent.copy(alpha = 0.2f))) },
                    trailing = { GlassSwitch(checked = enabled, onCheckedChange = { enabled = it }) },
                    showDivider = true,
                )
                GlassSettingsRow(
                    title = "另一项设置",
                    trailing = { Text("默认", style = TextStyles.caption, color = colors.textSecondary) },
                    onClick = {},
                )
            }
            Spacer(Modifier.height(120.dp))
        }
    }
}
