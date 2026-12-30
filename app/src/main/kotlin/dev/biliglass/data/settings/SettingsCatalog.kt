package dev.biliglass.data.settings

import dev.biliglass.data.storage.PreferenceKeys

enum class SettingsSection(val id: String, val title: String) {
    Appearance("appearance", "外观"),
    Typography("typography", "字体与显示"),
    Navigation("navigation", "首页与导航"),
    Playback("playback", "播放"),
    Danmaku("danmaku", "弹幕"),
    Network("network", "网络"),
    Privacy("privacy", "隐私与过滤"),
    Storage("storage", "存储与备份"),
    Diagnostics("diagnostics", "日志与关于"),
}

enum class SettingControl {
    Toggle,
    Choice,
    Slider,
    Number,
    Text,
    TabOrder,
    HomeTabOrder,
    Action,
}

data class SettingOption(val value: String, val label: String)

data class SettingsGroup(
    val id: String,
    val title: String,
    val sections: List<SettingsSection>,
)

data class SettingEntry(
    val key: String,
    val section: SettingsSection,
    val title: String,
    val subtitle: String,
    val control: SettingControl,
    val aliases: List<String> = emptyList(),
    val options: List<SettingOption> = emptyList(),
    val min: Float = 0f,
    val max: Float = 1f,
    val step: Float = 0.05f,
    val nullable: Boolean = false,
    val parentKey: String? = null,
    val disabledWhenParentValues: Set<String> = emptySet(),
) {
    val searchText: String = buildString {
        append(title).append(' ').append(subtitle).append(' ').append(key)
        aliases.forEach { append(' ').append(it) }
    }.lowercase()

    fun enabledFor(values: Map<String, String?>): Boolean {
        val parent = parentKey ?: return true
        val value = values[parent]?.trim()?.lowercase() ?: return true
        return value !in disabledWhenParentValues
    }
}

/**
 * Single registry for settings UI, search and archive whitelists. Keys never change; all values
 * live in [dev.biliglass.data.storage.PreferencesStore].
 */
