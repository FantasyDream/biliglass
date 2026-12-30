#!/usr/bin/env python3
import json
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from urllib.parse import quote

from . import capture
from .capture import _shot_file, capture_state

ADB = capture.ADB
SERIAL = capture.SERIAL
PKG = capture.PKG
OUT_DIR = capture.OUT_DIR
INDEX = capture.INDEX
LEGACY_INDEX = capture.LEGACY_INDEX
ERROR_LOG = capture.ERROR_LOG
FORCE = capture.FORCE
SELF_MID = capture.SELF_MID
SELF_NAME = capture.SELF_NAME
ERR_COUNT = 0
CAPTURED = 0


def load_legacy_descs():
    result = {}
    try:
        with open(LEGACY_INDEX, encoding="utf-8") as f:
            for line in f:
                try:
                    rec = json.loads(line)
                    stem = rec.get("file", "").removesuffix(".png")
                    if stem and rec.get("desc"):
                        result[stem] = rec["desc"]
                except Exception:
                    pass
    except FileNotFoundError:
        pass
    return result


LEGACY_DESCS = load_legacy_descs()


def adb(*args, binary=False, check=True, timeout=45):
    r = subprocess.run(
        [ADB, "-s", SERIAL, *args],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        timeout=45 if timeout is None else timeout,
    )
    if check and r.returncode != 0:
        raise RuntimeError(
            f'adb {" ".join(args)} failed ({r.returncode}): '
            f'{r.stderr.decode("utf-8", "ignore")[:500]}'
        )
    return r.stdout if binary else r.stdout.decode("utf-8", "ignore")


def sleep(seconds=1.0):
    time.sleep(seconds)


def resumed():
    out = adb("shell", "dumpsys", "activity", "activities")
    m = re.search(r"topResumedActivity=ActivityRecord\{\S+ u\d+ ([^ ]+)", out)
    if not m:
        m = re.search(r"mResumedActivity: ActivityRecord\{\S+ u\d+ ([^ }]+)", out)
    return m.group(1) if m else ""


def ensure_app(wait=3.0):
    r = resumed()
    if not r.startswith(PKG + "/"):
        adb("shell", "am", "start", "-n", f"{PKG}/dev.biliglass.MainActivity")
        sleep(wait)
    return resumed()


def restart_app(wait=6.0):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/dev.biliglass.MainActivity")
    sleep(wait)
    return ensure_app()


def dump_xml(retries=4):
    for i in range(retries):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/window.xml", timeout=25)
            xml = adb("exec-out", "cat", "/sdcard/window.xml")
            return ET.fromstring(xml)
        except Exception as exc:
            print(f"XML dump retry {i + 1}: {exc}", file=sys.stderr)
            sleep(0.8)
    return None


def parse_nodes(root=None):
    root = root if root is not None else dump_xml()
    if root is None:
        return []
    nodes = []
    for idx, n in enumerate(root.iter("node")):
        bounds = n.attrib.get("bounds", "")
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        nodes.append(
            {
                "idx": idx,
                "text": n.attrib.get("text", ""),
                "desc": n.attrib.get("content-desc", ""),
                "rid": n.attrib.get("resource-id", ""),
                "cls": n.attrib.get("class", ""),
                "clickable": n.attrib.get("clickable") == "true",
                "selected": n.attrib.get("selected") == "true",
                "checked": n.attrib.get("checked") == "true",
                "bounds": (x1, y1, x2, y2),
                "center": ((x1 + x2) // 2, (y1 + y2) // 2),
            }
        )
    return nodes


def ui_texts(nodes=None):
    nodes = nodes if nodes is not None else parse_nodes()
    out = []
    for n in nodes:
        for key in ("text", "desc"):
            v = n[key].strip()
            if v and v not in out:
                out.append(v)
    return out


def find_node(
    target,
    role="any",
    exact=False,
    clickable_only=False,
    prefer_clickable=False,
    xmin=0,
    xmax=1080,
    ymin=0,
    ymax=2400,
    index=0,
):
    nodes = parse_nodes()
    matches = []
    for n in nodes:
        vals = [n["text"], n["desc"], n["rid"]] if role == "any" else [n[role]]
        for val in vals:
            if not val:
                continue
            ok = (val == target) if exact else (target in val)
            if not ok:
                continue
            if clickable_only and not n["clickable"]:
                break
            x, y = n["center"]
            if not (xmin <= x <= xmax and ymin <= y <= ymax):
                break
            matches.append(n)
            break
    if not matches:
        return None
    if prefer_clickable:
        cm = [n for n in matches if n["clickable"]]
        if cm:
            matches = cm
    if index:
        return matches[index] if index < len(matches) else None
    return min(
        matches,
        key=lambda n: (n["bounds"][2] - n["bounds"][0])
        * (n["bounds"][3] - n["bounds"][1]),
    )


def wait_for(target, timeout=8.0, role="any", exact=False, **kw):
    t0 = time.time()
    while time.time() - t0 < timeout:
        n = find_node(target, role=role, exact=exact, **kw)
        if n:
            return n
        sleep(0.5)
    return None


def tap_node(n, note="", wait=1.0):
    if not n:
        raise RuntimeError("tap_node: no node")
    x, y = n["center"]
    adb("shell", "input", "tap", str(x), str(y))
    if note:
        print(f"tapped {note!r} at {x},{y}")
    sleep(wait)
    return n


def tap(
    target,
    role="any",
    exact=False,
    clickable_only=False,
    prefer_clickable=False,
    wait=1.2,
    note="",
    xmin=0,
    xmax=1080,
    ymin=0,
    ymax=2400,
    index=0,
):
    n = find_node(
        target,
        role=role,
        exact=exact,
        clickable_only=clickable_only,
        prefer_clickable=prefer_clickable,
        xmin=xmin,
        xmax=xmax,
        ymin=ymin,
        ymax=ymax,
        index=index,
    )
    if not n:
        raise RuntimeError(f"node not found: {role}={target!r}")
    tap_node(n, note or f"{role}={target}", wait)
    return n


def tap_text(target, exact=False, **kw):
    return tap(target, role="text", exact=exact, **kw)


def tap_desc(target, exact=False, **kw):
    return tap(target, role="desc", exact=exact, **kw)


def tap_rid(target, exact=True, **kw):
    return tap(target, role="rid", exact=exact, **kw)


def tap_xy(x, y, wait=1.0):
    adb("shell", "input", "tap", str(x), str(y))
    sleep(wait)


def back(n=1, wait=0.9):
    for _ in range(n):
        adb("shell", "input", "keyevent", "4")
        sleep(wait)


def keyevent(code, wait=0.5):
    adb("shell", "input", "keyevent", str(code))
    sleep(wait)


def input_text(text, wait=0.6):
    adb("shell", "input", "text", text)
    sleep(wait)


def swipe(x1, y1, x2, y2, duration=400, wait=1.2):
    adb(
        "shell",
        "input",
        "swipe",
        str(x1),
        str(y1),
        str(x2),
        str(y2),
        str(duration),
    )
    sleep(wait)


def long_press(x, y, duration=900, wait=1.2):
    adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), str(duration))
    sleep(wait)


def scroll_to_top(times=3):
    for _ in range(times):
        swipe(540, 650, 540, 1900, 300, wait=0.4)


def deeplink(url, wait=3.5, ensure=True):
    if ensure:
        ensure_app()
    adb(
        "shell",
        "am",
        "start",
        "-W",
        "-a",
        "android.intent.action.VIEW",
        "-d",
        shlex.quote(url),
        "-p",
        PKG,
    )
    sleep(wait)


def bottom_tab(label, wait=2.2):
    ensure_app(2.0)
    for _ in range(8):
        n = find_node(label, role="desc", exact=True, ymin=1950) or find_node(
            label, role="text", exact=True, ymin=1950
        )
        if n:
            tap_node(n, f"bottom:{label}", wait=wait)
            return n
        back(1, 0.6)
        if resumed().startswith("com.android.launcher"):
            ensure_app(2.0)
    raise RuntimeError(f"bottom tab not found: {label}")


