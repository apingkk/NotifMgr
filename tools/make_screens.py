#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
生成 README 用的宣传图（模拟界面，不是真机截图，应用名/数据均为示例）。
用法: python3 tools/make_screens.py [字体路径]
输出: docs/screenshots/*.png  (1080x2340)
"""
import os, sys, math
from PIL import Image, ImageDraw, ImageFont

FONT = sys.argv[1] if len(sys.argv) > 1 else "/workspace/apkbuild/fonts/NotoSansCJK-Regular.ttc"
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "docs", "screenshots")
os.makedirs(OUT, exist_ok=True)

W, H = 1080, 2340
S = 2.55                      # px per dp

def dp(v): return int(round(v * S))
def sp(v): return int(round(v * S * 0.92))

# ---- Material 3 深色（baseline 紫） ----
BG = (20, 18, 24)
SURF_LOW = (29, 27, 32)
SURF_HIGH = (43, 41, 48)
SURF_VAR = (73, 69, 79)
PRIMARY = (208, 188, 255)
PRIMARY_C = (79, 55, 139)
ON_PRIMARY_C = (234, 221, 255)
SEC_C = (74, 68, 88)
ON_SEC_C = (232, 222, 248)
ON_SURF = (230, 224, 233)
ON_VAR = (202, 196, 208)
OUTLINE = (147, 143, 153)
OUT_VAR = (73, 69, 79)

GREEN = (143, 191, 146); GREEN_BG = (34, 52, 36)
BLUE = (140, 180, 230); BLUE_BG = (30, 44, 62)
PURPLE = (180, 160, 230); PURPLE_BG = (48, 40, 68)
GRAY = (190, 187, 194); GRAY_BG = (44, 43, 47)
RED = (240, 170, 166)

_fc = {}
def font(size, bold=False):
    key = (size, bold)
    if key not in _fc:
        _fc[key] = ImageFont.truetype(FONT, size, index=2)   # 2 = Noto Sans CJK SC
    return _fc[key]

def text(d, xy, s, size, color, bold=False, anchor="la", maxw=None):
    f = font(size)
    kw = {}
    if bold:
        kw = dict(stroke_width=max(1, size // 28), stroke_fill=color)
    if maxw is not None and d.textlength(s, font=f) > maxw:
        # 只在超宽时截断并加省略号
        while len(s) > 1 and d.textlength(s + "…", font=f) > maxw:
            s = s[:-1]
        s += "…"
    d.text(xy, s, font=f, fill=color, anchor=anchor, **kw)
    return d.textlength(s, font=f)

def rrect(d, box, r, fill=None, outline=None, width=1):
    d.rounded_rectangle(box, radius=r, fill=fill, outline=outline, width=width)

def chip(d, x, y, label, fg, bg, size=12, padh=10, padv=4, r=8, outline=None, draw=True):
    f = font(sp(size))
    tw = int(d.textlength(label, font=f))
    h = sp(size) + dp(padv) * 2
    w = tw + dp(padh) * 2
    if draw:
        box = [x, y, x + w, y + h]
        rrect(d, box, dp(r), fill=bg, outline=outline, width=dp(1) if outline else 0)
        text(d, (x + w // 2, y + h // 2 - 1), label, sp(size), fg, bold=True, anchor="mm")
    return w, h

def csize(d, label, size=12, padh=10, padv=4):
    return chip(d, 0, 0, label, None, None, size=size, padh=padh, padv=padv, draw=False)

def pill(d, x, y, label, fg, bg, draw=True):
    return chip(d, x, y, label, fg, bg, size=12, padh=10, padv=5, r=14, draw=draw)

def tag(d, x, y, label, fg, bg, draw=True):
    return chip(d, x, y, label, fg, bg, size=11, padh=10, padv=4, r=8, draw=draw)

def icon(d, x, y, size, c1, c2, glyph, gsize=None, shape="round"):
    """圆角方形 app 图标"""
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    g = ImageDraw.Draw(im)
    # 竖向渐变
    for yy in range(size):
        t = yy / max(1, size - 1)
        col = tuple(int(c1[i] * (1 - t) + c2[i] * t) for i in range(3)) + (255,)
        g.line([(0, yy), (size, yy)], fill=col)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=int(size * 0.24), fill=255)
    im.putalpha(mask)
    d._image.paste(im, (x, y), im)
    gs = gsize or int(size * 0.46)
    text(d, (x + size // 2, y + size // 2 - 1), glyph, gs, (255, 255, 255), bold=True, anchor="mm")

def refresh_icon(d, cx, cy, r, color):
    bbox = [cx - r, cy - r, cx + r, cy + r]
    d.arc(bbox, start=40, end=330, fill=color, width=max(2, r // 4))
    # 箭头
    a = math.radians(40)
    px, py = cx + r * math.cos(a), cy + r * math.sin(a)
    d.polygon([(px + r * 0.55, py - r * 0.05), (px - r * 0.30, py - r * 0.55), (px - r * 0.05, py + r * 0.45)], fill=color)

def menu_icon(d, cx, cy, r, color):
    rr = max(2, r // 3)
    for dy in (-r, 0, r):
        d.ellipse([cx - rr, cy + dy - rr, cx + rr, cy + dy + rr], fill=color)

def bar(d, y):
    """状态栏"""
    text(d, (dp(22), y), "09:41", sp(14), ON_SURF, bold=True, anchor="lm")
    # 信号 / 电池
    for i in range(4):
        h = dp(4 + i * 2.5)
        d.rounded_rectangle([W - dp(118) + i * dp(6), y - h, W - dp(118) + i * dp(6) + dp(4), y], radius=2, fill=ON_SURF)
    rrect(d, [W - dp(84), y - dp(9), W - dp(52), y + dp(9)], dp(4), outline=ON_SURF, width=dp(1.5))
    d.rounded_rectangle([W - dp(81), y - dp(6), W - dp(70), y + dp(6)], radius=dp(2), fill=ON_SURF)
    d.rounded_rectangle([W - dp(50), y - dp(4), W - dp(47), y + dp(4)], radius=dp(1.5), fill=ON_SURF)

def topbar(d, title, back=False, refresh=True, y=dp(56)):
    if back:
        text(d, (dp(30), y), "←", sp(22), ON_SURF, anchor="lm")
        tx = dp(64)
    else:
        tx = dp(16)
    text(d, (tx, y), title, sp(21), ON_SURF, bold=True, anchor="lm")
    if refresh:
        refresh_icon(d, W - dp(30), y, dp(9), ON_SURF)
    return y + dp(28)

def screen():
    im = Image.new("RGB", (W, H), BG)
    return im, ImageDraw.Draw(im)

def save(im, name):
    p = os.path.join(OUT, name)
    im.save(p, "PNG", optimize=True)
    print("saved", p, os.path.getsize(p) // 1024, "KB")

# ---------------------------------------------------------------- 1. 通知管理主页
def s_home():
    im, d = screen()
    bar(d, dp(26))
    y = dp(64)
    text(d, (dp(16), y), "通知管理", sp(24), ON_SURF, bold=True, anchor="lm")
    # 右侧胶囊 + 图标
    x = W - dp(16)
    menu_icon(d, x - dp(12), y, dp(2.2), ON_SURF)
    refresh_icon(d, x - dp(58), y, dp(9), ON_SURF)
    w1, h1 = csize(d, "▶ 运行", size=12, padh=10, padv=5)
    x2 = x - dp(92) - w1 - dp(10)
    pill(d, x2, y - h1 // 2, "▶ 运行", ON_PRIMARY_C, PRIMARY_C)
    # "Root ▾"：▾ 字形缺字，改成手画小三角
    w2, _ = csize(d, "Root", size=12, padh=10, padv=5)
    bx = x2 - w2 - dp(6) - dp(14)
    rrect(d, [bx, y - h1 // 2, bx + w2 + dp(14), y - h1 // 2 + h1], dp(14), fill=PRIMARY_C)
    text(d, (bx + dp(12), y), "Root", sp(12), ON_PRIMARY_C, bold=True, anchor="lm")
    tx = bx + dp(12) + int(d.textlength("Root", font=font(sp(12)))) + dp(4)
    d.polygon([(tx, y - dp(2.5)), (tx + dp(7), y - dp(2.5)), (tx + dp(3.5), y + dp(2.5))], fill=ON_PRIMARY_C)

    text(d, (dp(16), y + dp(34)), "监听器已连接 · 点应用看它的通知类别和正在用的通知", sp(13), ON_VAR)
    y += dp(62)

    apps = [
        ("微", (46, 173, 91), (24, 120, 62), "微信", "3 条通知 · 6 个类别",
         [("响铃 1", BLUE, BLUE_BG), ("静默 2", PURPLE, PURPLE_BG)]),
        ("Q", (18, 170, 235), (10, 110, 190), "QQ", "5 条通知 · 8 个类别",
         [("横幅 2", GREEN, GREEN_BG), ("响铃 3", BLUE, BLUE_BG)]),
        ("T", (38, 150, 210), (18, 100, 170), "Telegram", "2 条通知 · 4 个类别",
         [("响铃 2", BLUE, BLUE_BG)]),
        ("云", (230, 60, 60), (170, 20, 30), "网易云音乐", "1 条通知 · 3 个类别",
         [("静默 1", PURPLE, PURPLE_BG)]),
        ("高", (30, 170, 250), (10, 120, 200), "高德地图", "1 条通知 · 2 个类别",
         [("静默 1", PURPLE, PURPLE_BG)]),
        ("哔", (251, 114, 153), (220, 70, 120), "哔哩哔哩", "2 条通知 · 5 个类别",
         [("横幅 1", GREEN, GREEN_BG), ("静默 1", PURPLE, PURPLE_BG)]),
    ]
    for g, c1, c2, name, sub, tags in apps:
        ch = dp(102)
        rrect(d, [dp(16), y, W - dp(16), y + ch], dp(20), fill=SURF_LOW)
        icon(d, dp(16) + dp(10), y + dp(14), dp(52), c1, c2, g)
        tx = dp(16) + dp(10) + dp(52) + dp(14)
        text(d, (tx, y + dp(10)), name, sp(20), ON_SURF, bold=True)
        text(d, (tx, y + dp(42)), sub, sp(14), ON_VAR)
        cxp = tx
        for lab, fg, bg in tags:
            w, _ = tag(d, cxp, y + dp(68), lab, fg, bg)
            cxp += w + dp(8)
        y += ch + dp(8)

    text(d, (W // 2, H - dp(26)), "示意图 · 非真机截图", sp(11), OUT_VAR, anchor="mm")
    save(im, "01-notification-list.png")

# ---------------------------------------------------------------- 2. 应用通知详情
def s_detail():
    im, d = screen()
    bar(d, dp(26))
    y = topbar(d, "微信", back=True)
    y += dp(10)
    icon(d, dp(16), y, dp(44), (46, 173, 91), (24, 120, 62), "微", gsize=sp(20))
    hx = dp(16) + dp(44) + dp(12)
    text(d, (hx, y), "微信", sp(19), ON_SURF, bold=True)
    text(d, (hx, y + dp(26)), "版本 8.0.50", sp(13), ON_VAR)
    text(d, (W - dp(30), y + dp(22)), "ⓘ", sp(21), ON_VAR, anchor="mm")
    y += dp(44) + dp(18)

    # 允许通知卡片
    ch = dp(64)
    rrect(d, [dp(16), y, W - dp(16), y + ch], dp(20), fill=SURF_HIGH)
    text(d, (dp(16) + dp(18), y + ch // 2), "允许通知", sp(16), ON_SURF, bold=True, anchor="lm")
    sx, sy = W - dp(16) - dp(18) - dp(52), y + (ch - dp(32)) // 2
    rrect(d, [sx, sy, sx + dp(52), sy + dp(32)], dp(16), fill=PRIMARY)
    d.ellipse([sx + dp(0) + dp(52 - 22 - 5), sy + dp(5), sx + dp(52 - 5), sy + dp(27)], fill=(56, 30, 114))
    y += ch + dp(10)
    text(d, (dp(16), y), "总开关状态来自 root 读取；改开关请到系统设置。", sp(13), ON_VAR)
    y += dp(40)

    text(d, (dp(18), y), "类别", sp(14), ON_VAR, bold=True)
    y += dp(34)

    items = [
        ("新消息通知", "锁屏, 铃声", "3 条", None),
        ("音视频通话邀请通知", "横幅, 锁屏, 铃声", "1 条", None),
        ("其他通知", "静默通知", None, None),
        ("订阅号消息", "静默通知", None, "已隐藏"),
        ("Google Play services availability", "已关闭", None, None),
        ("折叠通知", "静默通知", None, None),
    ]
    for name, desc, cnt, hid in items:
        ch = dp(74)
        rrect(d, [dp(16), y, W - dp(16), y + ch], dp(20), fill=SURF_LOW)
        tx = dp(16) + dp(18)
        dim = desc in ("已关闭", "静默通知") and False
        text(d, (tx, y + dp(12)), name, sp(17), ON_VAR if desc == "已关闭" else ON_SURF, bold=True, maxw=W - dp(150))
        text(d, (tx, y + dp(41)), desc, sp(13), ON_VAR)
        rx = W - dp(16) - dp(18)
        text(d, (rx, y + ch // 2), "›", sp(18), ON_VAR, anchor="rm")
        rx -= dp(20)
        if cnt:
            w, _ = csize(d, cnt, size=12, padh=10, padv=4)
            chip(d, rx - w, y + ch // 2 - dp(13), cnt, PRIMARY, (49, 42, 70), size=12, padh=10, padv=4, r=10)
            rx -= w + dp(8)
        if hid:
            w, _ = csize(d, hid, size=12, padh=10, padv=4)
            chip(d, rx - w, y + ch // 2 - dp(13), hid, GRAY, GRAY_BG, size=12, padh=10, padv=4, r=10)
        y += ch + dp(8)

    y += dp(12)
    text(d, (dp(18), y), "点击类别：展开该类别下正在显示的通知，再点通知可关闭 / 延时 / 隐藏此类", sp(12), ON_VAR)
    text(d, (dp(18), y + dp(22)), "长按类别：打开系统类别设置页", sp(12), ON_VAR)

    text(d, (W // 2, H - dp(26)), "示意图 · 非真机截图", sp(11), OUT_VAR, anchor="mm")
    save(im, "02-notification-channels.png")

# ---------------------------------------------------------------- 3. 正在运行的应用
def s_running():
    im, d = screen()
    bar(d, dp(26))
    y = topbar(d, "正在运行", back=True)
    y += dp(6)

    # 内存卡片
    ch = dp(150)
    rrect(d, [dp(16), y, W - dp(16), y + ch], dp(20), fill=SURF_HIGH)
    text(d, (dp(16) + dp(16), y + dp(14)), "已用 8.6 GB / 总计 12.0 GB · 可用 3.4 GB", sp(15), ON_SURF, bold=True)
    by = y + dp(48)
    rrect(d, [dp(16) + dp(16), by, W - dp(16) - dp(16), by + dp(8)], dp(4), fill=SURF_VAR)
    rrect(d, [dp(16) + dp(16), by, dp(16) + dp(16) + int((W - dp(32) - dp(32)) * 0.72), by + dp(8)], dp(4), fill=PRIMARY)
    text(d, (dp(16) + dp(16), y + dp(66)), "RAM 来自系统 MemoryInfo · 应用 58 · 进程 74 · 服务 96 · 口径：PSS", sp(12), ON_VAR)
    cxp = dp(16) + dp(16)
    cy = y + ch - dp(38)
    for lab, fg, bg in [("前台 3", GREEN, GREEN_BG), ("可见 8", BLUE, BLUE_BG), ("服务 5", PURPLE, PURPLE_BG),
                        ("常驻 12", GRAY, GRAY_BG), ("缓存 30", GRAY, GRAY_BG)]:
        w, _ = tag(d, cxp, cy, lab, fg, bg)
        cxp += w + dp(8)
    y += ch + dp(10)

    text(d, (dp(16), y), "内存：卡片里是系统 RAM 统计。RSS 来自 ps，含共享页，通常偏大；", sp(12), ON_VAR)
    text(d, (dp(16), y + dp(20)), "PSS 来自 /proc/*/smaps_rollup，按比例分摊共享页，和系统设置里显示的一致。", sp(12), ON_VAR)
    y += dp(56)

    # 搜索框
    ch = dp(48)
    rrect(d, [dp(16), y, W - dp(16), y + ch], dp(12), outline=OUTLINE, width=dp(1))
    text(d, (dp(16) + dp(16), y + ch // 2), "搜索应用 / 包名 / 进程", sp(15), ON_VAR, anchor="lm")
    y += ch + dp(14)

    # 过滤 chips + RSS/PSS
    cxp = dp(16)
    for lab, sel in [("全部", True), ("用户", False), ("系统", False), ("有服务", False), ("仅缓存", False)]:
        if sel:
            w, _ = chip(d, cxp, y, lab, ON_SEC_C, SEC_C, size=13, padh=12, padv=6)
        else:
            w, _ = chip(d, cxp, y, lab, ON_VAR, BG, size=13, padh=12, padv=6, outline=OUTLINE)
        cxp += w + dp(8)
    tw, th = csize(d, "PSS", size=13, padh=12, padv=6)
    rw, _ = csize(d, "RSS", size=13, padh=12, padv=6)
    bx = W - dp(16) - (tw + rw + dp(4) + dp(4))
    rrect(d, [bx, y - dp(2), W - dp(16), y + th + dp(2)], dp(10), outline=OUTLINE, width=dp(1))
    chip(d, bx + dp(2), y, "RSS", ON_VAR, BG, size=13, padh=12, padv=6)
    chip(d, bx + dp(2) + rw + dp(2), y, "PSS", ON_SEC_C, SEC_C, size=13, padh=12, padv=6)
    y += th + dp(20)

    rows = [
        ("微", (46, 173, 91), (24, 120, 62), "微信", "com.tencent.mm", "服务", PURPLE, PURPLE_BG, "3 个进程 · 8 个服务 · PSS 397 MB"),
        ("管", (60, 130, 220), (30, 80, 170), "系统管家服务", "com.hihonor.systemmanager · 系统", "前台", GREEN, GREEN_BG, "2 个进程 · 12 个服务 · PSS 66 MB"),
        ("T", (38, 150, 210), (18, 100, 170), "Telegram", "org.telegram.messenger", "可见", BLUE, BLUE_BG, "1 个进程 · 2 个服务 · PSS 58 MB"),
        ("云", (230, 60, 60), (170, 20, 30), "网易云音乐", "com.netease.cloudmusic", "前台", GREEN, GREEN_BG, "1 个进程 · 1 个服务 · PSS 88 MB"),
        ("高", (30, 170, 250), (10, 120, 200), "高德地图", "com.autonavi.minimap", "服务", PURPLE, PURPLE_BG, "2 个进程 · 1 个服务 · PSS 102 MB"),
        ("哔", (251, 114, 153), (220, 70, 120), "哔哩哔哩", "tv.danmaku.bili", "缓存", GRAY, GRAY_BG, "1 个进程 · 0 个服务 · PSS 12 MB"),
    ]
    for g, c1, c2, name, pkg, st, sfg, sbg, sub in rows:
        ch = dp(92)
        rrect(d, [dp(16), y, W - dp(16), y + ch], dp(20), fill=SURF_LOW)
        icon(d, dp(16) + dp(12), y + dp(14), dp(44), c1, c2, g)
        tx = dp(16) + dp(12) + dp(44) + dp(12)
        text(d, (tx, y + dp(10)), name, sp(17), ON_SURF, bold=True)
        text(d, (tx, y + dp(38)), pkg, sp(12), ON_VAR, maxw=dp(210))
        w, _ = tag(d, 0, 0, st, sfg, sbg, draw=False)
        tag(d, W - dp(16) - dp(14) - w, y + dp(12), st, sfg, sbg)
        text(d, (tx, y + dp(60)), sub, sp(13), ON_VAR)
        y += ch + dp(8)

    save(im, "03-running-apps.png")

# ---------------------------------------------------------------- 4. 关于
def s_about():
    im, d = screen()
    bar(d, dp(26))
    y = topbar(d, "关于", back=True, refresh=False)
    y += dp(26)

    # 应用图标
    sz = dp(84)
    ix = (W - sz) // 2
    icon(d, ix, y, sz, (63, 71, 184), (122, 87, 214), "", shape="round")
    # 铃铛（矢量手绘，字体里没有 emoji）
    bcx, bcy = W // 2, y + sz // 2 + dp(2)
    bw = dp(26)
    d.pieslice([bcx - bw // 2, bcy - bw // 2 - dp(3), bcx + bw // 2, bcy + bw // 2 - dp(3)], 180, 360, fill=(255, 255, 255))
    d.rectangle([bcx - bw // 2, bcy - dp(4), bcx + bw // 2, bcy + bw // 2 - dp(4)], fill=(255, 255, 255))
    d.rounded_rectangle([bcx - bw // 2 - dp(4), bcy + bw // 2 - dp(6), bcx + bw // 2 + dp(4), bcy + bw // 2], radius=dp(3), fill=(255, 255, 255))
    d.ellipse([bcx - dp(4), bcy + bw // 2 + dp(1), bcx + dp(4), bcy + bw // 2 + dp(9)], fill=(255, 255, 255))
    d.rounded_rectangle([bcx - dp(2.5), bcy - bw // 2 - dp(6), bcx + dp(2.5), bcy - bw // 2], radius=dp(2), fill=(255, 255, 255))
    d.ellipse([ix + sz - dp(30), y + dp(6), ix + sz - dp(10), y + dp(26)], fill=(255, 213, 79))
    y += sz + dp(18)
    text(d, (W // 2, y), "通知管理", sp(26), ON_SURF, bold=True, anchor="ma")
    text(d, (W // 2, y + dp(44)), "v1.0.0", sp(15), ON_VAR, anchor="ma")
    y += dp(84)

    rows = [
        ("版本", "v1.0.0（versionCode 1）", ""),
        ("简介", "通知管理 + 通知类别 + 正在运行的应用",
         "按应用查看正在通知，展开通知类别；支持关闭 / 延时 / 隐藏此类通知；支持 Root / Shizuku / 普通（通知使用权）三种权限方式"),
        ("制作", "Kotlin + 原生 View（手写 Material 3 色板）",
         "无 Gradle / 无 Jetpack 依赖：aapt2 → kotlinc → d8 → zipalign → apksigner 手工构建；Android SDK 36 编译，最低 Android 8.0 (API 26)"),
        ("第三方库", "Shizuku API 13.1.5（MIT）", "仅 Shizuku 权限方式使用；不联网、不收集任何数据"),
        ("权限", "通知使用权 · QUERY_ALL_PACKAGES · Shizuku / Root（可选）",
         "通知使用权：读取与撤销通知；QUERY_ALL_PACKAGES：显示应用名与图标；Root / Shizuku：读取通知总开关、类别全集与运行中进程"),
        ("开源许可", "GPL-3.0", ""),
        ("源码 / 反馈", "github.com/your-name/NotifMgr", ""),
    ]
    pad = dp(18)
    # 先算高度
    total = 0
    for label, val, sub in rows:
        vlines = wrap(d, val, sp(15), W - dp(32) - 2 * pad)
        total += dp(14) + sp(12) + dp(4) + len(vlines) * int(sp(15) * 1.25)
        if sub:
            # 粗略按字数折行
            lines = max(1, math.ceil(d.textlength(sub, font=font(sp(12))) / (W - dp(32) - 2 * pad)))
            total += dp(4) + lines * sp(12) * 1.45
        total += dp(14)
    rrect(d, [dp(20), y, W - dp(20), y + int(total)], dp(20), fill=SURF_LOW)
    cy = y
    for i, (label, val, sub) in enumerate(rows):
        if i > 0:
            d.line([(dp(20) + pad, cy), (W - dp(20) - pad, cy)], fill=OUT_VAR, width=dp(1))
        cy += dp(14)
        text(d, (dp(20) + pad, cy), label, sp(12), ON_VAR)
        cy += sp(12) + dp(4)
        for ln in wrap(d, val, sp(15), W - dp(32) - 2 * pad):
            text(d, (dp(20) + pad, cy), ln, sp(15), ON_SURF)
            cy += int(sp(15) * 1.25)
        if sub:
            cy += dp(4)
            lines = wrap(d, sub, sp(12), W - dp(32) - 2 * pad - dp(4))
            for ln in lines:
                text(d, (dp(20) + pad, cy), ln, sp(12), ON_VAR)
                cy += int(sp(12) * 1.45)
        cy += dp(14)
    y += int(total) + dp(20)
    y = min(y, H - dp(78))
    text(d, (W // 2, y), "© 2026 通知管理", sp(12), ON_VAR, anchor="ma")

    text(d, (W // 2, H - dp(26)), "示意图 · 非真机截图", sp(11), OUT_VAR, anchor="mm")
    save(im, "04-about.png")

def wrap(d, s, size, maxw):
    f = font(size)
    out, cur = [], ""
    for ch in s:
        if d.textlength(cur + ch, font=f) > maxw and cur:
            out.append(cur); cur = ch
        else:
            cur += ch
    if cur:
        out.append(cur)
    return out

if __name__ == "__main__":
    s_home(); s_detail(); s_running(); s_about()
