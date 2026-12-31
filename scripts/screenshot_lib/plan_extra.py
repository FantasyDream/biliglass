#!/usr/bin/env python3
"""BiliGlass 补充 UI 状态采集计划（2026-12-26 全量索引之后新增或缺失的界面）。

可恢复：所有截图都经 screenshot_lib.capture.capture_state 落盘；
每个阶段和每个状态独立容错，失败只打印 ERR，不中断后续阶段。
"""

import re

from . import capture as b

capture_state = b.capture_state

SELF_MID = b.SELF_MID
SAMPLES = {
    'chapters': 'BV17WZ4YsEiX',
    'player': 'BV1G8UDzvEcR',
    'vertical': 'BV13RSjz5EmB',
}


def snap(name, desc, require=None, timeout=8.0, wait=0.0):
    if wait:
        b.sleep(wait)
    print(f'STATE {name} | {desc}')
    capture_state(name, desc, require=require, timeout=timeout, skip_existing=(not b.FORCE))


def safe(label, fn):
    try:
        return fn()
    except Exception as exc:
        b.log_error(label, exc)
        return None


def list_scroll_down(times=1, wait=0.8):
    for _ in range(times):
        b.swipe(540, 1750, 540, 650, 450, wait)


def list_scroll_up(times=1, wait=0.8):
    for _ in range(times):
        b.swipe(540, 650, 540, 1750, 450, wait)


def scroll_find_text(target, exact=True, max_scrolls=8, direction='down', ymin=180, ymax=2150):
    for _ in range(max_scrolls):
        node = b.find_node(target, role='text', exact=exact, ymin=ymin, ymax=ymax)
        if node:
            return node
        if direction == 'down':
            list_scroll_down(1, 0.65)
        else:
            list_scroll_up(1, 0.65)
    return b.find_node(target, role='text', exact=exact, ymin=ymin, ymax=ymax)