def gallery(theme="light", large=False, wait=1.5):
    adb(
        "shell",
        "am",
        "start",
        "-n",
        f"{PKG}/dev.biliglass.gallery.GalleryActivity",
        "--es",
        "theme",
        theme,
        "--ez",
        "largeFont",
        "true" if large else "false",
    )
    sleep(wait)


def dismiss_dialog(wait=0.7):
    for label in ("取消", "关闭", "完成"):
        n = find_node(label, exact=True)
        if n:
            tap_node(n, label, wait=wait)
            return
    back(1, wait)


def ui_back(wait=1.0):
    n = find_node("返回", role="desc", exact=True)
    if n:
        tap_node(n, "返回", wait=wait)
    else:
        back(1, wait)


def root_top():
    for _ in range(4):
        swipe(540, 650, 540, 1900, 300, wait=0.4)


def open_section(name):
    for attempt in range(5):
        n = find_node(name, role="text", exact=True)
        if n and 250 < n["center"][1] < 1900:
            tap_node(n, f"section {name}", wait=1.6)
            return
        if attempt < 2:
            swipe(540, 1900, 540, 650, 450, wait=0.7)
        else:
            root_top()
    raise RuntimeError(f"settings section not found: {name}")


def find_scroll(target, max_scrolls=6, exact=True, step=650, role="text"):
    for _ in range(max_scrolls):
        if role == "text":
            n = find_node(target, role="text", exact=exact)
        else:
            n = find_node(target, role=role, exact=exact)
        if n and 230 <= n["center"][1] <= 2050:
            return n
        swipe(540, 1750, 540, max(350, 1750 - step), 500, wait=0.7)
    if role == "text":
        return find_node(target, role="text", exact=exact)
    return find_node(target, role=role, exact=exact)


def find_by_text_fragment(fragment, steps=10, step_px=650):
    for _ in range(steps):
        for n in parse_nodes():
            if fragment in n["text"] and 230 <= n["center"][1] <= 2050:
                return n
        swipe(540, 1750, 540, max(350, 1750 - step_px), 500, wait=0.7)
    for n in parse_nodes():
        if fragment in n["text"]:
            return n
    return None


def log_error(label, exc):
    global ERR_COUNT
    ERR_COUNT += 1
    msg = (
        f"{time.strftime('%Y-%m-%d %H:%M:%S')} [{label}] "
        f"{type(exc).__name__}: {exc}\n"
    )
    with open(ERROR_LOG, "a", encoding="utf-8") as f:
        f.write(msg)
    print("ERR", msg.strip())


def safe(label, fn):
    try:
        return fn()
    except Exception as exc:
        log_error(label, exc)
        return None


def snap(name, desc=None, require=None, role="any", exact=False, timeout=8.0, wait=0.0):
    global CAPTURED
    if wait:
        sleep(wait)
    if require:
        if isinstance(require, (list, tuple)):
            deadline = time.time() + timeout
            found = None
            while time.time() < deadline and not found:
                for item in require:
                    found = find_node(item, role=role, exact=exact)
                    if found:
                        break
                if not found:
                    sleep(0.5)
            if not found:
                raise RuntimeError(f"required any missing: {require!r}")
        elif not wait_for(require, timeout=timeout, role=role, exact=exact):
            raise RuntimeError(f"required text missing: {require!r}")
    if desc is None:
        desc = LEGACY_DESCS.get(name, name)
    print(f"STATE {name} | {desc}")
    capture_state(name, desc)
    CAPTURED += 1


def clear_field(count=10):
    keyevent(123, 0.2)
    for _ in range(count):
        keyevent(67, 0.08)


def set_large_font():
    deeplink("bilibili://settings", wait=3.0)
    open_section("字体与显示")
    if not wait_for("字体大小", role="text", exact=True, timeout=8):
        raise RuntimeError("字体大小 label missing")
    tap_xy(475, 557, wait=1.2)
    if not wait_for("1.30x", role="text", exact=False, timeout=3):
        tap_xy(464, 523, wait=1.0)
    if not wait_for("1.30x", role="text", exact=False, timeout=3):
        raise RuntimeError("font scale 1.30x not observed")


def restore_font_defaults():
    deeplink("bilibili://settings", wait=3.0)
    open_section("字体与显示")
    wait_for("字体大小", role="text", exact=True, timeout=6)
    n = find_node("跟随系统", role="text", exact=True)
    if n:
        tap_node(n, "跟随系统", wait=1.2)
    tap_xy(325, 759, wait=0.8)
    swipe(130, 1010, 20, 1010, 500, wait=0.8)
    ui_back(0.8)


def phase_home():
    print("== phase home ==")
    safe("home:restart", lambda: (restart_app(5.0), deeplink("bilibili://root", 2.5)))
    safe(
        "home:recommend",
        lambda: (
            tap_rid("home_subtab_recommend", wait=3.2),
            snap("01-home-recommend", require="推荐", timeout=10),
        ),
    )
    safe(
        "home:hot",
        lambda: (
            tap_rid("home_subtab_hot", wait=3.2),
            snap("02-home-hot", require="排行榜", timeout=10),
        ),
    )
    for rid, name, req in [
        ("hot_entry_ranking", "11-ranking", "排行榜"),
        ("hot_entry_popular", "12-popular-series", "每周必看"),
        ("hot_entry_precious", "13-precious", "入站必刷"),
    ]:
        safe(
            name,
            lambda r=rid, n=name, q=req: (
                tap_rid(r, wait=3.5),
                snap(n, require=q, timeout=10),
                back(1, 1.0),
            ),
        )
    safe(
        "home:category",
        lambda: (
            deeplink("bilibili://root", wait=2.2),
            tap_rid("home_subtab_category", wait=3.0),
            scroll_to_top(2),
            snap("03-home-category", require="动画", timeout=10),
        ),
    )

    def category_all():
        scroll_to_top(2)
        tap_rid("category_all_entry", wait=1.2)
        snap("10-home-category-all-dialog", require="已选中")
        back(1, 0.8)

    safe("home:category-all", category_all)
    safe(
        "home:esports",
        lambda: (
            scroll_to_top(2),
            tap_rid("category_esports_entry", wait=3.0),
            snap("15-esports", require="赛事", timeout=10),
            back(1, 1.0),
        ),
    )
    safe(
        "home:bangumi",
        lambda: (
            tap_rid("home_subtab_bangumi", wait=3.0),
            scroll_to_top(2),
            snap("04-home-bangumi", require="番剧", timeout=10),
            tap_rid("pgc_sort_entry", wait=1.0),
            snap("08-home-bangumi-sort", require="最多追番"),
            back(1, 0.8),
            tap_rid("pgc_filter_entry", wait=1.0),
            snap("09-home-bangumi-filter", require="应用"),
            back(1, 0.8),
            tap_rid("pgc_timeline_entry", wait=3.0),
            snap("14-pgc-timeline-bangumi", require="时间表", timeout=10),
            back(1, 1.0),
        ),
    )

    def open_pgc_detail():
        back(1, 0.8)
        tap_rid("home_subtab_bangumi", wait=2.5)
        scroll_to_top(3)
        for candidate in ("凡人修仙传", "名侦探柯南（中配）", "镇魂街 第五季"):
            n = find_node(candidate, exact=True)
            if n:
                tap_node(n, candidate, wait=4.5)
                return
        n = find_node("pgc_grid_bangumi", role="rid", exact=True)
        if n:
            tap_xy(300, 600, wait=4.5)
            return
        raise RuntimeError("bangumi card not found")

    safe(
        "home:pgc-detail",
        lambda: (
            open_pgc_detail(),
            snap("75-pgc-detail", wait=1.0),
        ),
    )
    safe(
        "home:pgc-reviews",
        lambda: (
            tap_text("评论", exact=True, wait=2.8),
            snap("76-pgc-detail-reviews", require="番剧评价"),
        ),
    )

    def pgc_reviews_bottom():
        for _ in range(8):
            n = find_node("加载更多评价", role="text", exact=False)
            if n and 200 < n["center"][1] < 2250:
                break
            swipe(540, 1900, 540, 650, 450, wait=0.8)
        snap("76b-pgc-reviews-bottom", require="加载更多评价", timeout=6)

    safe("home:pgc-reviews-bottom", pgc_reviews_bottom)

    def pgc_episode_grid():
        tap_text("简介", exact=True, wait=2.5)
        exp = find_node("全部 329 集", role="text", exact=False)
        if not exp:
            scroll_to_top(3)
            exp = find_node("全部 329 集", role="text", exact=False)
        if not exp:
            raise RuntimeError("全部 329 集 not visible")
        tap_node(exp, "全部 329 集", wait=3.0)
        snap("76c-pgc-episode-grid", wait=0.3)

    safe("home:pgc-episodes", pgc_episode_grid)
    safe(
        "home:cinema",
        lambda: (
            restart_app(5.0),
            deeplink("bilibili://root", wait=2.2),
            tap_rid("home_subtab_cinema", wait=3.0),
            scroll_to_top(2),
            snap("05-home-cinema", require="影视", timeout=10),
            tap_rid("pgc_sort_entry", wait=1.0),
            snap("06-home-cinema-sort", require="最近更新"),
            back(1, 0.8),
            tap_rid("pgc_filter_entry", wait=1.0),
            snap("07-home-cinema-filter", require="应用"),
            back(1, 0.8),
        ),
    )
    safe(
        "home:classroom",
        lambda: (
            deeplink("bilibili://cheese/ss1055", wait=5.0),
            snap("77-classroom-detail", wait=0.8),
        ),
    )
    safe(
        "home:music",
        lambda: (
            deeplink("bilibili://music/MA570713154372304211", wait=5.0),
            snap("78-music-detail", wait=0.8),
        ),
    )

    def feed_peek():
        restart_app(5.0)
        deeplink("bilibili://root", wait=2.2)
        tap_rid("home_subtab_recommend", wait=3.0)
        scroll_to_top(3)
        item = None
        for n in parse_nodes():
            if n["rid"].startswith("feed_item_") and n["bounds"][3] > 800 and n["bounds"][1] < 1900:
                item = n
                break
        if not item:
            raise RuntimeError("feed_item_ not found")
        x, y = item["center"]
        long_press(x, y, 900, wait=1.2)
        snap("17-feed-video-peek", require="屏蔽该 UP 主")
        back(1, 0.8)

    safe("home:feed-peek", feed_peek)

    def large_font_variants():
        try:
            set_large_font()
            deeplink("bilibili://root", wait=2.5)
            tap_rid("home_subtab_recommend", wait=3.5)
            snap("01b-home-recommend-large-font", require="推荐")
            tap_rid("home_subtab_category", wait=3.5)
            snap("03b-home-category-large-font", require="动画")
        finally:
            safe("home:restore-font", restore_font_defaults)

    safe("home:large-font", large_font_variants)