object SettingsCatalog {
    private val entries: List<SettingEntry> = buildList {
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_VISUAL_STYLE,
                section = SettingsSection.Appearance,
                title = "界面风格",
                subtitle = "系统柔光（状态栏渐进模糊与局部光感）或纯色极简",
                control = SettingControl.Choice,
                aliases = listOf("极简", "柔光", "澎湃", "HyperOS", "风格", "visual style"),
                options = listOf(
                    SettingOption("soft_light", "柔光"),
                    SettingOption("quiet", "极简"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_MODE,
                section = SettingsSection.Appearance,
                title = "主题模式",
                subtitle = "跟随系统、浅色或深色",
                control = SettingControl.Choice,
                aliases = listOf("深色", "浅色", "暗黑", "theme", "dark", "light"),
                options = listOf(
                    SettingOption("system", "跟随系统"),
                    SettingOption("light", "浅色"),
                    SettingOption("dark", "深色"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_DYNAMIC_COLOR,
                section = SettingsSection.Appearance,
                title = "动态取色",
                subtitle = "按系统壁纸调整主题强调色",
                control = SettingControl.Toggle,
                aliases = listOf("dynamic color", "material you", "动态色"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_PURE_BLACK,
                section = SettingsSection.Appearance,
                title = "纯黑背景",
                subtitle = "深色模式下使用 OLED 纯黑背景",
                control = SettingControl.Toggle,
                aliases = listOf("amoled", "oled", "pure black"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_TRANSLUCENT,
                section = SettingsSection.Appearance,
                title = "半透明表面",
                subtitle = "允许玻璃卡片与背景产生透叠",
                control = SettingControl.Toggle,
                aliases = listOf("透明", "translucent", "glass"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_REDUCE_MOTION,
                section = SettingsSection.Appearance,
                title = "减弱动效",
                subtitle = "减少弹簧与页面转场动画",
                control = SettingControl.Toggle,
                aliases = listOf("动画", "无障碍", "reduce motion"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DISPLAY_REFRESH_RATE,
                section = SettingsSection.Appearance,
                title = "刷新率策略",
                subtitle = "跟随系统、高刷新率或标准刷新率",
                control = SettingControl.Choice,
                aliases = listOf("refreshRate", "高刷新率", "120Hz"),
                options = listOf(
                    SettingOption("system", "跟随系统"),
                    SettingOption("high", "高刷新率"),
                    SettingOption("standard", "标准刷新率"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DISPLAY_VIBRATION,
                section = SettingsSection.Appearance,
                title = "触感震动",
                subtitle = "交互操作提供轻微震动反馈",
                control = SettingControl.Toggle,
                aliases = listOf("vibrate", "震动"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_TEXT_SCALE,
                section = SettingsSection.Typography,
                title = "字体大小",
                subtitle = "0.8x 到 2.0x，跟随系统时使用默认值",
                control = SettingControl.Slider,
                aliases = listOf("字号", "字体缩放", "font scale", "textScale", "uiScale"),
                min = 0.8f,
                max = 2.0f,
                step = 0.05f,
                nullable = true,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.THEME_FONT_WEIGHT,
                section = SettingsSection.Typography,
                title = "字重",
                subtitle = "300 到 700，数值越大越粗",
                control = SettingControl.Slider,
                aliases = listOf("字体粗细", "font weight", "appFontWeightV2"),
                min = 300f,
                max = 700f,
                step = 100f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DISPLAY_CARD_WIDTH,
                section = SettingsSection.Typography,
                title = "卡片宽度",
                subtitle = "0 为自适应，最大 720 dp",
                control = SettingControl.Slider,
                aliases = listOf("smallCardWidth", "recommendCardWidth", "列宽"),
                min = 0f,
                max = 720f,
                step = 10f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FONT_CUSTOM_FAMILY,
                section = SettingsSection.Typography,
                title = "自定义字体名称",
                subtitle = "在字体管理中导入并选择，或通过归档导入恢复",
                control = SettingControl.Text,
                aliases = listOf("字体", "appFont", "font family"),
            ),
        )
        add(
            SettingEntry(
                key = "action.font_manage",
                section = SettingsSection.Typography,
                title = "字体管理",
                subtitle = "导入、选择或删除本地 TTF / OTF / TTC 字体文件",
                control = SettingControl.Action,
                aliases = listOf("字体管理", "导入字体", "删除字体", "font manager", "ttf", "otf", "ttc"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_STYLE,
                section = SettingsSection.Navigation,
                title = "导航样式",
                subtitle = "自动、底部栏或侧边栏",
                control = SettingControl.Choice,
                aliases = listOf("底栏", "侧栏", "navigation", "useSideBar"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("bottom_bar", "底部导航"),
                    SettingOption("rail", "侧边导航"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_ROOT_TAB,
                section = SettingsSection.Navigation,
                title = "默认首页",
                subtitle = "应用启动时显示的根标签",
                control = SettingControl.Choice,
                aliases = listOf("默认页", "default tab", "root tab"),
                options = listOf(
                    SettingOption("home", "首页"),
                    SettingOption("live", "直播"),
                    SettingOption("dynamics", "动态"),
                    SettingOption("mine", "我的"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_HOME_TAB,
                section = SettingsSection.Navigation,
                title = "首页默认频道",
                subtitle = "推荐、热门、分区、番剧或影视",
                control = SettingControl.Choice,
                aliases = listOf("默认频道", "home tab"),
                options = listOf(
                    SettingOption("recommend", "推荐"),
                    SettingOption("hot", "热门"),
                    SettingOption("category", "分区"),
                    SettingOption("bangumi", "番剧"),
                    SettingOption("cinema", "影视"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_HOME_TAB_ORDER,
                section = SettingsSection.Navigation,
                title = "首页频道排序与隐藏",
                subtitle = "调整推荐、热门、分区、番剧、影视的顺序与显隐",
                control = SettingControl.HomeTabOrder,
                aliases = listOf("homeTabSort", "首页排序", "首页频道", "隐藏频道"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_RECOMMEND_SOURCE,
                section = SettingsSection.Navigation,
                title = "推荐来源",
                subtitle = "Web、桌面端或 App 推荐接口",
                control = SettingControl.Choice,
                aliases = listOf("推荐接口", "rcmd source", "recommend source"),
                options = listOf(
                    SettingOption("web", "Web 端"),
                    SettingOption("desktop", "桌面端"),
                    SettingOption("app", "App 端"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NAV_ROOT_TAB_ORDER,
                section = SettingsSection.Navigation,
                title = "标签排序与隐藏",
                subtitle = "调整首页、直播、动态、我的的显示顺序与可见性",
                control = SettingControl.TabOrder,
                aliases = listOf("tab 排序", "导航排序", "navBarSort", "hideTabBar"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_QUALITY,
                section = SettingsSection.Playback,
                title = "默认画质",
                subtitle = "优先请求所选画质，实际清晰度取决于片源与账号权限",
                control = SettingControl.Choice,
                aliases = listOf("清晰度", "play_quality", "qn"),
                options = dev.biliglass.data.storage.PlaybackQuality.entries.map { SettingOption(it.stableKey, it.label) },
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_CODEC,
                section = SettingsSection.Playback,
                title = "编码偏好",
                subtitle = "自动、AVC、HEVC 或 AV1",
                control = SettingControl.Choice,
                aliases = listOf("解码", "preferCodecs", "h264", "h265"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("avc", "AVC / H.264"),
                    SettingOption("hevc", "HEVC / H.265"),
                    SettingOption("av1", "AV1"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_PREFER_DASH,
                section = SettingsSection.Playback,
                title = "优先 DASH",
                subtitle = "可用时优先选择 DASH 流",
                control = SettingControl.Toggle,
                aliases = listOf("dash"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_AUTO_NEXT,
                section = SettingsSection.Playback,
                title = "自动播下一集",
                subtitle = "播放结束后继续下一分 P 或合集",
                control = SettingControl.Toggle,
                aliases = listOf("连播", "autoPlayEnable", "auto_play"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_REMEMBER_PROGRESS,
                section = SettingsSection.Playback,
                title = "记忆播放进度",
                subtitle = "重新进入视频时从上次位置继续",
                control = SettingControl.Toggle,
                aliases = listOf("续播", "remember progress"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_SPEED,
                section = SettingsSection.Playback,
                title = "默认倍速",
                subtitle = "0.25x 到 4.0x",
                control = SettingControl.Slider,
                aliases = listOf("播放速度", "playSpeedDefault"),
                min = 0.25f,
                max = 4.0f,
                step = 0.25f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_LONG_PRESS_SPEED,
                section = SettingsSection.Playback,
                title = "长按倍速",
                subtitle = "1.0x 到 4.0x",
                control = SettingControl.Slider,
                aliases = listOf("长按加速", "longPressSpeedDefault"),
                min = 1.0f,
                max = 4.0f,
                step = 0.25f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_GESTURE_SEEK,
                section = SettingsSection.Playback,
                title = "手势调节",
                subtitle = "允许滑动调节进度、音量和亮度",
                control = SettingControl.Toggle,
                aliases = listOf("滑动", "gesture"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_AUTO_FULLSCREEN,
                section = SettingsSection.Playback,
                title = "自动全屏",
                subtitle = "开始播放时自动进入全屏",
                control = SettingControl.Toggle,
                aliases = listOf("enableAutoEnter"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_BACKGROUND_PLAY,
                section = SettingsSection.Playback,
                title = "后台播放",
                subtitle = "离开页面后继续播放声音",
                control = SettingControl.Toggle,
                aliases = listOf("后台", "enableBackgroundPlay"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_AUTO_PIP,
                section = SettingsSection.Playback,
                title = "自动画中画",
                subtitle = "离开视频时自动进入 PiP",
                control = SettingControl.Toggle,
                aliases = listOf("pip", "autoPiP"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_SLEEP_TIMER_MINUTES,
                section = SettingsSection.Playback,
                title = "定时关闭",
                subtitle = "0 表示关闭，最大 240 分钟",
                control = SettingControl.Number,
                aliases = listOf("睡眠定时", "sleep timer"),
                min = 0f,
                max = 240f,
                step = 1f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_HISTORY_PAUSED,
                section = SettingsSection.Playback,
                title = "暂停记录观看进度",
                subtitle = "开启后播放时不更新观看历史进度",
                control = SettingControl.Toggle,
                aliases = listOf("history paused", "暂停历史"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_VIDEO_QUALITY_CELLULAR,
                section = SettingsSection.Playback,
                title = "蜂窝默认画质",
                subtitle = "移动网络下的默认清晰度",
                control = SettingControl.Choice,
                aliases = listOf("defaultVideoQaCellular", "移动网络画质"),
                options = dev.biliglass.data.storage.PlaybackQuality.entries.map { SettingOption(it.stableKey, it.label) },
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_AUDIO_QUALITY,
                section = SettingsSection.Playback,
                title = "默认音频质量",
                subtitle = "自动、Hi-Res、杜比或 AAC 码率",
                control = SettingControl.Choice,
                aliases = listOf("defaultAudioQa", "音质"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("hires", "Hi-Res"),
                    SettingOption("dolby", "杜比全景声"),
                    SettingOption("192k", "192K"),
                    SettingOption("132k", "132K"),
                    SettingOption("64k", "64K"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_AUDIO_QUALITY_CELLULAR,
                section = SettingsSection.Playback,
                title = "蜂窝音频质量",
                subtitle = "移动网络下的默认音频质量",
                control = SettingControl.Choice,
                aliases = listOf("defaultAudioQaCellular", "移动音质"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("hires", "Hi-Res"),
                    SettingOption("192k", "192K"),
                    SettingOption("132k", "132K"),
                    SettingOption("64k", "64K"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_HARDWARE_DECODING,
                section = SettingsSection.Playback,
                title = "硬解模式",
                subtitle = "自动、硬解或软解",
                control = SettingControl.Choice,
                aliases = listOf("hardwareDecoding", "hardwareDecoding", "解码器"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("hw", "硬件解码"),
                    SettingOption("sw", "软件解码"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_CDN_SERVICE,
                section = SettingsSection.Playback,
                title = "CDN 调度",
                subtitle = "自动、PCDN 或 Bilibili 源站",
                control = SettingControl.Choice,
                aliases = listOf("CDNService", "cdn"),
                options = listOf(
                    SettingOption("auto", "自动"),
                    SettingOption("pcdn", "PCDN"),
                    SettingOption("bilibili", "Bilibili 源站"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_DISABLE_AUDIO_CDN,
                section = SettingsSection.Playback,
                title = "禁用音频 CDN 试听",
                subtitle = "优先使用完整音频流",
                control = SettingControl.Toggle,
                aliases = listOf("disableAudioCDN"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_BUFFER_SECONDS,
                section = SettingsSection.Playback,
                title = "播放缓冲秒数",
                subtitle = "0 到 120 秒",
                control = SettingControl.Slider,
                aliases = listOf("bufferSec"),
                min = 0f,
                max = 120f,
                step = 1f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_LIVE_BUFFER_SECONDS,
                section = SettingsSection.Playback,
                title = "直播缓冲秒数",
                subtitle = "0 到 120 秒",
                control = SettingControl.Slider,
                aliases = listOf("liveBufferSec"),
                min = 0f,
                max = 120f,
                step = 1f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_HORIZONTAL_SCREEN,
                section = SettingsSection.Playback,
                title = "默认横屏",
                subtitle = "进入视频时优先横屏显示",
                control = SettingControl.Toggle,
                aliases = listOf("horizontalScreen"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_GESTURE_REVERSE,
                section = SettingsSection.Playback,
                title = "反转全屏手势",
                subtitle = "交换左右滑动方向",
                control = SettingControl.Toggle,
                aliases = listOf("fullScreenGestureReverse"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_DOUBLE_TAP_SEEK,
                section = SettingsSection.Playback,
                title = "双击快进快退",
                subtitle = "双击屏幕两侧跳转进度",
                control = SettingControl.Toggle,
                aliases = listOf("enableQuickDouble"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PLAYBACK_SHOW_BATTERY,
                section = SettingsSection.Playback,
                title = "显示电量",
                subtitle = "播放器顶部显示剩余电量",
                control = SettingControl.Toggle,
                aliases = listOf("showBatteryLevel"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_ENABLED,
                section = SettingsSection.Danmaku,
                title = "显示弹幕",
                subtitle = "播放器默认是否绘制弹幕",
                control = SettingControl.Toggle,
                aliases = listOf("enableShowDanmaku", "弹幕开关"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_OPACITY,
                section = SettingsSection.Danmaku,
                title = "弹幕不透明度",
                subtitle = "0 到 1",
                control = SettingControl.Slider,
                aliases = listOf("danmakuOpacity"),
                min = 0f,
                max = 1f,
                step = 0.05f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_FONT_SCALE,
                section = SettingsSection.Danmaku,
                title = "弹幕字号",
                subtitle = "0.5x 到 2.0x",
                control = SettingControl.Slider,
                aliases = listOf("danmakuFontScale"),
                min = 0.5f,
                max = 2.0f,
                step = 0.05f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_SPEED_SECONDS,
                section = SettingsSection.Danmaku,
                title = "弹幕滚动时长",
                subtitle = "横穿屏幕的秒数，2 到 15",
                control = SettingControl.Slider,
                aliases = listOf("danmakuDuration"),
                min = 2f,
                max = 15f,
                step = 0.5f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_SHOW_AREA,
                section = SettingsSection.Danmaku,
                title = "弹幕显示区域",
                subtitle = "屏幕高度比例，0 到 1",
                control = SettingControl.Slider,
                aliases = listOf("danmakuShowArea"),
                min = 0f,
                max = 1f,
                step = 0.05f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_MERGE,
                section = SettingsSection.Danmaku,
                title = "合并重复弹幕",
                subtitle = "合并内容相同的弹幕",
                control = SettingControl.Toggle,
                aliases = listOf("mergeDanmaku"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DANMAKU_SHOW_VIP,
                section = SettingsSection.Danmaku,
                title = "显示高亮弹幕",
                subtitle = "显示 VIP 与彩色弹幕",
                control = SettingControl.Toggle,
                aliases = listOf("showVipDanmaku"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_RETRY_COUNT,
                section = SettingsSection.Network,
                title = "网络重试次数",
                subtitle = "0 到 5，仅用于只读请求",
                control = SettingControl.Number,
                aliases = listOf("retryCount", "重试"),
                min = 0f,
                max = 5f,
                step = 1f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_RETRY_DELAY_MS,
                section = SettingsSection.Network,
                title = "重试延迟",
                subtitle = "毫秒，0 到 5000",
                control = SettingControl.Number,
                aliases = listOf("retryDelay"),
                min = 0f,
                max = 5_000f,
                step = 100f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_PROXY_MODE,
                section = SettingsSection.Network,
                title = "代理模式",
                subtitle = "跟随系统、直连或手动代理",
                control = SettingControl.Choice,
                aliases = listOf("enableSystemProxy", "systemProxy"),
                options = listOf(
                    SettingOption("system", "跟随系统"),
                    SettingOption("direct", "直连"),
                    SettingOption("manual", "手动代理"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_PROXY_HOST,
                section = SettingsSection.Network,
                title = "代理主机",
                subtitle = "手动代理地址，例如 127.0.0.1",
                control = SettingControl.Text,
                aliases = listOf("systemProxyHost", "proxy"),
                parentKey = PreferenceKeys.NETWORK_PROXY_MODE,
                disabledWhenParentValues = setOf("system", "direct"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_PROXY_PORT,
                section = SettingsSection.Network,
                title = "代理端口",
                subtitle = "0 到 65535",
                control = SettingControl.Number,
                aliases = listOf("systemProxyPort"),
                min = 0f,
                max = 65_535f,
                step = 1f,
                parentKey = PreferenceKeys.NETWORK_PROXY_MODE,
                disabledWhenParentValues = setOf("system", "direct"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_HTTP2,
                section = SettingsSection.Network,
                title = "启用 HTTP/2",
                subtitle = "新请求池启用 HTTP/2（需重建连接）",
                control = SettingControl.Toggle,
                aliases = listOf("enableHttp2", "h2"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.NETWORK_CERTIFICATE_POLICY,
                section = SettingsSection.Network,
                title = "证书策略",
                subtitle = "严格校验或信任用户证书",
                control = SettingControl.Choice,
                aliases = listOf("badCertificateCallback", "tls", "https"),
                options = listOf(
                    SettingOption("strict", "严格校验"),
                    SettingOption("allow_user", "信任用户证书"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PRIVACY_SAVE_HISTORY,
                section = SettingsSection.Privacy,
                title = "记录观看历史",
                subtitle = "允许保存视频播放历史",
                control = SettingControl.Toggle,
                aliases = listOf("history", "历史记录"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PRIVACY_INCOGNITO,
                section = SettingsSection.Privacy,
                title = "无痕模式",
                subtitle = "不记录普通搜索与观看历史",
                control = SettingControl.Toggle,
                aliases = listOf("隐身", "incognito"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PRIVACY_SEARCH_HISTORY,
                section = SettingsSection.Privacy,
                title = "记录搜索历史",
                subtitle = "保存本地搜索关键词",
                control = SettingControl.Toggle,
                aliases = listOf("recordSearchHistory"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PRIVACY_PERSONALIZED_RECOMMEND,
                section = SettingsSection.Privacy,
                title = "个性化推荐",
                subtitle = "允许推荐流使用浏览与互动偏好",
                control = SettingControl.Toggle,
                aliases = listOf("推荐偏好", "personalized"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER,
                section = SettingsSection.Privacy,
                title = "离线文档提供器",
                subtitle = "允许系统文件入口读取已下载视频与离线清单（默认关闭）",
                control = SettingControl.Toggle,
                aliases = listOf(
                    "enableDocProvider",
                    "documents provider",
                    "document provider",
                    "文件管理器",
                    "三方应用",
                    "MT管理器",
                    "SAF",
                    "离线文档",
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DYNAMICS_DEFAULT_TAB,
                section = SettingsSection.Privacy,
                title = "动态默认分类",
                subtitle = "打开动态页时默认显示的动态分类",
                control = SettingControl.Choice,
                aliases = listOf("defaultDynamicType", "动态分类"),
                options = listOf(
                    SettingOption("all", "全部"),
                    SettingOption("video", "视频"),
                    SettingOption("article", "专栏"),
                    SettingOption("topic", "话题"),
                    SettingOption("pgc", "番剧"),
                    SettingOption("recommend", "推荐"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DYNAMICS_SHOW_INTERACTION,
                section = SettingsSection.Privacy,
                title = "显示动态互动栏",
                subtitle = "在动态卡片显示点赞、评论与转发按钮",
                control = SettingControl.Toggle,
                aliases = listOf("showDynInteraction"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.DYNAMICS_AUTO_REFRESH_MIN,
                section = SettingsSection.Privacy,
                title = "动态自动刷新间隔",
                subtitle = "分钟，0 表示关闭；最大 1440 分钟",
                control = SettingControl.Number,
                aliases = listOf("dynamicPeriod", "动态刷新"),
                min = 0f,
                max = 1440f,
                step = 1f,
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.COMMENT_SHOW_BY_DEFAULT,
                section = SettingsSection.Privacy,
                title = "默认展开评论",
                subtitle = "进入视频详情时自动展开评论区",
                control = SettingControl.Toggle,
                aliases = listOf("defaultShowComment"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.COMMENT_SORT_TYPE,
                section = SettingsSection.Privacy,
                title = "评论排序",
                subtitle = "热门或最新",
                control = SettingControl.Choice,
                aliases = listOf("replySortType"),
                options = listOf(
                    SettingOption("hot", "热门优先"),
                    SettingOption("time", "最新优先"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.REPLY_SORT_TYPE,
                section = SettingsSection.Privacy,
                title = "楼中楼排序",
                subtitle = "热门或最新",
                control = SettingControl.Choice,
                aliases = listOf("reply2SortType"),
                options = listOf(
                    SettingOption("hot", "热门优先"),
                    SettingOption("time", "最新优先"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.MESSAGE_GLOBAL_DND,
                section = SettingsSection.Privacy,
                title = "全局消息免打扰",
                subtitle = "开启后暂停所有消息提醒与私信推送",
                control = SettingControl.Toggle,
                aliases = listOf("msgDnd", "免打扰"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.MESSAGE_IM_PUSH,
                section = SettingsSection.Privacy,
                title = "私信推送",
                subtitle = "接收新私信时允许推送提醒",
                control = SettingControl.Toggle,
                aliases = listOf("setPushSs", "imPush"),
                parentKey = PreferenceKeys.MESSAGE_GLOBAL_DND,
                disabledWhenParentValues = setOf("true"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.MESSAGE_SHOW_SOURCE_BADGE,
                section = SettingsSection.Privacy,
                title = "显示未读来源角标",
                subtitle = "在消息分类上显示未读数量",
                control = SettingControl.Toggle,
                aliases = listOf("showMsgSourceBadge", "未读角标"),
            ),
        )
        data class MsgToggleSpec(val key: String, val title: String, val subtitle: String, val aliases: List<String>)
        listOf(
            MsgToggleSpec(PreferenceKeys.MESSAGE_NOTIFY_REPLIES, "回复我的通知", "有人回复你的评论或动态时提醒", listOf("msgNotifyReplies", "回复消息")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_NOTIFY_MENTIONS, "提到我的通知", "有人在内容中 @你时提醒", listOf("msgNotifyMentions", "@我的")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_NOTIFY_LIKES, "收到的赞通知", "你的内容被点赞时提醒", listOf("msgNotifyLikes", "disableLikeMsg")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_NOTIFY_SYSTEM, "系统通知", "账号、活动与系统公告提醒", listOf("msgNotifySystem", "系统消息")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_NOTIFY_WHISPERS, "私信通知", "收到新的私信会话消息时提醒", listOf("msgNotifyWhispers", "私信提醒")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_SOUND, "消息提示音", "新消息到达时播放提示音", listOf("msgSound", "声音")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_VIBRATION, "消息震动", "新消息到达时触发震动", listOf("msgVibration", "震动")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_SHOW_UNFOLLOWED, "显示未关注人私信", "关闭后折叠未关注人的私信会话", listOf("msgShowUnfollowed")),
            MsgToggleSpec(PreferenceKeys.MESSAGE_AUTO_DOWNLOAD_IMAGES, "自动下载私信图片", "默认关闭以节省移动网络流量", listOf("msgAutoDownloadImages")),
        ).forEach { spec ->
            add(
                SettingEntry(
                    key = spec.key,
                    section = SettingsSection.Privacy,
                    title = spec.title,
                    subtitle = spec.subtitle,
                    control = SettingControl.Toggle,
                    aliases = spec.aliases,
                    parentKey = PreferenceKeys.MESSAGE_GLOBAL_DND,
                    disabledWhenParentValues = setOf("true"),
                ),
            )
        }
        add(
            SettingEntry(
                key = PreferenceKeys.LINK_UNKNOWN_POLICY,
                section = SettingsSection.Privacy,
                title = "未知链接打开方式",
                subtitle = "站外或无法识别的链接使用内置网页或系统浏览器",
                control = SettingControl.Choice,
                aliases = listOf("unknownLinkPolicy", "外链", "浏览器"),
                options = listOf(
                    SettingOption("web", "内置受控网页"),
                    SettingOption("browser", "系统浏览器"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = "action.message_settings",
                section = SettingsSection.Privacy,
                title = "消息与私信设置",
                subtitle = "通知类别、未关注人消息、图片下载、声音震动与屏蔽关键词",
                control = SettingControl.Action,
                aliases = listOf("消息", "私信", "免打扰", "屏蔽", "通知"),
            ),
        )
        add(
            SettingEntry(
                key = "discovery_filter_settings",
                section = SettingsSection.Privacy,
                title = "内容过滤",
                subtitle = "启用过滤、最短时长、播放量与屏蔽设置",
                control = SettingControl.Action,
                aliases = listOf("内容过滤", "过滤设置", "屏蔽规则", "discovery filter", "filter settings"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_DEFAULT,
                section = SettingsSection.Privacy,
                title = "推荐过滤默认",
                subtitle = "不过滤、基础过滤或严格过滤",
                control = SettingControl.Choice,
                aliases = listOf("filter", "recommend filter"),
                options = listOf(
                    SettingOption("off", "不过滤"),
                    SettingOption("basic", "基础过滤"),
                    SettingOption("strict", "严格过滤"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_BLOCK_WORDS,
                section = SettingsSection.Privacy,
                title = "推荐屏蔽词",
                subtitle = "用逗号或换行分隔",
                control = SettingControl.Text,
                aliases = listOf("banWordForRecommend", "banWordForRcmd", "关键词屏蔽"),
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_BAN_REGEX,
                section = SettingsSection.Privacy,
                title = "推荐过滤正则",
                subtitle = "可选正则表达式，非法表达式会被拒绝",
                control = SettingControl.Text,
                aliases = listOf("banRegex", "过滤正则"),
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_MIN_DURATION,
                section = SettingsSection.Privacy,
                title = "最短视频时长",
                subtitle = "秒，0 表示不限",
                control = SettingControl.Number,
                aliases = listOf("minDurationForRcmd"),
                min = 0f,
                max = 86_400f,
                step = 1f,
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_MIN_PLAY,
                section = SettingsSection.Privacy,
                title = "最低播放量",
                subtitle = "0 表示不限",
                control = SettingControl.Number,
                aliases = listOf("minPlayForRcmd"),
                min = 0f,
                max = 1_000_000_000f,
                step = 1000f,
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_MIN_LIKE_RATIO,
                section = SettingsSection.Privacy,
                title = "最低点赞比例",
                subtitle = "百分比，0 到 100",
                control = SettingControl.Slider,
                aliases = listOf("minLikeRatioForRecommend"),
                min = 0f,
                max = 100f,
                step = 1f,
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_EXEMPT_FOLLOWED,
                section = SettingsSection.Privacy,
                title = "关注内容豁免过滤",
                subtitle = "已关注 UP 主的视频不应用推荐过滤",
                control = SettingControl.Toggle,
                aliases = listOf("exemptFilterForFollowed"),
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.FILTER_APPLY_RELATED,
                section = SettingsSection.Privacy,
                title = "相关推荐应用过滤",
                subtitle = "详情页相关推荐同样应用过滤规则",
                control = SettingControl.Toggle,
                aliases = listOf("applyFilterToRelatedVideos"),
                parentKey = PreferenceKeys.FILTER_DEFAULT,
                disabledWhenParentValues = setOf("off"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.STORAGE_CACHE_LIMIT_MB,
                section = SettingsSection.Storage,
                title = "缓存上限",
                subtitle = "64 到 8192 MiB",
                control = SettingControl.Number,
                aliases = listOf("maxCacheSize", "缓存清理"),
                min = 64f,
                max = 8192f,
                step = 64f,
            ),
        )
        add(
            SettingEntry(
                key = "action.archive_export",
                section = SettingsSection.Storage,
                title = "导出设置归档",
                subtitle = "生成 ZIP 归档（默认不含账号凭据）",
                control = SettingControl.Action,
                aliases = listOf("备份", "export", "config archive"),
            ),
        )
        add(
            SettingEntry(
                key = "action.archive_import",
                section = SettingsSection.Storage,
                title = "导入设置归档",
                subtitle = "预览冲突后选择保留本地或覆盖",
                control = SettingControl.Action,
                aliases = listOf("恢复", "import", "restore"),
            ),
        )
        add(
            SettingEntry(
                key = "action.webdav",
                section = SettingsSection.Storage,
                title = "WebDAV 备份",
                subtitle = "配置远端目录、测试连接、上传与下载",
                control = SettingControl.Action,
                aliases = listOf("webdav", "云备份", "远程备份"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.LOGGING_ENABLED,
                section = SettingsSection.Diagnostics,
                title = "记录诊断日志",
                subtitle = "仅保存脱敏后的内存环形日志",
                control = SettingControl.Toggle,
                aliases = listOf("enableLog", "日志"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.LOGGING_LEVEL,
                section = SettingsSection.Diagnostics,
                title = "日志级别",
                subtitle = "错误、警告、信息或调试",
                control = SettingControl.Choice,
                aliases = listOf("log level"),
                options = listOf(
                    SettingOption("error", "错误"),
                    SettingOption("warn", "警告"),
                    SettingOption("info", "信息"),
                    SettingOption("debug", "调试"),
                ),
            ),
        )
        add(
            SettingEntry(
                key = "action.logs",
                section = SettingsSection.Diagnostics,
                title = "诊断日志",
                subtitle = "查看、清空与复制脱敏日志",
                control = SettingControl.Action,
                aliases = listOf("logs", "日志查看"),
            ),
        )
        add(
            SettingEntry(
                key = "action.speed_test",
                section = SettingsSection.Diagnostics,
                title = "网络测速",
                subtitle = "测量 API/CDN 延迟与吞吐，可随时取消",
                control = SettingControl.Action,
                aliases = listOf("speed", "测速"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.ABOUT_AUTO_UPDATE,
                section = SettingsSection.Diagnostics,
                title = "启动时检查更新",
                subtitle = "只检查版本信息，不会自动安装",
                control = SettingControl.Toggle,
                aliases = listOf("autoUpdate"),
            ),
        )
        add(
            SettingEntry(
                key = PreferenceKeys.ABOUT_UPDATE_URL,
                section = SettingsSection.Diagnostics,
                title = "更新检查地址",
                subtitle = "GitHub Release API 或自定义 JSON 地址；留空使用默认发布页",
                control = SettingControl.Text,
                aliases = listOf("update", "release", "自定义更新源"),
            ),
        )
        add(
            SettingEntry(
                key = "action.about",
                section = SettingsSection.Diagnostics,
                title = "关于 BiliGlass",
                subtitle = "版本、离线更新检查与项目信息",
                control = SettingControl.Action,
                aliases = listOf("about", "版本", "许可证"),
            ),
        )
    }

    fun all(): List<SettingEntry> = entries

    fun groups(): List<SettingsGroup> = listOf(
        SettingsGroup(
            id = "ui_navigation",
            title = "界面与导航",
            sections = listOf(
                SettingsSection.Appearance,
                SettingsSection.Typography,
                SettingsSection.Navigation,
            ),
        ),
        SettingsGroup(
            id = "playback_network",
            title = "播放与网络",
            sections = listOf(
                SettingsSection.Playback,
                SettingsSection.Danmaku,
                SettingsSection.Network,
            ),
        ),
        SettingsGroup(
            id = "privacy_data",
            title = "隐私与数据",
            sections = listOf(
                SettingsSection.Privacy,
                SettingsSection.Storage,
                SettingsSection.Diagnostics,
            ),
        ),
    )

    fun forSection(section: SettingsSection): List<SettingEntry> =
        entries.filter { it.section == section }

    fun find(key: String): SettingEntry? = entries.firstOrNull { it.key == key }

    /** Matches title, subtitle, stable key and aliases; blank query returns every entry. */
    fun search(query: String): List<SettingEntry> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return entries
        val tokens = needle.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return entries.filter { entry -> tokens.all { token -> entry.searchText.contains(token) } }
    }

    fun sectionsWith(entries: List<SettingEntry>): List<Pair<SettingsSection, List<SettingEntry>>> =
        SettingsSection.entries.mapNotNull { section ->
            entries.filter { it.section == section }.takeIf { it.isNotEmpty() }?.let { section to it }
        }
}