def raw_nodes():
    root = b.dump_xml()
    out = []
    if root is None:
        return out
    for n in root.iter('node'):
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', n.attrib.get('bounds', ''))
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        out.append({
            'text': n.attrib.get('text', ''),
            'desc': n.attrib.get('content-desc', ''),
            'checkable': n.attrib.get('checkable') == 'true',
            'checked': n.attrib.get('checked') == 'true',
            'bounds': (x1, y1, x2, y2),
            'center': ((x1 + x2) // 2, (y1 + y2) // 2),
        })
    return out


def raw_toggle_near(title_node):
    nodes = [n for n in raw_nodes() if n['checkable']]
    if not nodes:
        return None
    ty = title_node['center'][1]
    close = [n for n in nodes if abs(n['center'][1] - ty) <= 130]
    if not close:
        close = [n for n in nodes if title_node['bounds'][1] - 50 <= n['center'][1] <= title_node['bounds'][3] + 170]
    if not close:
        return None
    return min(close, key=lambda n: abs(n['center'][1] - ty))


def find_toggle_and_title(title, max_scrolls=8, direction='down'):
    node = scroll_find_text(title, max_scrolls=max_scrolls, direction=direction, ymax=2220)
    if not node:
        return None, None
    return node, raw_toggle_near(node)


def set_toggle(title, want, max_scrolls=8, direction='down'):
    node, sw = find_toggle_and_title(title, max_scrolls=max_scrolls, direction=direction)
    if not node:
        raise RuntimeError(f'toggle row not found: {title}')
    for _ in range(3):
        if sw is not None and sw['checked'] == want:
            return
        if sw is not None:
            b.tap_node({'center': sw['center']}, f'toggle {title}', wait=0.75)
        else:
            # Compose Switch 在部分节点只暴露 checkable 边框，退化为点击整行右侧开关区域。
            x = 955
            y = min(max(node['center'][1] + 32, 240), 2180)
            b.tap_xy(x, y, wait=0.75)
        node, sw = find_toggle_and_title(title, max_scrolls=2, direction='up')
    if sw is not None and sw['checked'] != want:
        raise RuntimeError(f'toggle {title} did not reach {want}')


def row_value(title):
    node = b.find_node(title, role='text', exact=True)
    if not node:
        return None
    cands = []
    for n in b.parse_nodes():
        txt = n['text'].strip()
        if not txt or n['center'][1] == node['center'][1] and n['center'][0] == node['center'][0]:
            continue
        if n['center'][0] > 580 and abs(n['center'][1] - node['center'][1]) <= 75:
            cands.append(n)
    if not cands:
        return None
    return min(cands, key=lambda n: abs(n['center'][1] - node['center'][1]))['text'].strip()


def tap_text_last(label, wait=0.8):
    matches = [n for n in b.parse_nodes() if n['text'].strip() == label]
    if not matches:
        raise RuntimeError(f'text not found: {label}')
    node = max(matches, key=lambda n: n['center'][1])
    b.tap_node(node, f'text:{label}', wait=wait)


def open_settings_section(name):
    b.ensure_app(2.0)
    b.deeplink('bilibili://settings', wait=3.0)
    node = scroll_find_text(name, max_scrolls=5, direction='up')
    if not node:
        b.deeplink('bilibili://settings', wait=2.0)
        node = scroll_find_text(name, max_scrolls=5, direction='down')
    if not node:
        raise RuntimeError(f'settings section not found: {name}')
    b.tap_node(node, f'section {name}', wait=1.4)


def open_video(bvid, wait=6.0):
    b.ensure_app(2.0)
    b.deeplink(f'bilibili://video/{bvid}', wait=wait)
    if not b.find_node('video_detail', role='rid', exact=True):
        b.sleep(1.8)


def video_show_controls():
    for _ in range(3):
        if b.find_node('更多', role='desc', exact=True, ymin=80, ymax=360):
            return True
        # 避开中央的播放 / 暂停按钮。
        b.tap_xy(260, 405, wait=0.55)
    return bool(b.find_node('更多', role='desc', exact=True, ymin=80, ymax=360))


def player_open_settings():
    from .plan_main import open_player_settings

    open_player_settings()


def player_close_all():
    panel_titles = (
        '播放设置', '进度条', '播放工具', '高级设置', '字幕与弹幕', '播放倍速',
        '画质与编码', '音轨', '字幕与语言', '播放器音量', '定时关闭', '播放顺序', '播放导航',
        '时间跳转与区间', '底栏布局',
    )
    for _ in range(4):
        close = b.find_node('关闭', role='desc', exact=True)
        if close:
            b.tap_node(close, 'close panel', wait=0.65)
            return
        if not any(b.find_node(t, role='text', exact=True) for t in panel_titles):
            return
        b.back(1, 0.6)


def player_open_sub(label):
    player_open_settings()
    for _ in range(5):
        node = b.find_node(label, role='text', exact=True, ymin=150, ymax=2250)
        if node:
            b.tap_node(node, f'player sub {label}', wait=1.0)
            return
        list_scroll_down(1, 0.65)
    raise RuntimeError(f'player menu item missing: {label}')


def video_scroll_up(times):
    # 滑动起点要低于播放器，避免触发亮度和音量手势。
    for _ in range(times):
        b.swipe(540, 1000, 540, 2070, 360, 0.5)


def detail_more_menu():
    node = b.find_node('更多操作', role='desc', exact=True, ymin=700, ymax=2020)
    if not node:
        video_scroll_up(3)
        node = b.find_node('更多操作', role='desc', exact=True, ymin=700, ymax=2020)
    if not node:
        raise RuntimeError('detail more action missing')
    b.tap_node(node, 'detail more', wait=1.0)


def dismiss_text(*labels):
    for label in labels:
        node = b.find_node(label, role='text', exact=True)
        if node:
            b.tap_node(node, f'dismiss {label}', wait=0.7)
            return True
    b.back(1, 0.7)
    return False


def open_timeline_from_detail():
    detail_more_menu()
    node = b.find_node('时间轴', role='text', exact=True)
    if not node:
        raise RuntimeError('timeline entry missing in detail menu')
    b.tap_node(node, 'detail timeline', wait=1.0)
    if not b.wait_text('播放导航', timeout=4.0, role='text', exact=True):
        raise RuntimeError('timeline dialog not visible')


def select_space_tab(label):
    for _ in range(12):
        for n in b.parse_nodes():
            if n['text'].strip() == label and 900 <= n['center'][1] <= 1080:
                b.tap_node(n, f'space tab {label}', wait=2.8)
                return
        b.swipe(960, 995, 180, 995, 500, 0.7)
    raise RuntimeError(f'space tab not visible: {label}')


def stage_settings_visual():
    print('== stage settings visual ==')

    def appearance_toggles():
        open_settings_section('外观')
        snap('201-settings-appearance-top', '设置 · 外观 · 界面风格与纯黑/半透明/减弱动效入口')

        set_toggle('纯黑背景', True)
        snap('202-settings-pure-black-on', '设置 · 外观 · 纯黑背景开启')
        try:
            b.deeplink('bilibili://root', wait=2.6)
            snap('203-home-pure-black', '首页 · 推荐 · 纯黑背景（深色）')
            open_video(SAMPLES['chapters'], wait=5.0)
            snap('204-video-pure-black', '视频详情 · 纯黑背景（深色）')
        finally:
            open_settings_section('外观')
            set_toggle('纯黑背景', False)

        set_toggle('半透明表面', True)
        snap('205-settings-translucent-on', '设置 · 外观 · 半透明表面开启')
        try:
            b.deeplink('bilibili://root', wait=2.6)
            snap('206-home-translucent', '首页 · 推荐 · 半透明表面')
        finally:
            open_settings_section('外观')
            set_toggle('半透明表面', False)

        set_toggle('减弱动效', True)
        snap('207-settings-reduce-motion-on', '设置 · 外观 · 减弱动效开启')
        set_toggle('减弱动效', False)

        # 界面风格菜单（柔光/极简）此前索引未覆盖
        node = b.find_node('界面风格', role='text', exact=True)
        if node:
            b.tap_node(node, '界面风格', wait=0.7)
            snap('208-settings-visual-style-menu', '设置 · 外观 · 界面风格菜单（柔光/极简）')
            b.back(1, 0.6)

    safe('settings:visual', appearance_toggles)

    def navigation_style():
        open_settings_section('首页与导航')
        original = row_value('导航样式') or '自动'
        print('nav style original:', original)
        node = b.find_node('导航样式', role='text', exact=True)
        if not node:
            raise RuntimeError('导航样式 row missing')
        b.tap_node(node, '导航样式', wait=0.8)
        snap('209-settings-nav-style-menu-new', '设置 · 首页与导航 · 导航样式菜单（自动/底部导航/侧边导航）')
        for option, name, desc in [
            ('侧边导航', '210-home-nav-rail', '首页 · 推荐 · 侧边导航样式'),
            ('底部导航', '211-home-nav-bottom', '首页 · 推荐 · 底部导航样式'),
        ]:
            safe('settings:nav-' + option, lambda opt=option, n=name, d=desc: (
                tap_text_last(opt, wait=0.8),
                b.deeplink('bilibili://root', wait=2.6),
                snap(n, d),
                open_settings_section('首页与导航'),
                b.tap_node(b.find_node('导航样式', role='text', exact=True), '导航样式', wait=0.8),
            ))
        try:
            tap_text_last(original if original in ('自动', '底部导航', '侧边导航') else '自动', wait=0.8)
        except Exception as exc:
            b.log_error('settings:nav-restore', exc)
        b.deeplink('bilibili://root', wait=2.2)

    safe('settings:navigation-style', navigation_style)


def stage_video_extra():
    print('== stage video chapters / timeline / sponsor ==')

    def chapters_player():
        b.ensure_app(2.0)
        open_video(SAMPLES['chapters'], wait=6.0)
        video_show_controls()
        snap('220-video-player-top-actions-chapters', '视频详情 · 控制层显示（章节条/画中画入口/投屏/发弹幕）')
        b.sleep(4.8)
        snap('221-video-chapters-persistent-hidden', '视频详情 · 控件收起后常驻章节条与进度线')

        # 展开标题后查看分段/章节/AI 摘要
        node = b.find_node('更多', role='text', exact=True, ymin=700, ymax=1000)
        if node:
            b.tap_node(node, 'expand title', wait=1.0)
        # 展开简介的区块顺序是：AI 摘要 → 视频章节 → 视频分段 → … → 空降助手；
        # 单次向下滚动逐屏检查，避免为寻找后面的区块先滚过前面区块。
        wanted = [
            ('AI 视频总结', 'ai', '224-video-overview-ai-summary', '视频详情 · 展开简介 · AI 视频总结'),
            ('视频章节', 'chapters', '223-video-overview-chapters-panel', '视频详情 · 展开简介 · 视频章节列表'),
            ('视频分段', 'points', '222-video-overview-viewpoints-panel', '视频详情 · 展开简介 · 视频分段列表'),
            ('空降助手', 'sponsor', '225-video-sponsor-panel', '视频详情 · 空降助手面板（片段/投票/提交入口）'),
        ]
        seen = set()
        for _ in range(10):
            texts = b.ui_texts()
            for label, key, name, desc in wanted:
                if key not in seen and any(label in t for t in texts):
                    snap(name, desc)
                    seen.add(key)
            if len(seen) == len(wanted):
                break
            list_scroll_down(1, 0.75)

        video_scroll_up(8)
        detail_more_menu()
        snap('226-video-detail-more-menu-new', '视频详情 · 更多操作菜单（新布局）')
        node = b.find_node('提交空降片段', role='text', exact=True)
        if node:
            b.tap_node(node, '提交空降片段', wait=0.8)
            snap('227-sponsor-submit-dialog', '提交空降片段 · 默认类别与起止秒数')
            cat = b.find_node('片头', role='text', exact=True)
            if cat:
                b.tap_node(cat, 'category 片头', wait=0.5)
                snap('228-sponsor-submit-category-selected', '提交空降片段 · 选择片头类别')
            dismiss_text('取消')
        else:
            print('ERR [sponsor-submit] 提交空降片段入口未出现')
        # 笔记入口在更多菜单中位于屏幕裁切区，尝试但允许失败
        try:
            detail_more_menu()
            notes = b.find_node('查看笔记', role='text', exact=True)
            if not notes:
                list_scroll_down(1, 0.5)
                notes = b.find_node('查看笔记', role='text', exact=True)
            if not notes:
                raise RuntimeError('查看笔记入口被更多菜单裁切，未出现在可访问节点树中')
            b.tap_node(notes, '查看笔记', wait=2.2)
            snap('229-video-notes-dialog', '视频笔记弹层（列表/空态/开始记笔记）')
            b.back(1, 0.8)
        except Exception as exc:
            b.log_error('video:notes', exc)

    safe('video:chapters-sponsor', chapters_player)

    def timeline_menu():
        open_video(SAMPLES['chapters'], wait=5.5)
        open_timeline_from_detail()
        snap('230-timeline-menu-time-axis', '播放导航 · 时间轴（高能片段与区间入口）')
        try:
            tabs = [n for n in b.parse_nodes() if n['text'].strip() == '章节']
            if tabs:
                b.tap_node(min(tabs, key=lambda n: n['center'][1]), 'timeline tab 章节', wait=0.8)
                snap('231-timeline-menu-chapters', '播放导航 · 章节列表')
            tabs = [n for n in b.parse_nodes() if n['text'].strip() == '时间轴']
            if tabs:
                b.tap_node(min(tabs, key=lambda n: n['center'][1]), 'timeline tab 时间轴', wait=0.8)
            node = b.find_node('跳转时间 · 设置区间', role='text', exact=True)
            if not node:
                node = b.find_node('跳转时间', role='text', exact=False)
            if node:
                b.tap_node(node, 'time range editor', wait=0.8)
                snap('232-time-range-editor-jump', '时间跳转与区间 · 跳转模式')
                loop = [n for n in b.parse_nodes() if n['text'].strip() == '循环']
                if loop:
                    b.tap_node(min(loop, key=lambda n: n['center'][1]), 'range loop', wait=0.6)
                    snap('233-time-range-editor-loop', '时间跳转与区间 · 循环模式')
                clues = [n for n in b.parse_nodes() if n['text'].strip() == '跳过']
                if clues:
                    b.tap_node(min(clues, key=lambda n: n['center'][1]), 'range skip', wait=0.6)
                    snap('234-time-range-editor-skip', '时间跳转与区间 · 跳过模式')
                dismiss_text('取消')
        finally:
            player_close_all()

        # 多 P / 队列视频的选集页签
        open_video(SAMPLES['player'], wait=5.5)
        try:
            open_timeline_from_detail()
            tabs = [n for n in b.parse_nodes() if n['text'].strip() == '选集']
            if tabs:
                b.tap_node(min(tabs, key=lambda n: n['center'][1]), 'timeline tab 选集', wait=0.8)
                snap('235-timeline-menu-episodes', '播放导航 · 选集（分 P 列表）')
            else:
                print('ERR [timeline-episodes] 当前视频无选集页签')
        finally:
            player_close_all()

    safe('video:timeline-menu', timeline_menu)

    def ai_summary_candidates():
        found = False
        for vid in (SAMPLES['player'], SAMPLES['vertical'], SAMPLES['chapters']):
            open_video(vid, wait=5.2)
            node = b.find_node('更多', role='text', exact=True, ymin=700, ymax=1000)
            if node:
                b.tap_node(node, 'expand title', wait=0.9)
            ai = scroll_find_text('AI 视频总结', max_scrolls=4, direction='down')
            if ai:
                snap('236-video-ai-summary-found', f'视频详情 · AI 视频总结（{vid}）')
                found = True
            ch = scroll_find_text('视频章节', max_scrolls=3, direction='down')
            if ch:
                snap('237-video-chapters-found', f'视频详情 · 视频章节（{vid}）')
                found = True
            if found:
                return
        print('ERR [video:ai-summary] 候选视频均未返回 AI 摘要/View.chapters 元数据')

    safe('video:ai-summary-candidates', ai_summary_candidates)


def stage_player_panels():
    print('== stage player panels / listen / background ==')

    def panels():
        b.ensure_app(2.0)
        open_video(SAMPLES['player'], wait=6.0)
        player_open_settings()
        snap('240-player-settings-root', '播放器 · 播放设置总面板（新分组）')
        player_close_all()

        player_open_sub('进度条')
        snap('241-player-timeline-settings', '播放器 · 进度条设置（高能/章节/收起控件后）')
        try:
            list_scroll_down(1, 0.6)
            snap('242-player-timeline-settings-lower', '播放器 · 进度条设置 · 收起控件后显示范围')
        finally:
            player_close_all()

        player_open_sub('播放工具')
        snap('243-player-tools', '播放器 · 播放工具（听视频/后台播放/离线缓存/投屏/截帧/录 GIF/锁屏）')
        listen = b.find_node('听视频', role='text', exact=True)
        if listen:
            b.tap_node(listen, '听视频', wait=1.8)
            snap('244-player-audio-only', '播放器 · 正在听视频（音频模式）')
            video_show_controls()
            restore = b.find_node('恢复画面', role='desc', exact=True)
            if restore:
                b.tap_node(restore, '恢复画面', wait=1.2)
            else:
                print('ERR [player:audio-only-restore] 恢复画面入口未出现')
        else:
            print('ERR [player:tools] 听视频入口未出现')
        player_close_all()

        player_open_sub('高级设置')
        snap('245-player-advanced', '播放器 · 高级设置（手势与控制栏/播放与后台/画面等）')
        node = b.find_node('播放与后台', role='text', exact=True)
        if node:
            b.tap_node(node, '播放与后台 section', wait=0.7)
            snap('246-player-advanced-background', '播放器 · 高级设置 · 自动画中画/后台播放保活/自动全屏/全屏方向')
            list_scroll_down(1, 0.6)
            snap('247-player-advanced-background-lower', '播放器 · 高级设置 · 播放与后台下半')
        # 高级设置顶部在播放器下方，从面板内部下拉回到第一组。
        b.swipe(540, 1200, 540, 2000, 450, wait=0.7)
        node = b.find_node('手势与控制栏', role='text', exact=True)
        if node:
            b.tap_node(node, '手势与控制栏 section', wait=0.7)
            snap('248-player-control-preferences', '播放器 · 手势与控制栏（双击/滑动/底栏布局）')
            bottom = scroll_find_text('底栏布局', max_scrolls=6, direction='down')
            if bottom:
                b.tap_node(bottom, '底栏布局', wait=0.8)
                snap('249-player-bottom-bar-editor', '播放器 · 底栏布局编辑弹层')
                player_close_all()
        player_close_all()

    safe('player:panels', panels)


def stage_queue():
    print('== stage queue / playlist ==')

    def queue():
        b.ensure_app(2.0)
        b.deeplink('bilibili://later', wait=4.0)
        node = b.wait_text('播放全部', role='text', exact=True, timeout=8)
        if not node:
            raise RuntimeError('稍后再看页面没有播放全部按钮')
        b.tap_node(node, '播放全部', wait=6.0)
        node = scroll_find_text('播放队列', max_scrolls=10, direction='down')
        if not node:
            raise RuntimeError('播放队列面板未出现')
        snap('260-video-play-queue-panel', '视频详情 · 播放队列面板（上一首/下一首/队列项）')
        video_scroll_up(10)
        open_timeline_from_detail()
        tabs = [n for n in b.parse_nodes() if n['text'].strip() == '选集']
        if tabs:
            b.tap_node(min(tabs, key=lambda n: n['center'][1]), 'queue select tab', wait=0.8)
            snap('261-play-queue-select-tab', '播放导航 · 选集页签显示播放队列')
        else:
            print('ERR [queue:select-tab] 播放队列未出现选集页签')
        player_close_all()

    safe('video:play-queue', queue)


def stage_comments():
    print('== stage comments / replies / report / translate ==')

    def open_comments():
        b.ensure_app(2.0)
        open_video(SAMPLES['chapters'], wait=5.8)
        video_scroll_up(3)
        node = b.find_node('comments_preview_card', role='rid', exact=True)
        if not node:
            raise RuntimeError('comments preview card missing')
        b.tap_node(node, 'open comments', wait=2.6)
        if not b.wait_text('comments_panel', timeout=6.0, role='rid', exact=True):
            raise RuntimeError('comments panel not visible')

    def first_comment_more():
        for _ in range(4):
            node = b.find_node('更多操作', role='desc', exact=True, ymin=840, ymax=2100)
            if node:
                b.tap_node(node, 'comment more', wait=0.8)
                return
            b.swipe(540, 1770, 540, 1240, 420, wait=0.6)
        raise RuntimeError('comment more button missing')

    def comments_states():
        open_comments()
        snap('270-video-comments-refactored', '视频评论区 · 重构样式（角色徽标/筛选页签/扁平楼层）')

        first_comment_more()
        snap('271-comment-action-menu-new', '评论 · 更多操作菜单（回复/点踩/翻译/只看 TA/举报）')
        translate = b.find_node('翻译', role='text', exact=True)
        if translate:
            b.tap_node(translate, 'comment translate', wait=2.5)
            snap('272-comment-translate-result', '评论 · 翻译结果或翻译提示弹层')
            if b.find_node('知道了', role='text', exact=True):
                b.tap_node(b.find_node('知道了', role='text', exact=True), '知道了', wait=0.6)
        else:
            print('ERR [comment:translate] 翻译菜单项未出现')

        first_comment_more()
        report = b.find_node('举报', role='text', exact=True)
        if report:
            b.tap_node(report, '举报', wait=0.8)
            snap('273-comment-report-dialog', '评论 · 举报评论弹层（理由/补充说明/拉黑）')
            dismiss_text('取消')
        else:
            print('ERR [comment:report] 举报菜单项未出现（可能被菜单裁切）')

        # 回复详情 / 楼中楼
        reply_entry = None
        for frag in ('查看全部', '展开其余', '条回复', '加载更多回复'):
            for n in b.parse_nodes():
                if frag in n['text'] and 250 < n['center'][1] < 2100 and '回复 @' not in n['text']:
                    reply_entry = n
                    break
            if reply_entry:
                break
        if reply_entry:
            b.tap_node(reply_entry, 'open replies sheet', wait=2.4)
            snap('274-comment-replies-sheet', '评论 · 楼中楼回复详情抽屉（热门/最早）')
            b.swipe(540, 1750, 540, 700, 500, wait=0.8)
            snap('274b-comment-replies-list', '评论 · 楼中楼回复列表（热门/最早）')
            sort = b.find_node('热门', role='text', exact=True) or b.find_node('最早', role='text', exact=True)
            for _ in range(3):
                if sort:
                    break
                list_scroll_up(1, 0.7)
                sort = b.find_node('热门', role='text', exact=True) or b.find_node('最早', role='text', exact=True)
            if sort:
                b.tap_node(sort, 'reply sort', wait=0.6)
                snap('275-comment-replies-sort-menu', '评论 · 回复详情排序菜单（热门/最早）')
                b.back(1, 0.6)
            close = b.find_node('关闭回复详情', role='desc', exact=True)
            if close:
                b.tap_node(close, 'close replies sheet', wait=0.8)
            else:
                b.back(1, 0.8)
        else:
            print('ERR [comment:replies] 当前评论列表未出现楼中楼回复入口')

        # 根评论编辑器
        bar = b.find_node('comment_composer_trigger', role='rid', exact=True)
        if bar:
            b.tap_node(bar, 'open root composer', wait=0.9)
            snap('276-comment-root-composer', '评论编辑器 · 根评论（表情/图片/同步到动态/@ UP 主）')
            emote = b.find_node('表情', role='text', exact=True)
            if emote:
                b.tap_node(emote, '表情', wait=2.2)
                snap('277-comment-composer-emotes', '评论编辑器 · 表情包面板')
            b.back(1, 0.7)
            if b.find_node('comment_composer_trigger', role='rid', exact=True) is None:
                b.back(1, 0.6)
        else:
            print('ERR [comment:root-composer] 评论浮条未出现')

        # 回复编辑器（回复根评论）
        try:
            first_comment_more()
            reply = b.find_node('回复', role='text', exact=True)
            if not reply:
                raise RuntimeError('回复菜单项未出现')
            b.tap_node(reply, '回复', wait=1.0)
            snap('278-comment-reply-composer', '评论编辑器 · 回复模式（回复对象胶囊/@ 提及/取消回复）')
            b.back(1, 0.7)
            if b.find_node('取消回复', role='desc', exact=True):
                b.back(1, 0.6)
        except Exception as exc:
            b.log_error('comment:reply-composer', exc)

    safe('video:comments-refactor', comments_states)

    def dynamic_comments():
        b.ensure_app(2.0)
        b.restart_app(wait=4.5)
        b.bottom_tab('动态', wait=3.0)
        b.sleep(1.5)
        expand = b.find_node('全文', role='text', exact=True, ymin=350, ymax=1820)
        if expand:
            b.tap_node(expand, 'dynamic full text', wait=3.5)
        else:
            b.tap_xy(360, 580, wait=3.5)
        if not b.wait_text('动态详情', timeout=6.0, role='text', exact=True):
            raise RuntimeError('dynamic detail not opened')
        snap('279-dynamic-detail-refactored', '动态详情 · 重构顶部与互动栏')
        list_scroll_down(2, 0.8)
        snap('280-dynamic-comments-refactored', '动态详情 · 重构评论区')
        bar = b.find_node('评论一番', role='text', exact=True)
        if bar:
            b.tap_node(bar, 'dynamic comment composer', wait=0.9)
            snap('281-dynamic-comment-composer', '动态详情 · 评论编辑器（表情/图片/同步到动态）')
            b.back(1, 0.7)
        else:
            print('ERR [dynamic:comment-composer] 评论一番浮条未出现')

    safe('dynamics:comments-refactor', dynamic_comments)


def stage_dynamics_extra():
    print('== stage dynamics compose vote / reserve / timer / @mention / image viewer ==')

    def compose_extra():
        b.ensure_app(2.0)
        b.restart_app(wait=4.5)
        b.bottom_tab('动态', wait=3.0)
        if b.find_node('dynamics_publish', role='rid', exact=True):
            b.tap_rid('dynamics_publish', wait=2.2)
        else:
            # 动态顶栏发布图标位于右上角；无 rid 时按顶栏几何位置点击。
            b.tap_xy(1000, 160, wait=2.2)

        # @ 提及选择器
        mention = scroll_find_text('@ 好友', max_scrolls=3, direction='down')
        if mention:
            b.tap_node(mention, '@ 好友', wait=1.2)
            snap('290-dynamics-mention-picker', '发布动态 · 选择 @ 的用户弹层')
            b.back(1, 0.7)
        else:
            print('ERR [dynamics:mention] @ 好友入口未出现')

        # 定时发布
        try:
            set_toggle('定时发布', True, max_scrolls=8, direction='down')
            snap('291-dynamics-compose-scheduled', '发布动态 · 定时发布开关与延迟分钟输入')
            set_toggle('定时发布', False, max_scrolls=8, direction='up')
        except Exception as exc:
            b.log_error('dynamics:compose-scheduled', exc)

        # 投票表单
        try:
            set_toggle('附带投票', True, max_scrolls=8, direction='down')
            snap('292-dynamics-compose-vote-top', '发布动态 · 附带投票（标题/说明/选项）')
            list_scroll_down(1, 0.6)
            snap('293-dynamics-compose-vote-lower', '发布动态 · 投票图片 URL/有效时长/单选多选/创建投票')
            node = scroll_find_text('附带投票', max_scrolls=3, direction='up')
            if node:
                set_toggle('附带投票', False, max_scrolls=8, direction='up')
        except Exception as exc:
            b.log_error('dynamics:compose-vote', exc)

        # 预约卡片
        try:
            # 投票折叠后，预约行可能停在导航栏下方。
            set_toggle('附带预约', True, max_scrolls=8, direction='down')
            snap('294-dynamics-compose-reserve', '发布动态 · 预约卡片（标题/开始分钟数/创建预约）')
            node = scroll_find_text('附带预约', max_scrolls=2, direction='up')
            if node:
                set_toggle('附带预约', False, max_scrolls=8, direction='up')
        except Exception as exc:
            b.log_error('dynamics:compose-reserve', exc)

    safe('dynamics:compose-extra', compose_extra)

    def image_viewer():
        b.ensure_app(2.0)
        b.restart_app(wait=4.5)
        b.bottom_tab('动态', wait=3.0)
        b.sleep(1.5)
        for _page in range(6):
            nodes = b.parse_nodes()
            images = [
                n for n in nodes
                if n['clickable'] and not n['text'] and not n['desc']
                and (n['bounds'][2] - n['bounds'][0]) >= 300
                and (n['bounds'][3] - n['bounds'][1]) >= 180
                and n['center'][1] < 1900
            ]
            if images:
                # 图片容器的语义节点没有文字标签，只能点击卡片内最大的无标签可点区域。
                target = max(images, key=lambda n: (n['bounds'][2] - n['bounds'][0]) * (n['bounds'][3] - n['bounds'][1]))
                b.tap_node(target, 'dynamic image heuristic', wait=1.2)
                if b.find_node('关闭图片', role='desc', exact=True) or any(
                    '图片' in t for t in b.ui_texts()[:20]
                ):
                    snap('295-dynamic-image-viewer', '动态图片查看器（黑底/页码/关闭图片）')
                    close = b.find_node('关闭图片', role='desc', exact=True)
                    if close:
                        b.tap_node(close, 'close image viewer', wait=0.6)
                    else:
                        b.back(1, 0.8)
                    return
                b.back(1, 0.5)
            list_scroll_down(1, 0.7)
        print('ERR [dynamics:image-viewer] 当前动态流前 6 屏未找到可稳定识别的图片容器')

    safe('dynamics:image-viewer', image_viewer)

    def feed_vote_reserve():
        b.ensure_app(2.0)
        b.restart_app(wait=4.5)
        b.bottom_tab('动态', wait=3.0)
        b.sleep(1.5)
        seen_vote = False
        seen_reserve = False
        for _ in range(8):
            texts = b.ui_texts()
            if not seen_vote and any(('点击选项投票' in t or '多选，点击选择' in t or '已参与' in t or '已截止' in t) for t in texts):
                snap('296-dynamics-feed-vote-card', '动态流 · 投票卡片（选项/票数/多选说明）')
                seen_vote = True
            if not seen_reserve and any(t in ('预约', '已预约') for t in texts):
                snap('297-dynamics-feed-reserve-card', '动态流 · 预约卡片与预约按钮')
                seen_reserve = True
            if seen_vote and seen_reserve:
                break
            list_scroll_down(1, 0.8)
        if not seen_vote:
            print('ERR [dynamics:feed-vote] 当前登录态动态流未出现投票卡片')
        if not seen_reserve:
            print('ERR [dynamics:feed-reserve] 当前登录态动态流未出现预约卡片')

    safe('dynamics:feed-vote-reserve', feed_vote_reserve)


def stage_relation_groups():
    print('== stage relation groups / batch ==')

    def groups():
        b.ensure_app(2.0)
        b.restart_app(wait=4.5)
        b.deeplink(f'bilibili://space/{SELF_MID}', wait=5.0)
        node = b.find_node('关注', role='text', exact=True, ymin=400, ymax=900)
        if not node:
            raise RuntimeError('关注统计入口未出现')
        b.tap_node(node, '关注', wait=3.2)
        snap('300-relations-group-chips', '关系列表 · 关注（本人）与关注分组筛选条')

        create = b.find_node('新建关注分组', role='desc', exact=True)
        if create:
            b.tap_node(create, '新建关注分组', wait=0.8)
            snap('301-group-create-dialog', '关系列表 · 新建关注分组弹层')
            dismiss_text('取消')
        else:
            print('ERR [relations:create-group] 新建关注分组按钮未出现')

        first_group = None
        for n in b.parse_nodes():
            t = n['text'].strip()
            if t == '全部关注' or t == '全选本页':
                continue
            if '(' in t and ')' in t and 550 < n['center'][1] < 1500:
                first_group = n
                break
        if first_group:
            b.tap_node(first_group, f'group chip {first_group["text"]}', wait=1.2)
            snap('302-relations-group-selected', '关系列表 · 已选中关注分组')

        menu_btn = b.find_node('列表菜单', role='desc', exact=True)
        if menu_btn:
            b.tap_node(menu_btn, '列表菜单', wait=0.7)
            snap('303-relations-group-actions-menu', '关系列表 · 分组操作菜单（批量选择/重命名/上移/下移/删除）')
            move = b.find_node('上移分组', role='text', exact=True) or b.find_node('下移分组', role='text', exact=True)
            if move:
                print('group reorder menu item available:', move['text'])
            rename = b.find_node('重命名分组', role='text', exact=True)
            if rename:
                b.tap_node(rename, '重命名分组', wait=0.8)
                snap('304-group-rename-dialog', '关系列表 · 重命名分组弹层')
                dismiss_text('取消')
            else:
                b.back(1, 0.6)
        else:
            print('ERR [relations:list-menu] 列表菜单按钮未出现')

        menu_btn = b.find_node('列表菜单', role='desc', exact=True)
        if menu_btn:
            b.tap_node(menu_btn, '列表菜单', wait=0.6)
            batch = b.find_node('批量选择', role='text', exact=True)
            if batch:
                b.tap_node(batch, '批量选择', wait=0.9)
                snap('305-relations-batch-mode', '关系列表 · 批量选择模式（全选本页/移入分组/移出当前分组）')
                all_btn = b.find_node('全选本页', role='text', exact=True)
                if all_btn:
                    b.tap_node(all_btn, '全选本页', wait=0.7)
                    snap('306-relations-batch-selected', '关系列表 · 批量选择已选状态')
                b.tap_node(menu_btn, '列表菜单', wait=0.6)
                exit_batch = b.find_node('退出批量选择', role='text', exact=True)
                if exit_batch:
                    b.tap_node(exit_batch, '退出批量选择', wait=0.7)
            else:
                print('ERR [relations:batch] 批量选择菜单项未出现')

    safe('space:relation-groups', groups)


def stage_boundaries():
    print('== stage boundary empty / error states ==')

    safe('boundary:classroom-missing', lambda: (
        b.deeplink('bilibili://cheese/ss0', wait=4.0),
        snap('310-classroom-missing-boundary', '课堂 · 缺少有效季/分集的错误边界'),
    ))
    safe('boundary:classroom-invalid', lambda: (
        b.deeplink('bilibili://cheese/ss999999999', wait=5.0),
        snap('311-classroom-empty-boundary', '课堂 · 无效课程季的空态/错误态'),
    ))

    def space_tabs_empty():
        b.deeplink('bilibili://space/546195', wait=5.0)
        for label, name, desc in [
            ('漫画', '312-space-comic-boundary', '其他成员空间 · 漫画页（内容或空态）'),
            ('课堂', '313-space-cheese-boundary', '其他成员空间 · 课堂页（内容或空态）'),
        ]:
            safe('boundary:space-' + label, lambda l=label, n=name, d=desc: (
                select_space_tab(l),
                snap(n, d),
            ))

    safe('boundary:space-tabs', space_tabs_empty)

    def search_game_empty():
        b.deeplink('bilibili://search?keyword=zzzz_bg_nohit&type=video', wait=3.5)
        node = None
        for n in b.parse_nodes():
            if n['text'].strip() in ('筛选', '筛选 0') or n['text'].strip().startswith('筛选'):
                node = n
                break
        if not node:
            raise RuntimeError('搜索筛选按钮未出现')
        b.tap_node(node, '搜索筛选', wait=0.8)
        game = b.find_node('游戏', role='text', exact=True)
        if not game:
            raise RuntimeError('筛选条件中的游戏分区未出现')
        b.tap_node(game, '分区:游戏', wait=0.5)
        apply_btn = b.find_node('应用', role='text', exact=True)
        if apply_btn:
            b.tap_node(apply_btn, '应用筛选', wait=3.0)
        snap('314-search-game-empty-filter', '搜索 · 分区选择游戏后的无结果空态（含清空筛选）')

    safe('boundary:search-game-empty', search_game_empty)


STAGES = [
    ("settings_visual", stage_settings_visual),
    ("video_extra", stage_video_extra),
    ("player_panels", stage_player_panels),
    ("queue", stage_queue),
    ("comments", stage_comments),
    ("dynamics_extra", stage_dynamics_extra),
    ("relation_groups", stage_relation_groups),
    ("boundaries", stage_boundaries),
]