def phase_dynamics():
    print("== phase dynamics ==")
    safe("dynamics:all", lambda: (
        restart_app(5.0),
        bottom_tab("动态", wait=3.5),
        snap("80-dynamics-all", require="全部", timeout=10),
    ))
    for rid, name in [
        ("dynamics_tab_video", "80b-dynamics-video"),
        ("dynamics_tab_article", "80c-dynamics-article"),
        ("dynamics_tab_topic", "80d-dynamics-topic"),
        ("dynamics_tab_pgc", "80e-dynamics-pgc"),
        ("dynamics_tab_recommend", "80f-dynamics-recommend"),
    ]:
        safe(name, lambda r=rid, n=name: (tap_rid(r, wait=3.2), snap(n)))

    def article_collection():
        tap_rid("dynamics_tab_article", wait=3.0)
        tap_rid("dynamics_article_lists", wait=0.8)
        snap("80i-dynamics-article-list-input")
        ed = next((x for x in parse_nodes() if "EditText" in x["cls"]), None)
        if not ed:
            raise RuntimeError("article list EditText missing")
        tap_node(ed, "edit", wait=0.5)
        input_text("153371", 0.8)
        back(1, 0.7)
        tap_text("打开", exact=True, wait=4.0)
        snap("155-article-collection")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("155b-article-collection-scrolled")

    safe("dynamics:article-collection", article_collection)

    def up_filter():
        restart_app(5.0)
        bottom_tab("动态", wait=3.2)
        for n in parse_nodes():
            if n["rid"].startswith("dynamics_up_") and n["rid"] not in (
                "dynamics_up_all",
                "dynamics_up_strip",
                "dynamics_up_retry",
            ):
                tap_node(n, n["rid"], wait=3.0)
                snap("80g-dynamics-up-filtered")
                return
        raise RuntimeError("no UP chip found")

    safe("dynamics:up-filter", up_filter)
    safe(
        "dynamics:compose",
        lambda: (
            tap_rid("dynamics_publish", wait=2.2),
            snap("80h-dynamics-compose"),
        ),
    )

    def dynamic_detail():
        restart_app(5.0)
        bottom_tab("动态", wait=3.4)
        for label in ("互动抽奖", "全文"):
            n = find_node(label, exact=False, ymin=300, ymax=1800)
            if n:
                tap_node(n, f"dynamic {label}", wait=3.6)
                break
        else:
            tap_xy(360, 580, wait=3.6)
        snap("152-dynamic-detail")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("152b-dynamic-detail-content")

    safe("dynamics:detail", dynamic_detail)


def open_live_more():
    n = find_node("更多操作", role="desc", exact=True) or find_node(
        "更多操作", role="text", exact=True
    )
    if not n:
        raise RuntimeError("more action not found")
    tap_node(n, "更多操作", wait=0.8)


def phase_live():
    print("== phase live ==")
    safe(
        "live:discovery",
        lambda: (
            restart_app(5.0),
            bottom_tab("直播", wait=3.2),
            snap("18-live-discovery-recommend", require="推荐", timeout=10),
            tap_rid("live_mode_following", wait=3.2),
            snap("19-live-discovery-following"),
            tap_rid("live_mode_area", wait=3.2),
            snap("20-live-discovery-area"),
            tap_rid("live_area_3", wait=3.0),
            snap("21-live-discovery-subarea"),
        ),
    )
    safe(
        "live:search-empty",
        lambda: (
            tap_rid("root_search", wait=2.2),
            snap("22-live-search-empty"),
        ),
    )

    def live_search():
        tap_rid("live_search_input", wait=0.6)
        input_text("steam", 0.7)
        keyevent(66, 4.0)
        snap("23-live-search-results")

    safe("live:search", live_search)

    def open_room():
        tap_xy(280, 450, wait=8.0)
        snap("24-live-room")
        sleep(3.0)
        snap("24b-live-room")

    safe("live:room", open_room)

    def room_overlays():
        for name in ("25-live-room-quality", "26-live-room-line"):
            try:
                open_live_more()
                snap(name)
            finally:
                back(1, 0.7)
        if find_node("醒目留言", exact=True) or find_node("SuperChat", exact=False):
            if find_node("醒目留言", exact=True):
                tap_text("醒目留言", exact=True, wait=1.0)
            else:
                tap_text("SuperChat", exact=False, wait=1.0)
            snap("27-live-room-superchat")
            back(1, 0.7)
        if find_node("贡献榜", exact=True):
            tap_text("贡献榜", exact=True, wait=2.5)
            snap("28-live-room-contribution-rank")
            back(1, 0.7)
        open_live_more()
        n = find_node("直播设置", role="text", exact=True) or find_node(
            "直播设置", role="desc", exact=True
        )
        if n:
            tap_node(n, "直播设置", wait=1.0)
            snap("29-live-room-settings")
            for name, desc in [
                (
                    "29b-live-room-settings-scroll1",
                    "直播间 · 设置面板（滚动一）",
                ),
                (
                    "29c-live-room-settings-scroll2",
                    "直播间 · 设置面板（滚动二）",
                ),
                (
                    "29d-live-room-settings-scroll3",
                    "直播间 · 设置面板（滚动三）",
                ),
            ]:
                swipe(540, 1750, 540, 700, 500, wait=0.8)
                snap(name, desc)
            back(1, 0.8)
        else:
            back(1, 0.7)
        open_live_more()
        n = find_node("全屏观看", role="text", exact=True) or find_node(
            "全屏", role="desc", exact=True
        )
        if not n:
            raise RuntimeError("fullscreen action not found")
        tap_node(n, "全屏", wait=2.2)
        snap("30-live-room-fullscreen")
        back(1, 1.2)

    safe("live:overlays", room_overlays)


def clear_search():
    n = find_node("清空搜索", role="desc")
    if n:
        tap_node(n, "清空搜索", wait=0.5)


def phase_search_web():
    print("== phase search_web ==")
    safe(
        "search:landing",
        lambda: (
            restart_app(5.0),
            deeplink("bilibili://root", wait=2.5),
            bottom_tab("首页", wait=2.0),
            tap_desc("搜索", exact=True, wait=2.5),
            snap("31-search-landing"),
        ),
    )
    for rid, name in [
        ("search_scope_favorites", "44-scoped-search-favorites"),
        ("search_scope_history", "45-scoped-search-history"),
        ("search_scope_later", "46-scoped-search-later"),
        ("search_scope_follow", "47-scoped-search-follow"),
    ]:
        safe(name, lambda r=rid, n=name: (
            tap_rid(r, wait=2.5),
            snap(n),
            back(1, 1.0),
        ))

    def search_steam():
        tap_rid("search_input", wait=0.5)
        input_text("steam", 1.5)
        snap("32-search-suggestions")
        keyevent(66, 4.0)
        snap("33-search-results-video")

    safe("search:steam", search_steam)

    def search_filter():
        if find_node("筛选", exact=True):
            tap_text("筛选", exact=True, wait=0.9)
            snap("34-search-filter-panel", require="筛选条件")
            if find_node("完成", exact=True):
                tap_text("完成", exact=True, wait=0.6)
            else:
                back(1, 0.6)

    safe("search:filter", search_filter)
    for rid, name in [
        ("search_type_all", "38-search-results-all"),
        ("search_type_bili_user", "41-search-results-user"),
        ("search_type_live_room", "42-search-results-live"),
        ("search_type_article", "43-search-results-article"),
    ]:
        safe(name, lambda r=rid, n=name: (tap_rid(r, wait=3.0), snap(n)))
    safe(
        "search:bangumi",
        lambda: (
            deeplink("bilibili://search?keyword=jojo&type=media_bangumi", wait=4.0),
            snap("39-search-results-bangumi"),
        ),
    )
    safe(
        "search:cinema",
        lambda: (
            deeplink(
                "bilibili://search?keyword=" + quote("流浪地球") + "&type=media_ft",
                wait=4.0,
            ),
            snap("40-search-results-cinema"),
        ),
    )
    safe(
        "web:bilibili",
        lambda: (
            deeplink("bilibili://browser?url=https%3A%2F%2Fwww.bilibili.com%2F", wait=6.0),
            snap("48-web-page"),
        ),
    )
    safe(
        "web:unknown",
        lambda: (
            deeplink("https://www.bilibili.com/biliglass-unknown-page", wait=5.0),
            snap("49-web-page-unknown"),
        ),
    )

    def article_detail():
        deeplink("bilibili://article/cv41974445", wait=5.0)
        snap("151-article-detail")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("151c-article-detail-content")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("151d-article-detail-content-scrolled")

    safe("search:article", article_detail)

    def topic_detail():
        deeplink("bilibili://topic/1045079", wait=4.5)
        snap("153-topic-detail")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("153b-topic-detail-content")
        swipe(540, 1900, 540, 650, 500, wait=1.0)
        snap("153c-topic-detail-content-scrolled")

    safe("search:topic", topic_detail)
    safe(
        "search:favorite",
        lambda: (
            deeplink("bilibili://medialist/ml1", wait=4.5),
            snap("154-favorite-detail"),
        ),
    )

    def login_methods():
        deeplink("bilibili://login", wait=3.5)
        for label, name in [
            ("Cookie", "72-login-cookie"),
            ("密码", "73-login-password"),
            ("短信", "74-login-sms"),
        ]:
            safe(name, lambda l=label, n=name: (tap_text(l, wait=0.9), snap(n)))

    safe("search:login", login_methods)


def phase_login_qr():
    print("== phase login_qr ==")
    ensure_app()
    deeplink("bilibili://login", wait=4.0)
    if not any("扫码" in text for text in ui_texts()):
        raise RuntimeError("登录页未检测到“扫码”文本，当前登录态可能被重定向")
    capture.capture_redacted_pair(
        "71-login-qr-redacted", "登录 · 扫码页（二维码已脱敏）"
    )
    back(1, 0.8)


def player_show_controls():
    sleep(4.2)
    tap_xy(540, 580, wait=0.15)


def player_tap_control(label):
    player_show_controls()
    coords = {
        "画质与编码": (794, 197),
        "倍速": (904, 197),
        "更多": (1011, 197),
        "全屏": (1016, 673),
    }
    if label not in coords:
        raise RuntimeError(f"player control missing: {label}")
    tap_xy(*coords[label], wait=1.0)
    print(f"player:{label}")


def player_open_more():
    player_tap_control("更多")


def player_close_panel():
    n = find_node("关闭", role="desc", exact=True, ymin=700, ymax=950)
    if n:
        tap_node(n, "close panel", wait=0.7)
    else:
        back(1, 0.7)


def player_back_to_more():
    n = find_node("返回更多", role="desc", exact=True)
    if n:
        tap_node(n, "返回更多", wait=0.7)
    else:
        back(1, 0.7)


def player_open_more_action(label):
    player_open_more()
    for _ in range(4):
        swipe(540, 1100, 540, 2000, 350, wait=0.4)
    n = find_node(label, role="text", exact=True, ymin=250, ymax=2100)
    if not n:
        raise RuntimeError(f"more action missing: {label}")
    tap_node(n, f"more:{label}", wait=1.0)


def find_interaction(desc):
    return find_node(desc, role="desc", exact=True, ymin=1100, ymax=1750)


def select_comment_chip(label):
    n = find_node(label, role="text", exact=True, ymin=250, ymax=1000)
    if not n:
        swipe(540, 900, 540, 1850, 450, wait=0.7)
        n = find_node(label, role="text", exact=True, ymin=250, ymax=1200)
    if not n:
        raise RuntimeError(f"comment chip missing: {label}")
    tap_node(n, f"comment:{label}", wait=2.2)


def phase_video():
    print("== phase video ==")

    def video_player():
        restart_app(4.5)
        deeplink("bilibili://video/BV1G8UDzvEcR", wait=7.0)
        sleep(4.2)
        player_show_controls()
        snap("50-video-detail-controls-shown")
        sleep(4.5)
        snap("51-video-detail-controls-hidden")
        player_tap_control("画质与编码")
        snap("52-video-player-quality")
        player_close_panel()
        player_tap_control("倍速")
        snap("53-video-player-speed")
        player_close_panel()
        player_open_more()
        snap("54-video-player-more")
        swipe(540, 1950, 540, 850, 500, wait=0.8)
        snap("54b-video-player-more-panel")
        swipe(540, 1950, 540, 850, 500, wait=0.8)
        snap("54c-video-player-more-panel-lower")
        swipe(540, 1950, 540, 850, 500, wait=0.8)
        snap("54d-video-player-more-panel-bottom")
        player_close_panel()
        for label, name in [
            ("音轨", "55-video-player-audio"),
            ("字幕", "57-video-player-subtitles"),
            ("音效", "59-video-player-sound-effects"),
            ("定时", "60-video-player-timer"),
            ("循环", "61-video-player-loop"),
        ]:
            player_open_more_action(label)
            snap(name)
            if label == "字幕":
                opened_sub = False
                try:
                    tap_text("字幕与语言", exact=True, wait=1.0)
                    snap(
                        "57b-video-subtitle-language",
                        "视频详情 · 字幕与语言面板",
                    )
                    opened_sub = True
                except Exception as exc:
                    log_error("video:subtitle-language", exc)
                if opened_sub:
                    back(1, 0.8)
            player_back_to_more()
            player_close_panel()
        player_open_more_action("弹幕设置")
        snap("56-video-danmaku-settings")
        swipe(540, 1900, 540, 1000, 500, wait=0.8)
        snap("56b-video-danmaku-settings-lower")
        swipe(540, 1900, 540, 1000, 500, wait=0.8)
        snap("56c-video-danmaku-settings-scroll2")
        swipe(540, 1500, 540, 700, 500, wait=1.0)
        swipe(540, 1500, 540, 700, 500, wait=1.0)
        snap("56d-video-danmaku-settings-filters")
        swipe(540, 1500, 540, 700, 500, wait=1.0)
        swipe(540, 1500, 540, 700, 500, wait=1.0)
        snap("56e-video-danmaku-settings-bottom")
        if find_node("完成", exact=True):
            tap_text("完成", exact=True, wait=0.8)
        else:
            back(1, 0.7)
        player_open_more_action("字幕样式")
        snap("58-video-subtitle-style")
        dismiss_dialog()
        player_open_more_action("投屏")
        snap("64-cast-dialog")
        dismiss_dialog()
        player_open_more_action("缓存")
        snap("65-download-selection-dialog")
        dismiss_dialog()
        player_open_more_action("锁定屏幕")
        snap("62-video-player-locked")
        n = find_node("解锁", role="desc", exact=True)
        if n:
            tap_node(n, "解锁", wait=0.6)
        n = find_node("发弹幕", role="desc", exact=True, ymin=680, ymax=920)
        if n:
            tap_node(n, "发弹幕", wait=0.9)
            snap("63-send-danmaku")
            dismiss_dialog()
        player_show_controls()
        tap_xy(1016, 673, wait=2.0)
        snap("66-video-player-fullscreen")
        back(1, 1.2)

    safe("video:player", video_player)

    def video_interactions():
        restart_app(4.5)
        deeplink("bilibili://video/BV1G8UDzvEcR", wait=7.0)
        sleep(2.0)
        for label, name, dismiss_text in [
            ("更多", "69-interaction-more-menu", "取消"),
            ("投币", "69b-video-coin-dialog", "取消"),
            ("收藏", "69c-video-favorite-dialog", "取消"),
            ("分享", "69d-video-share-dialog", "关闭"),
        ]:
            node = find_interaction(label)
            if node:
                tap_node(node, f"interaction:{label}", wait=0.9)
                snap(name)
                if find_node(dismiss_text, exact=True):
                    tap_text(dismiss_text, exact=True, wait=0.7)
                else:
                    back(1, 0.7)
            else:
                raise RuntimeError(f"interaction missing: {label}")
        tabs = find_node("简介", role="text", exact=True, ymin=600, ymax=900)
        if tabs:
            tap_node(tabs, "简介", wait=1.0)
        n = find_node("展开", role="text", exact=True)
        if n:
            tap_node(n, "展开简介", wait=1.0)
            snap("166-video-detail-expanded")
        else:
            raise RuntimeError("expand intro not visible")
        for _ in range(5):
            n = find_node("展开全部", role="text", exact=True)
            if n and 400 < n["center"][1] < 2100:
                tap_node(n, "展开全部", wait=1.0)
                snap("167-video-collection-expanded")
                break
            swipe(540, 1900, 540, 900, 500, wait=0.8)
        else:
            raise RuntimeError("collection expand-all not visible")
        for _ in range(8):
            if find_node("相关推荐", exact=True):
                break
            swipe(540, 1900, 540, 700, 500, wait=0.8)
        snap("168-video-detail-related")
        for _ in range(8):
            swipe(540, 700, 540, 1950, 350, wait=0.4)
        comment_tab = find_node("评论", role="text", exact=False, ymin=600, ymax=900)
        if not comment_tab:
            raise RuntimeError("comments tab not visible")
        tap_node(comment_tab, "comments tab", wait=3.2)
        snap("67-video-comments")
        snap("67b2-video-comments-toolbar")
        cnode = find_node("comment_composer_trigger", role="rid", exact=True)
        if not cnode:
            cnode = next(
                (x for x in parse_nodes() if x["text"] == "发一条友善的评论…"), None
            )
        if cnode:
            tap_node(cnode, "comment composer", wait=1.0)
            snap("67a-video-comment-composer")
            dismiss_dialog()
        else:
            log_error("video:composer", RuntimeError("comment composer trigger not found"))
        for label, name in [
            ("最新", "67c-video-comments-latest"),
            ("UP主", "67d-video-comments-filter-up"),
            ("VIP", "67e-video-comments-filter-vip"),
            ("含链接", "67f-video-comments-filter-links"),
        ]:
            select_comment_chip(label)
            snap(name)
        for label in ("全部", "最热"):
            try:
                select_comment_chip(label)
            except Exception:
                pass
        for n in parse_nodes():
            if n["desc"] == "更多操作" and 700 < n["center"][1] < 2100:
                tap_node(n, "comment more", wait=0.9)
                snap("68-comment-more-menu")
                back(1, 0.7)
                return
        raise RuntimeError("comment more button not visible")

    safe("video:interactions-comments", video_interactions)


def phase_account():
    print("== phase account ==")
    safe(
        "account:mine",
        lambda: (
            restart_app(5.0),
            bottom_tab("我的", wait=2.5),
            snap("81-mine-logged-in", require=SELF_NAME or None, timeout=10),
            tap_text("添加到桌面", wait=1.2),
            snap("129-add-to-home-dialog"),
            dismiss_dialog(),
        ),
    )

    def downloads():
        deeplink("bilibili://downloads", wait=3.5)
        snap("120-downloads")
        tap_text("管理离线存储", wait=1.2)
        snap("120b-downloads-storage-dialog")
        if find_node("清理缓存", exact=True):
            tap_text("清理缓存", exact=True, wait=0.9)
            snap("120c-downloads-clear-cache-dialog")
            dismiss_dialog()
        else:
            back(1, 0.7)

    safe("account:downloads", downloads)

    def account_center():
        deeplink("bilibili://account", wait=4.0)
        snap("124-account-management-logged-in")
        n = next(
            (
                x
                for x in parse_nodes()
                if x["text"] == "设置" and x["clickable"] and x["center"][1] > 500
            ),
            None,
        )
        if not n:
            swipe(540, 1900, 540, 650, 450, wait=0.8)
            n = next(
                (
                    x
                    for x in parse_nodes()
                    if x["text"] == "设置" and x["clickable"] and x["center"][1] > 350
                ),
                None,
            )
        if not n:
            raise RuntimeError("role settings button not visible")
        tap_node(n, "role-settings", wait=0.8)
        snap("126-account-role-menu")
        back(1, 0.7)
        for _ in range(3):
            swipe(540, 1900, 540, 650, 450, wait=0.8)
        snap("124b-account-management-bottom")
        if find_node("读取安全记录", exact=True):
            tap_text("读取安全记录", exact=True, wait=4.0)
            snap("124c-account-security-records")
            swipe(540, 1900, 540, 650, 450, wait=0.8)
        for label, name in [
            ("退出登录", "124d-account-logout-confirm"),
            ("移除本地账号", "124e-account-remove-confirm"),
        ]:
            node = find_node(label, exact=True)
            if not node:
                swipe(540, 1900, 540, 650, 450, wait=0.8)
                node = find_node(label, exact=True)
            if node:
                tap_node(node, label, wait=0.9)
                snap(name)
                dismiss_dialog()

    safe("account:center", account_center)


def phase_library():
    print("== phase library ==")

    def history():
        deeplink("bilibili://history", wait=4.2)
        snap("121-history")
        for label, name in [
            ("视频", "121b-history-video-tab"),
            ("直播", "121c-history-live-tab"),
        ]:
            if find_node(label, exact=True):
                tap_text(label, exact=True, wait=2.0)
                snap(name)
        if find_node("全部", exact=True):
            tap_text("全部", exact=True, wait=1.8)
        if find_node("历史记录菜单", role="desc"):
            tap_desc("历史记录菜单", wait=0.8)
            tap_text("多选", exact=True, wait=0.8)
            snap("121f-history-multiselect")
            tap_desc("历史记录菜单", wait=0.8)
            tap_text("完成多选", exact=True, wait=0.8)
        if find_node("搜索历史记录", role="desc"):
            tap_desc("搜索历史记录", wait=1.0)
            ed = next((x for x in parse_nodes() if "EditText" in x["cls"]), None)
            if ed:
                tap_node(ed, "history search input", wait=0.5)
            input_text("ASMR")
            keyevent(66, 3.0)
            snap("121d-history-search-results")

    safe("library:history", history)

    def favorites():
        deeplink("bilibili://favorites", wait=4.2)
        snap("122-favorites")
        if find_node("排序", exact=True):
            tap_text("排序", wait=0.8)
            snap("122c-favorites-sort")
            back(1, 0.7)
        if find_node("新建", exact=True):
            tap_text("新建", wait=0.9)
            snap("122d-favorites-new-dialog")
            dismiss_dialog()
        if find_node("默认收藏夹", exact=True):
            tap_text("默认收藏夹", wait=4.0)
            snap("122b-favorite-detail")
            swipe(540, 1900, 540, 700, 500, wait=1.2)
            snap("122b2-favorite-detail-scrolled")

    safe("library:favorites", favorites)

    def later():
        deeplink("bilibili://later", wait=4.2)
        snap("123-later")
        for n in parse_nodes():
            if n["desc"] == "更多操作" and n["center"][1] > 350:
                tap_node(n, "item more", wait=0.8)
                snap("123b-later-item-menu")
                back(1, 0.7)
                break
        n = find_node("更多操作", role="desc", exact=True, ymax=320) or find_node(
            "更多操作", role="desc", exact=True
        )
        if n:
            tap_node(n, "top more", wait=0.8)
            if find_node("多选", exact=True):
                tap_text("多选", exact=True, wait=0.8)
                snap("123c-later-multiselect")
                if find_node("完成", exact=True):
                    tap_text("完成", exact=True, wait=0.6)
        if find_node("未看完", exact=False):
            tap_text("未看完", exact=False, wait=1.2)
            snap("123d-later-unfinished")

    safe("library:later", later)


def phase_subscriptions():
    print("== phase subscriptions ==")

    def subscriptions():
        restart_app(5.0)
        bottom_tab("我的", wait=2.5)
        tap_text("订阅", wait=4.0)
        snap("127-subscriptions")
        for label, name in [
            ("番剧", "127b-subscriptions-bangumi"),
            ("影视", "127c-subscriptions-cinema"),
        ]:
            if find_node(label, exact=True):
                tap_text(label, exact=True, wait=3.0)
                snap(name)
        if find_node("合集", exact=True):
            tap_text("合集", exact=True, wait=3.0)
        for n in parse_nodes():
            if n["desc"] == "更多操作" and n["center"][1] > 350:
                tap_node(n, "subscription more", wait=0.8)
                snap("127d-subscriptions-item-menu")
                back(1, 0.7)
                return
        raise RuntimeError("subscription item more not visible")

    safe("subscriptions:list", subscriptions)

    def my_comments():
        restart_app(5.0)
        bottom_tab("我的", wait=2.5)
        tap_text("我的评论", wait=3.8)
        snap("128-my-comments")
        for label, name in [
            ("硬币记录", "128b-my-coins"),
            ("经验记录", "128c-my-exp"),
        ]:
            if find_node(label, exact=True):
                tap_text(label, exact=True, wait=2.5)
                snap(name)

    safe("subscriptions:my-comments", my_comments)


def select_space_tab(label):
    for _ in range(12):
        for n in parse_nodes():
            if n["text"].strip() == label and 940 <= n["center"][1] <= 1050:
                tap_node(n, f"space tab {label}", wait=3.2)
                return True
        swipe(960, 995, 180, 995, 500, wait=0.8)
    raise RuntimeError(f"space tab not visible: {label}")


def relation_menu(item):
    tap_desc("列表菜单", wait=0.8)
    tap_text(item, exact=True, wait=0.8)


def tap_relation_tab(label):
    n = find_node(label, exact=False, ymin=240, ymax=560)
    if not n:
        raise RuntimeError(f"relation tab not visible: {label}")
    tap_node(n, f"relation tab {label}", wait=3.0)


def open_self_space():
    if SELF_MID <= 0:
        raise RuntimeError("BILIGLASS_SELF_MID is not configured")
    deeplink(f"bilibili://space/{SELF_MID}", wait=5.0)


def phase_space():
    print("== phase space ==")

    def space_profile():
        restart_app(5.0)
        open_self_space()
        snap("130-member-space-home", require=SELF_NAME or None, timeout=10)
        if find_node("编辑资料", exact=True):
            tap_text("编辑资料", wait=2.6)
            snap("130b-edit-profile")
            ui_back(1.5)
        n = wait_for("空间隐私", timeout=6.0, role="text", exact=True)
        if not n:
            swipe(540, 1900, 540, 700, 450, wait=0.9)
            n = find_node("空间隐私", exact=True)
        if n:
            tap_node(n, "空间隐私", wait=3.0)
            snap("130c-space-privacy")
            swipe(540, 1900, 540, 700, 450, wait=0.9)
            snap("130d-space-privacy-lower")
            ui_back(1.5)

    safe("space:profile", space_profile)

    def space_search():
        open_self_space()
        top_search = find_node("搜索", role="desc", exact=True, ymin=0, ymax=350)
        if not top_search:
            raise RuntimeError("top search not found")
        tap_node(top_search, "top search", wait=2.2)
        snap("150a-member-search-empty")
        inp = find_node("space_search_input", role="rid", exact=True) or next(
            (x for x in parse_nodes() if "EditText" in x["cls"]), None
        )
        if not inp:
            raise RuntimeError("space search input not found")
        tap_node(inp, "space search input", wait=0.5)
        input_text("AI", 0.8)
        keyevent(66, 3.5)
        snap("150b-member-search-results")
        for _ in range(4):
            if find_node("主页", exact=True, ymin=900, ymax=1100):
                break
            back(1, 1.0)

    safe("space:search", space_search)

    def space_tabs():
        restart_app(5.0)
        open_self_space()
        tabs = [
            ("动态", "132-member-space-dynamics"),
            ("投稿", "131-member-space-video"),
            ("收藏", "138-member-space-favorites"),
            ("追番", "139-member-space-bangumi"),
            ("图文", "133-member-space-opus"),
            ("专栏", "134-member-space-articles"),
            ("音频", "135-member-space-audio"),
            ("漫画", "136-member-space-comic"),
            ("课堂", "137-member-space-cheese"),
            ("喜欢", "140-member-space-likes"),
            ("投币", "141-member-space-coins"),
            ("店铺", "142-member-space-shop"),
            ("充电榜", "143-member-space-charging"),
            ("大航海", "144-member-space-guards"),
            ("粉丝勋章", "145-member-space-medals"),
        ]
        for label, name in tabs:
            safe(
                name,
                lambda l=label, n=name: (
                    select_space_tab(l),
                    snap(n),
                ),
            )

    safe("space:tabs", space_tabs)

    def space_relations():
        restart_app(5.0)
        open_self_space()
        n = find_node("关注", exact=True, ymin=400, ymax=900)
        if not n:
            raise RuntimeError("follow stat not visible")
        tap_node(n, "follow stat", wait=3.5)
        snap("146-member-relations-following")
        relation_menu("最常访问")
        snap("146b-relations-most-visited")
        relation_menu("批量选择")
        snap("146c-relations-batch-select")
        relation_menu("退出批量选择")
        for label, name in [
            ("粉丝", "147-member-relations-fans"),
            ("黑名单", "148-member-relations-blacklist"),
            ("共同关注", "149-member-relations-common"),
        ]:
            safe(
                name,
                lambda l=label, n=name: (
                    tap_relation_tab(l),
                    snap(n),
                ),
            )
        restart_app(5.0)
        deeplink("bilibili://space/546195", wait=5.0)
        snap("130e-other-member-space")

    safe("space:relations", space_relations)


def phase_settings():
    print("== phase settings ==")
    safe(
        "settings:directory",
        lambda: (
            restart_app(5.0),
            deeplink("bilibili://settings", wait=3.5),
            snap("90-settings-directory", require="设置"),
        ),
    )

    def appearance():
        open_section("外观")
        snap("91-settings-appearance")
        n = find_node("跟随系统", exact=True)
        if not n:
            raise RuntimeError("theme preview mode not visible")
        tap_node(n, "theme mode", wait=0.8)
        snap("111-settings-choice-menu")
        back(1, 0.7)
        ui_back(1.0)

    safe("settings:appearance", appearance)

    def typography():
        try:
            deeplink("bilibili://settings", wait=3.0)
            open_section("字体与显示")
            snap("92-settings-typography")
            n = find_scroll("字体管理", max_scrolls=6)
            if n:
                tap_node(n, "字体管理", wait=2.0)
                snap("102-settings-font-manager")
                ui_back(1.0)
            ed = next((x for x in parse_nodes() if "EditText" in x["cls"]), None)
            if ed:
                tap_node(ed, "custom font input", wait=0.7)
                input_text("testfont", 1.0)
                snap("92b-settings-custom-font-editing")
                back(1, 0.8)
                clear_field(10)
            tap_xy(475, 557, wait=1.2)
            wait_for("1.30x", role="text", exact=False, timeout=4)
            snap("92c-settings-font-scale-custom")
            tap_xy(965, 900, wait=1.2)
            if not wait_for("700", role="text", exact=True, timeout=3):
                tap_xy(985, 805, wait=1.0)
            snap("92d-settings-font-weight-heavy")
            tap_xy(550, 1182, wait=1.2)
            if not wait_for("dp", role="text", exact=False, timeout=3):
                tap_xy(760, 1087, wait=1.0)
            snap("92e-settings-card-width-custom")
            ui_back(1.3)
            wait_for("设置", role="text", exact=True, timeout=6)
            snap("90b-settings-directory-large-font", require="设置")
        finally:
            safe("settings:restore-font", restore_font_defaults)

    safe("settings:typography", typography)

    def navigation():
        deeplink("bilibili://settings", wait=3.0)
        open_section("首页与导航")
        snap("93-settings-navigation")
        n = find_node("自动", exact=True)
        if n:
            tap_node(n, "nav style", wait=0.8)
            snap("93b-settings-nav-style-menu")
            back(1, 0.7)
        swipe(540, 1900, 540, 650, 500, wait=0.8)
        snap("112b-settings-root-tab-order")
        ui_back(1.0)

    safe("settings:navigation", navigation)

    def playback():
        open_section("播放")
        snap("94-settings-playback")
        swipe(540, 1900, 540, 650, 500, wait=0.8)
        snap("94b-settings-playback-mid1")
        swipe(540, 1900, 540, 650, 500, wait=0.8)
        snap("94c-settings-playback-mid2")
        scroll_to_top(3)
        n = find_scroll("默认音频质量", max_scrolls=6)
        if not n:
            raise RuntimeError("默认音频质量 not found")
        tap_node(n, "默认音频质量", wait=1.0)
        snap("94e-settings-audio-quality-menu", require="杜比全景声")
        back(1, 0.8)
        ui_back(1.0)

    safe("settings:playback", playback)

    def danmaku():
        open_section("弹幕")
        snap("95-settings-danmaku")
        ui_back(1.0)

    safe("settings:danmaku", danmaku)

    def network():
        try:
            open_section("网络")
            snap("96-settings-network")
            n = find_node("跟随系统", role="text", exact=True)
            if n:
                tap_node(n, "proxy mode", wait=0.8)
                snap("96d-settings-proxy-mode-menu")
                back(1, 0.7)
            plus = find_node("+", role="text", exact=True) or find_node(
                "+", role="text", exact=False
            )
            if plus:
                tap_node(plus, "retry plus", wait=0.8)
                wait_for("3", role="text", exact=True, timeout=3)
                snap("96b-settings-number-increment")
                minus = find_node("−", role="text", exact=True) or find_node(
                    "-", role="text", exact=True
                )
                if minus:
                    tap_node(minus, "retry minus", wait=0.8)
                    wait_for("2", role="text", exact=True, timeout=3)
            edits = [x for x in parse_nodes() if "EditText" in x["cls"]]
            if len(edits) >= 2:
                delay = edits[1]
                tap_node(delay, "重试延迟输入", wait=0.5)
                keyevent(123)
                for _ in range(4):
                    keyevent(67)
                input_text("750", 1.0)
                snap("96c-settings-number-edit")
                back(1, 0.8)
                ui_back(1.0)
                open_section("网络")
            n = find_node("跟随系统", role="text", exact=True)
            if not n:
                raise RuntimeError("proxy mode value not visible")
            tap_node(n, "代理模式", wait=0.8)
            manual = find_node("手动代理", role="text", exact=True)
            if not manual:
                raise RuntimeError("手动代理 option not visible")
            tap_node(manual, "手动代理", wait=1.2)
            wait_for("代理主机", role="text", exact=True, timeout=5)
            snap("96e-settings-proxy-manual")
            host = next(
                (
                    x
                    for x in parse_nodes()
                    if "EditText" in x["cls"] and x["text"] == "127.0.0.1"
                ),
                None,
            )
            if host:
                tap_node(host, "代理主机输入", wait=0.8)
                sleep(0.5)
            snap("96f-settings-proxy-filled")
            back(1, 0.8)
            n = find_node("手动代理", role="text", exact=True)
            if n:
                tap_node(n, "代理模式", wait=0.8)
                follow = find_node("跟随系统", role="text", exact=True)
                if follow:
                    tap_node(follow, "跟随系统", wait=1.0)
            ui_back(1.0)
        finally:
            pass
    safe("settings:network", network)

    def privacy():
        open_section("隐私与过滤")
        snap("97-settings-privacy")
        for name in (
            "97b-settings-privacy-lower",
            "97c-settings-privacy-mid",
            "97d-settings-privacy-mid2",
        ):
            swipe(540, 1900, 540, 650, 500, wait=0.8)
            snap(name)
        target = find_by_text_fragment("内容过滤", steps=16, step_px=650)
        snap("97e-settings-privacy-bottom")
        if not target:
            raise RuntimeError("content filter action missing")
        tap_node(target, "内容过滤", wait=2.5)
        snap("104-filter-settings-top")
        swipe(540, 1900, 540, 750, 450, wait=0.9)
        snap("104b-filter-settings-lower")
        field = find_node("filter_ban_regex", role="rid", exact=True)
        if not field:
            edits = [
                x
                for x in parse_nodes()
                if "EditText" in x["cls"] and x["center"][1] > 900
            ]
            field = edits[-1] if edits else None
        if field:
            tap_node(field, "regex", wait=0.6)
            input_text("[", 0.8)
            snap("104c-filter-settings-invalid-regex")
            n = find_node("保存并生效", role="text", exact=True)
            if n:
                tap_node(n, "保存并生效", wait=1.0)
            snap("104d-filter-settings-invalid-regex-save")
            keyevent(67, 0.8)
            n = find_node("保存并生效", role="text", exact=True)
            if n:
                tap_node(n, "保存并生效", wait=1.2)
            snap("104e-filter-settings-restored")
        ui_back(1.1)
        ui_back(1.1)

    safe("settings:privacy", privacy)

    def storage():
        deeplink("bilibili://settings", wait=3.0)
        open_section("存储与备份")
        snap("98-settings-storage")
        for label, name in [
            ("导出设置归档", "105-settings-archive-export"),
            ("导入设置归档", "106-settings-archive-import"),
            ("WebDAV 备份", "107-settings-archive-webdav"),
        ]:
            n = find_by_text_fragment(label, steps=6, step_px=500)
            if not n:
                raise RuntimeError(f"storage action missing: {label}")
            tap_node(n, label, wait=2.2)
            snap(name)
            ui_back(1.1)
        ui_back(1.1)

    safe("settings:storage", storage)

    def diagnostics():
        open_section("日志与关于")
        snap("99-settings-diagnostics")
        for label, name in [
            ("诊断日志", "108-settings-logs"),
            ("网络测速", "109-settings-network-speed"),
            ("关于 BiliGlass", "110-settings-about"),
        ]:
            n = find_by_text_fragment(label, steps=6, step_px=500)
            if not n:
                raise RuntimeError(f"diagnostics action missing: {label}")
            tap_node(n, label, wait=2.2)
            snap(name)
            ui_back(1.1)
        ui_back(1.1)

    safe("settings:diagnostics", diagnostics)

    def settings_search():
        deeplink("bilibili://settings", wait=3.0)
        root_top()
        ed = next((x for x in parse_nodes() if "EditText" in x["cls"]), None)
        if not ed:
            ed = find_node("搜索设置", exact=True)
        if not ed:
            raise RuntimeError("settings search input not found")
        tap_node(ed, "settings search", wait=0.4)
        input_text("font", 1.5)
        snap("100-settings-search")
        n = find_node("清空搜索", role="desc")
        if n:
            tap_node(n, "清空搜索", wait=0.5)
        else:
            clear_field(8)
        input_text("zzz", 1.2)
        snap("101-settings-search-empty")

    safe("settings:search", settings_search)


def phase_gallery():
    print("== phase gallery ==")

    def gallery_shot(theme, large=False, action=None, wait=1.7):
        gallery(theme=theme, large=large, wait=wait)
        if action:
            action()

    def gallery_pair(name, desc, large=False, action=None):
        gallery_shot("light", large=large, action=action)
        texts = ui_texts()
        _shot_file(f"{name}-light.png", desc, "light", texts=texts)
        gallery_shot("dark", large=large, action=action)
        _shot_file(f"{name}-dark.png", desc, "dark", texts=texts)

    def basic_gallery():
        for theme, name, desc in [
            ("light", "160-gallery-light", "Gallery · 浅色"),
            ("dark", "161-gallery-dark", "Gallery · 深色"),
            ("black", "162-gallery-black", "Gallery · 纯黑"),
        ]:
            gallery_shot(theme)
            _shot_file(f"{name}.png", desc, theme, texts=ui_texts())

    safe("gallery:themes", basic_gallery)
    safe("163-gallery-large-font", lambda: gallery_pair("163-gallery-large-font", "Gallery · 大字体", large=True))

    def open_menu():
        tap_desc("更多", wait=0.7)

    safe("164-gallery-menu", lambda: gallery_pair("164-gallery-menu", "Gallery · 更多菜单", action=open_menu))

    def scroll_bottom():
        swipe(540, 1900, 540, 650, 500, wait=0.7)
        swipe(540, 1900, 540, 650, 500, wait=0.7)
        swipe(540, 1900, 540, 650, 500, wait=0.7)

    safe("165-gallery-bottom", lambda: gallery_pair("165-gallery-bottom", "Gallery · 页面底部", action=scroll_bottom))


PHASES = {
    "home": phase_home,
    "dynamics": phase_dynamics,
    "live": phase_live,
    "search_web": phase_search_web,
    "login_qr": phase_login_qr,
    "video": phase_video,
    "account": phase_account,
    "library": phase_library,
    "subscriptions": phase_subscriptions,
    "messages": None,
    "space": phase_space,
    "settings": phase_settings,
    "gallery": phase_gallery,
}


def phase_messages():
    print("== phase messages ==")

    def message_tabs():
        restart_app(5.0)
        deeplink("bilibili://message?tab=reply", wait=4.5)
        snap("125-message-center-reply")
        for labels, name in [
            (("回复我的", "回复"), "125-message-center-reply"),
            (("@我", "@我的"), "125b-message-at"),
            (("收到的赞", "赞"), "125c-message-like"),
            (("系统通知", "系统"), "125d-message-system"),
        ]:
            n = None
            for label in labels:
                n = find_node(label, exact=True, ymin=250, ymax=750)
                if n:
                    tap_node(n, label, wait=2.8)
                    break
            if n and name != "125-message-center-reply":
                snap(name)
        for n in parse_nodes():
            if n["desc"] == "更多操作" and n["center"][1] > 350:
                tap_node(n, "message more", wait=0.8)
                snap("125e-message-item-menu")
                back(1, 0.7)
                return
        raise RuntimeError("message item more not visible")

    safe("messages:tabs", message_tabs)

    def whisper():
        deeplink("bilibili://message?tab=reply", wait=4.0)
        opened = False
        for _ in range(5):
            n = find_node("全部私信", exact=True)
            if n and 300 < n["center"][1] < 2100:
                tap_node(n, "全部私信", wait=3.2)
                opened = True
                break
            swipe(540, 1900, 540, 900, 500, wait=0.9)
        if not opened:
            n = find_node("打开私信", exact=True)
            if n:
                tap_node(n, "打开私信", wait=3.2)
                opened = True
        if not opened:
            raise RuntimeError("whisper entry not found")
        snap("125f-whisper-list")
        if find_node("未读", exact=True):
            tap_text("未读", exact=True, wait=2.2)
            snap("125f2-whisper-unread")
            if find_node("全部", exact=True):
                tap_text("全部", exact=True, wait=2.0)
        n = next(
            (x for x in parse_nodes() if x["desc"] == "会话操作"),
            None,
        )
        if n:
            tap_node(n, "会话操作", wait=0.8)
            snap("125f3-whisper-conversation-menu")
            back(1, 0.7)
        else:
            raise RuntimeError("conversation menu not found")
        nodes = [
            n
            for n in parse_nodes()
            if 450 < n["center"][1] < 1400 and n["text"]
        ]
        seen = set()
        opened_conv = False
        for n in nodes:
            t = n["text"].strip()
            if t in ("全部", "未读", "免打扰", "已折叠", "私信") or t in seen:
                continue
            seen.add(t)
            if 2 <= len(t) <= 16:
                tap_node(n, f"conversation {t}", wait=3.8)
                opened_conv = True
                break
        if not opened_conv:
            tap_xy(320, 560, wait=3.8)
        snap("125g-whisper-detail")

    safe("messages:whisper", whisper)

    def message_settings():
        deeplink("bilibili://message?tab=reply", wait=3.0)
        n = find_node("消息设置", role="desc")
        if not n:
            raise RuntimeError("消息设置 not found")
        tap_node(n, "消息设置", wait=2.5)
        snap("103-settings-message-settings")
        for name in (
            "103b-settings-message-settings-scroll1",
            "103c-settings-message-settings-mid",
            "103d-settings-message-settings-bottom",
        ):
            swipe(540, 1900, 540, 650, 500, wait=0.9)
            snap(name)

    safe("messages:settings", message_settings)


PHASES["messages"] = phase_messages
