#!/usr/bin/env python3
"""
generate_penguin.py  -  Penguin Floe: single-colour penguin sprite generator (Pillow only)

Outputs (default dir: client/assets):
    penguin.png          sprite sheet, 32x32 cells, 8 columns
    penguin.json         Phaser-style atlas (frames + "animations" block)
    penguin_preview.png  4x labelled preview (for eyeballing, not used by the game)

Animations (every one has its own real frames for down / up / left / right,
left is drawn explicitly into the sheet - not left to the engine to mirror):
    idle                       (facing down only)
    walk_{down,up,left,right}  6 frames
    slide_{...}                3 frames  (belly slide)
    push_{...}                 4 frames  (butt / bump / dash)
    hurt_{...}                 2 frames
    drown                      8 frames  (no direction)

Usage:  python tools/generate_penguin.py [--out client/assets]
"""
import argparse
import json
import math
import os

from PIL import Image, ImageDraw, ImageFont, ImageOps

CELL = 32
COLS = 8
DIRS = ["down", "up", "left", "right"]

# ----------------------------------------------------------------------------
# Palette (ONE colour variant)
# ----------------------------------------------------------------------------
def C(r, g, b, a=255):
    return (r, g, b, a)

OUTLINE   = C(12, 14, 28)
BODY      = C(40, 56, 104)
BODY_HI   = C(78, 104, 168)
BODY_LO   = C(28, 40, 78)
FLIPPER   = C(32, 46, 90)
FLIPPER_HI = C(60, 84, 142)
BELLY     = C(244, 248, 252)
BELLY_LO  = C(196, 214, 238)
BEAK      = C(255, 178, 40)
BEAK_LO   = C(222, 118, 22)
FOOT      = C(255, 152, 32)
FOOT_LO   = C(210, 100, 20)
EYE       = C(255, 255, 255)
PUPIL     = C(14, 16, 30)
BLUSH     = C(255, 140, 156)
SHADOW    = C(18, 36, 78, 85)
LINE      = C(235, 245, 255, 210)
WATER     = C(70, 160, 232, 225)
WATER_HI  = C(200, 236, 255, 255)
DROP      = C(215, 240, 255, 255)
STAR      = C(255, 244, 150, 255)
WHITE     = C(255, 255, 255, 255)


# ----------------------------------------------------------------------------
# Pixel helpers
# ----------------------------------------------------------------------------
def new():
    img = Image.new("RGBA", (CELL, CELL), (0, 0, 0, 0))
    return img, img.load()


def inside(x, y, cx, cy, rx, ry):
    return ((x + .5 - cx) / rx) ** 2 + ((y + .5 - cy) / ry) ** 2 <= 1.0


def ell(px, cx, cy, rx, ry, col, clip=None, hi=None, lo=None):
    """Filled, non-antialiased ellipse. hi/lo = (colour, shift) rim shading."""
    for y in range(max(0, int(cy - ry - 2)), min(CELL, int(cy + ry + 3))):
        for x in range(max(0, int(cx - rx - 2)), min(CELL, int(cx + rx + 3))):
            if not inside(x, y, cx, cy, rx, ry):
                continue
            if clip and not clip(x, y):
                continue
            c = col
            if hi and not inside(x - hi[1], y - hi[1], cx, cy, rx, ry):
                c = hi[0]
            elif lo and not inside(x + lo[1], y + lo[1], cx, cy, rx, ry):
                c = lo[0]
            px[x, y] = c


def setp(px, x, y, c):
    x, y = int(x), int(y)
    if 0 <= x < CELL and 0 <= y < CELL:
        px[x, y] = c


def add_outline(img):
    src = img.load()
    out = img.copy()
    o = out.load()
    for y in range(CELL):
        for x in range(CELL):
            if src[x, y][3] == 0:
                for nx, ny in ((x+1, y), (x-1, y), (x, y+1), (x, y-1)):
                    if 0 <= nx < CELL and 0 <= ny < CELL and src[nx, ny][3] > 0:
                        o[x, y] = OUTLINE
                        break
    return out


def shadow_layer(cx=16, cy=28.2, rx=9.0, ry=2.3):
    img, px = new()
    ell(px, cx, cy, rx, ry, SHADOW)
    return img


def tint_white(img, amount, target=(255, 120, 120)):
    img = img.copy()
    p = img.load()
    for y in range(CELL):
        for x in range(CELL):
            r, g, b, a = p[x, y]
            if a:
                p[x, y] = (int(r + (target[0] - r) * amount), int(g + (target[1] - g) * amount),
                           int(b + (target[2] - b) * amount), a)
    return img


def finish(sprite, shadow=(16, 28.2, 9.0, 2.3), tint=0.0, overlay=None):
    """outline + ground shadow + optional white flash + post overlay (no outline)."""
    if tint:
        sprite = tint_white(sprite, tint)
    sp = add_outline(sprite)
    out = shadow_layer(*shadow) if shadow else Image.new("RGBA", (CELL, CELL), (0, 0, 0, 0))
    out = Image.alpha_composite(out, sp)
    if overlay:
        layer, lp = new()
        overlay(lp)
        out = Image.alpha_composite(out, layer)
    return out


def star(px, x, y):
    for dx, dy in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1)):
        setp(px, x + dx, y + dy, WHITE if (dx or dy) else STAR)
    for dx, dy in ((2, 0), (-2, 0), (0, 2), (0, -2)):
        setp(px, x + dx, y + dy, STAR)


# ----------------------------------------------------------------------------
# Face parts
# ----------------------------------------------------------------------------
def draw_eye(px, ex, ey, kind, look=0, chev=0):
    if kind == "blink" or (kind == "closed" and chev == 0):
        x0 = int(round(ex - 1.5)); y0 = int(ey + .5)
        for i in range(3):
            setp(px, x0 + i, y0, PUPIL)
    elif kind == "closed":                      # >  <  chevrons
        ix, iy = int(ex), int(round(ey))
        s = -1 if chev < 0 else 1
        setp(px, ix - 1 if s < 0 else ix + 1, iy - 1, PUPIL)
        setp(px, ix, iy, PUPIL)
        setp(px, ix - 1 if s < 0 else ix + 1, iy + 1, PUPIL)
    elif kind == "wide":
        ell(px, ex, ey, 2.0, 2.6, EYE)
        ell(px, ex + look * .6, ey + .2, .8, .9, PUPIL)
    else:
        ell(px, ex, ey, 1.7, 2.2, EYE)
        ell(px, ex + look * .6, ey + .4, 1.05, 1.5, PUPIL)


def draw_beak_front(px, cx, y, open_=False):
    if open_:
        ell(px, cx, y - .6, 2.6, 1.2, BEAK)
        ell(px, cx, y + .4, 1.8, .8, PUPIL)
        ell(px, cx, y + 1.3, 2.2, .9, BEAK_LO)
    else:
        ell(px, cx, y, 2.6, 1.5, BEAK, lo=(BEAK_LO, 1))


def draw_beak_side(px, x, y, open_=False):
    if open_:
        ell(px, x, y - .8, 3.0, 1.1, BEAK)
        ell(px, x - .3, y + .1, 2.0, .7, PUPIL)
        ell(px, x, y + 1.0, 2.6, .9, BEAK_LO)
    else:
        ell(px, x, y, 3.0, 1.6, BEAK, lo=(BEAK_LO, 1))


# ----------------------------------------------------------------------------
# Poses  (parameter dict -> raw sprite without outline)
# ----------------------------------------------------------------------------
def P(**k):
    d = dict(dx=0, dy=0, sq=1.0, fl=(0, 0), fl_l=None, fl_r=None, lift_l=0, lift_r=0,
             ft_dy=0, ft_dx=0, fa=0, fb=0, lift_a=0, lift_b=0, sw=0, eyes="open",
             look=0, beak_open=False)
    d.update(k)
    return d


def geom(p, rx0=9.0, ry0=10.0):
    ry = ry0 * p["sq"]
    rx = rx0 / math.sqrt(p["sq"])
    cy = 25 + p["dy"] - ry                      # bottom anchored
    return rx, ry, cy


def draw_flippers_front(px, cx, cy, p):
    for s in (-1, 1):
        f = p["fl_l"] if s < 0 and p["fl_l"] else p["fl_r"] if s > 0 and p["fl_r"] else p["fl"]
        ell(px, cx + s * (9.3 + f[0]), cy + 3.2 + f[1], 2.3, 4.5, FLIPPER, hi=(FLIPPER_HI, 1))


def pose_front(p):
    img, px = new()
    rx, ry, cy = geom(p)
    cx = 16 + p["dx"]
    for s in (-1, 1):
        lift = p["lift_l"] if s < 0 else p["lift_r"]
        ell(px, 16 + s * 4 + p["ft_dx"], 26.8 - lift + p["ft_dy"], 3.0, 1.7, FOOT, lo=(FOOT_LO, 1))
    ell(px, cx, cy, rx, ry, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    body_clip = lambda x, y: inside(x, y, cx, cy, rx, ry)
    ell(px, cx, cy + ry * .42, rx * .72, ry * .60, BELLY, clip=body_clip, lo=(BELLY_LO, 1.5))
    ey = cy - ry * .43
    draw_eye(px, cx - 3.5, ey, p["eyes"], p["look"], chev=-1)
    draw_eye(px, cx + 3.5, ey, p["eyes"], p["look"], chev=1)
    ell(px, cx - 5.6, cy - .2, 1.3, .8, BLUSH)
    ell(px, cx + 5.6, cy - .2, 1.3, .8, BLUSH)
    draw_beak_front(px, cx, cy + .3, p["beak_open"])
    draw_flippers_front(px, cx, cy, p)
    return img


def pose_back(p):
    img, px = new()
    rx, ry, cy = geom(p)
    cx = 16 + p["dx"]
    for s in (-1, 1):
        lift = p["lift_l"] if s < 0 else p["lift_r"]
        ell(px, 16 + s * 4 + p["ft_dx"], 26.8 - lift + p["ft_dy"], 3.0, 1.7, FOOT, lo=(FOOT_LO, 1))
    ell(px, cx, cy + ry - .6, 2.6, 2.0, BODY_LO)                       # tail
    ell(px, cx, cy, rx, ry, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    ell(px, cx - 2.5, cy - ry * .45, 2.4, 1.4, BODY_HI)                # head sheen
    ell(px, cx, cy + ry * .35, rx * .55, ry * .45, BODY_LO)            # darker back patch
    draw_flippers_front(px, cx, cy, p)
    return img


def pose_side(p):
    """Facing RIGHT. Left is the mirrored result."""
    img, px = new()
    rx, ry, cy = geom(p, rx0=8.6)
    bcx = 16 + p["dx"]
    # feet (far foot darker)
    ell(px, 18.8 + p["fb"], 26.8 - p["lift_b"] + p["ft_dy"], 3.2, 1.7, FOOT_LO)
    ell(px, 13.8 + p["fa"], 26.8 - p["lift_a"] + p["ft_dy"], 3.2, 1.7, FOOT, lo=(FOOT_LO, 1))
    ell(px, bcx - rx + .6, cy + ry - 3.2, 3.2, 2.0, BODY_LO)           # tail
    ell(px, bcx, cy, rx, ry, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    body_clip = lambda x, y: inside(x, y, bcx, cy, rx, ry)
    ell(px, bcx + 3.7, cy + ry * .44, 5.4, ry * .6, BELLY, clip=body_clip, lo=(BELLY_LO, 1.5))
    ex, ey = bcx + 5.4, cy - ry * .43
    draw_eye(px, ex, ey, p["eyes"], p["look"] + 1, chev=0 if p["eyes"] != "closed" else 1)
    ell(px, bcx + 4.2, cy - .1, 1.3, .8, BLUSH)
    draw_beak_side(px, bcx + rx + 1.5, cy - .2, p["beak_open"])
    sw = p["sw"]                                                       # +ve = flipper back
    ell(px, bcx - 1.2 - sw * 2.4, cy + 3.4 - abs(sw) * .6 - (1.5 if sw < -1 else 0),
        2.2, 4.6, FLIPPER, hi=(FLIPPER_HI, 1))
    return img


# ---- belly slide poses ------------------------------------------------------
def slide_down(t):
    wob = (-1, 0, 1)[t]
    img, px = new()
    for s in (-1, 1):
        ell(px, 16 + s * 3.6, 7.0, 2.5, 1.5, FOOT, lo=(FOOT_LO, 1))
    ell(px, 16, 14.4, 8.2, 7.4, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    ell(px, 16, 20.8, 7.0, 5.8, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    hc = lambda x, y: inside(x, y, 16, 20.8, 7.0, 5.8)
    ell(px, 16, 22.6, 5.0, 3.4, BELLY, clip=hc, lo=(BELLY_LO, 1.2))
    draw_eye(px, 12.5, 19.6, "open", 0)
    draw_eye(px, 19.5, 19.6, "open", 0)
    draw_beak_front(px, 16, 24.0)
    for s in (-1, 1):                                             # flippers splayed on the ice
        ell(px, 16 + s * 9.8, 17.6 + (wob if s < 0 else -wob), 2.6, 3.4, FLIPPER, hi=(FLIPPER_HI, 1))
    ys = ((0, 1, 0), (2, 0, 1), (1, 2, 2))[t]

    def ov(lp):
        for x, y0 in zip((8, 16, 24), ys):
            for i in range(3):
                setp(lp, x, y0 + i, LINE)
    return finish(img, shadow=(16, 27.6, 10.0, 2.3), overlay=ov)


def slide_up(t):
    wob = (-1, 0, 1)[t]
    img, px = new()
    for s in (-1, 1):
        ell(px, 16 + s * 3.6, 27.4, 2.5, 1.6, FOOT, lo=(FOOT_LO, 1))
    ell(px, 16, 26.2, 2.4, 1.6, BODY_LO)
    ell(px, 16, 17.6, 8.8, 8.0, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    ell(px, 16, 20.5, 5.0, 3.5, BODY_LO)
    for s in (-1, 1):
        ell(px, 16 + s * 9.8, 15.5 + (wob if s < 0 else -wob), 2.6, 3.4, FLIPPER, hi=(FLIPPER_HI, 1))
    ell(px, 16, 10.0, 6.2, 5.5, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    ell(px, 13.8, 8.0, 2.2, 1.3, BODY_HI)
    ys = ((24, 26, 25), (26, 24, 26), (25, 25, 24))[t]

    def ov(lp):
        for x, y0 in zip((3, 16, 28), ys):
            if x == 16:
                continue
            for i in range(4):
                setp(lp, x, y0 + i, LINE)
    return finish(img, shadow=(16, 28.6, 10.5, 2.2), overlay=ov)


def slide_right(t):
    wob = (-1, 0, 1)[t]
    img, px = new()
    ell(px, 4.6, 17.2, 1.7, 2.5, FOOT, lo=(FOOT_LO, 1))                # feet at the back
    ell(px, 6.3, 22.0, 2.3, 1.5, BODY_LO)                              # tail
    ell(px, 14.6, 19.6, 9.2, 6.2, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    bc = lambda x, y: inside(x, y, 14.6, 19.6, 9.2, 6.2)
    ell(px, 15.6, 23.4, 7.6, 3.0, BELLY, clip=bc, lo=(BELLY_LO, 1.2))
    ell(px, 12.0, 20.4 + wob, 5.2, 1.9, FLIPPER, hi=(FLIPPER_HI, 1))   # trailing flipper
    ell(px, 22.6, 16.6, 5.2, 5.2, BODY, hi=(BODY_HI, 1.5), lo=(BODY_LO, 1.5))
    draw_eye(px, 24.6, 15.2, "open", 1)
    draw_beak_side(px, 28.0, 18.0)
    ov_y = ((9, 12, 29), (10, 13, 28), (8, 11, 30))[t]
    ov_x = ((2, 0, 3), (5, 2, 1), (8, 3, 5))[t]

    def ov(lp):
        for i, (y, x0) in enumerate(zip(ov_y, ov_x)):
            for k in range(5 - i):
                setp(lp, x0 + k, y, LINE)
    return finish(img, shadow=(15, 27.4, 11.5, 2.3), overlay=ov)


# ----------------------------------------------------------------------------
# Animation builders  (each returns a list of 32x32 RGBA frames)
# ----------------------------------------------------------------------------
def mirror(frames):
    return [ImageOps.mirror(f) for f in frames]


def idle_frames():
    base = dict(fl=(0, 0))
    f = []
    f.append(finish(pose_front(P(**base))))                                    # 0 normal
    f.append(finish(pose_front(P(sq=1.04, fl=(.3, -.5))), shadow=(16, 28.2, 8.8, 2.3)))  # 1 breathe
    f.append(finish(pose_front(P(eyes="blink"))))                              # 2 blink
    f.append(finish(pose_front(P(look=-1))))                                   # 3 look left
    f.append(finish(pose_front(P(look=1))))                                    # 4 look right
    return f


IDLE_SEQ = [0, 0, 0, 0, 1, 1, 1, 0, 0, 0, 3, 3, 0, 0, 4, 4, 0, 0, 1, 1, 2, 0]


def walk_frames(direction, n=6):
    frames = []
    for t in range(n):
        ph = 2 * math.pi * t / n
        s, c = math.sin(ph), math.cos(ph)
        bob = -round(abs(s) * 1.2)
        shadow = (16, 28.2, 9.0 + bob * .6, 2.3 + bob * .2)
        if direction in ("down", "up"):
            p = P(dy=bob, dx=round(s * 1.0), lift_l=round(max(0, s) * 2.5), lift_r=round(max(0, -s) * 2.5),
                  fl_l=(.3, s * 1.6), fl_r=(.3, -s * 1.6))
            sprite = pose_front(p) if direction == "down" else pose_back(p)
        else:
            p = P(dy=bob, fa=round(3 * s), fb=round(-3 * s), lift_a=round(max(0, c) * 2.5),
                  lift_b=round(max(0, -c) * 2.5), sw=s * .9)
            sprite = pose_side(p)
        frames.append(finish(sprite, shadow=shadow))
    return frames if direction != "left" else mirror(frames)


def slide_frames(direction):
    fn = {"down": slide_down, "up": slide_up, "right": slide_right, "left": slide_right}[direction]
    frames = [fn(t) for t in range(3)]
    return mirror(frames) if direction == "left" else frames


PUSH_SEQ = [
    dict(lean=-1, sq=1.00, eyes="open", fl=(-.6, 1.8), sw=1.3, beak=False),   # wind-up
    dict(lean=1,  sq=1.00, eyes="wide", fl=(1.4, -2.6), sw=-.8, beak=False),  # lunge
    dict(lean=2,  sq=0.92, eyes="closed", fl=(2.0, -3.8), sw=-1.7, beak=True),  # impact
    dict(lean=1,  sq=1.00, eyes="open", fl=(1.0, -1.4), sw=-.4, beak=False),  # recover
]


def push_frames(direction):
    frames = []
    for i, s in enumerate(PUSH_SEQ):
        L = s["lean"]
        common = dict(sq=s["sq"], eyes=s["eyes"], beak_open=s["beak"])
        if direction == "down":
            sp = pose_front(P(dy=L, ft_dy=L, fl=s["fl"], **common))
            ov = (lambda lp: (star(lp, 4, 29), star(lp, 27, 29))) if i == 2 else None
        elif direction == "up":
            sp = pose_back(P(dy=-L, ft_dy=-L, fl=s["fl"], **common))
            ov = (lambda lp: (star(lp, 4, 3), star(lp, 27, 3))) if i == 2 else None
        else:
            sp = pose_side(P(dx=L, fa=L, fb=L, sw=s["sw"], **common))
            ov = (lambda lp: star(lp, 28, 7)) if i == 2 else None
        frames.append(finish(sp, overlay=ov))
    return mirror(frames) if direction == "left" else frames


def hurt_frames(direction):
    frames = []
    for i in range(2):
        common = dict(eyes="closed", beak_open=True, sq=0.93 if i == 0 else 0.97)
        L = -1 if i == 0 else 0
        if direction == "down":
            sp = pose_front(P(dy=L, fl=(1.6, -4.2), **common))
        elif direction == "up":
            sp = pose_back(P(dy=-L, fl=(1.6, -4.2), **common))
        else:
            sp = pose_side(P(dx=L, sw=-1.8, **common))
        frames.append(finish(sp, tint=0.55 if i == 0 else 0.0))
    return mirror(frames) if direction == "left" else frames


def ring(px, cx, cy, rx, ry, col):
    for y in range(CELL):
        for x in range(CELL):
            if inside(x, y, cx, cy, rx, ry) and not inside(x, y, cx, cy, rx - 1.1, ry - .7):
                setp(px, x, y, col)


def drown_frames():
    base = add_outline(pose_front(P(eyes="wide", beak_open=True, fl=(2.2, -7.0), sq=1.02)))
    # scale, rotation, centre-y, water-visible, ring-radius-step, droplets
    spec = [
        (1.00,   0, 15.5, False, 0, [(6, 24), (26, 24)]),
        (0.95, -12, 17.0, True,  1, [(7, 14), (25, 13), (11, 8), (21, 7), (4, 19), (28, 20)]),
        (0.80, -30, 19.0, True,  2, [(6, 11), (26, 10), (10, 5), (22, 4), (3, 16), (29, 17)]),
        (0.65, -55, 21.0, True,  3, [(8, 8), (24, 7), (4, 12), (28, 13)]),
        (0.50, -85, 22.5, True,  4, [(9, 13), (23, 12)]),
        (0.36, -120, 23.5, True, 5, [(12, 17), (20, 16)]),
        (0.0,  0, 0, False, 6, []),
        (0.0,  0, 0, False, 7, []),
    ]
    frames = []
    for i, (sc, rot, cy, water, rstep, drops) in enumerate(spec):
        fr = Image.new("RGBA", (CELL, CELL), (0, 0, 0, 0))
        if sc > 0:
            spr = base.rotate(rot, resample=Image.NEAREST)
            size = max(2, round(CELL * sc))
            spr = spr.resize((size, size), Image.NEAREST)
            fr.alpha_composite(spr, (16 - size // 2, int(round(cy)) - size // 2))
        # water overlay
        layer, lp = new()
        if water:
            ell(lp, 16, 24.0, 11 + rstep * .6, 6 + rstep * .2, WATER)
            ring(lp, 16, 24.0, 11 + rstep * .6, 6 + rstep * .2, WATER_HI)
        if i >= 6:
            ring(lp, 16, 24.0, 6 + (i - 5) * 3, 2.4 + (i - 5) * 1.2, WATER_HI if i == 6 else C(190, 230, 255, 150))
            ring(lp, 16, 24.0, 3 + (i - 5) * 2, 1.4 + (i - 5) * .7, C(190, 230, 255, 200 if i == 6 else 110))
        if i == 0:
            ring(lp, 16, 27.5, 10, 3, C(200, 235, 255, 200))
        fr = Image.alpha_composite(fr, layer)
        # droplets / bubbles
        layer, lp = new()
        for (x, y) in drops:
            setp(lp, x, y, DROP)
            if i in (1, 2):
                setp(lp, x + 1, y, DROP); setp(lp, x, y + 1, DROP)
        if i in (4, 5, 6):                                              # bubbles
            for bx, by in ((13, 19 - (i - 4)), (19, 15 - (i - 4) * 2), (16, 11 - (i - 4) * 2)):
                ring_small = [(bx, by - 1), (bx - 1, by), (bx + 1, by), (bx, by + 1)]
                for q in ring_small:
                    setp(lp, q[0], q[1], WATER_HI)
        fr = Image.alpha_composite(fr, layer)
        frames.append(fr)
    return frames


# ----------------------------------------------------------------------------
# Sheet / atlas / preview
# ----------------------------------------------------------------------------
def build():
    anims = {}      # name -> dict(frames=[Image], fps, loop, sequence)
    anims["idle"] = dict(frames=idle_frames(), fps=6, loop=True, seq=IDLE_SEQ)
    for d in DIRS:
        anims[f"walk_{d}"] = dict(frames=walk_frames(d), fps=10, loop=True)
    for d in DIRS:
        anims[f"slide_{d}"] = dict(frames=slide_frames(d), fps=10, loop=True)
    for d in DIRS:
        anims[f"push_{d}"] = dict(frames=push_frames(d), fps=12, loop=False)
    for d in DIRS:
        anims[f"hurt_{d}"] = dict(frames=hurt_frames(d), fps=8, loop=False)
    anims["drown"] = dict(frames=drown_frames(), fps=8, loop=False)
    return anims


def write_outputs(anims, out_dir):
    os.makedirs(out_dir, exist_ok=True)
    rows = len(anims)
    sheet = Image.new("RGBA", (COLS * CELL, rows * CELL), (0, 0, 0, 0))
    frames_json, anim_json = {}, {}
    for r, (name, a) in enumerate(anims.items()):
        names = []
        for i, fr in enumerate(a["frames"]):
            sheet.alpha_composite(fr, (i * CELL, r * CELL))
            fname = f"{name}_{i}"
            frames_json[fname] = {"frame": {"x": i * CELL, "y": r * CELL, "w": CELL, "h": CELL},
                                  "spriteSourceSize": {"x": 0, "y": 0, "w": CELL, "h": CELL},
                                  "sourceSize": {"w": CELL, "h": CELL}, "rotated": False, "trimmed": False}
            names.append(fname)
        seq = a.get("seq")
        play = [names[i] for i in seq] if seq else names
        anim_json[name] = {"frames": play, "frameRate": a["fps"], "loop": a["loop"]}
    sheet.save(os.path.join(out_dir, "penguin.png"))
    with open(os.path.join(out_dir, "penguin.json"), "w") as f:
        json.dump({"frames": frames_json, "animations": anim_json,
                   "meta": {"image": "penguin.png", "format": "RGBA8888", "frameSize": [CELL, CELL],
                            "size": {"w": sheet.width, "h": sheet.height}, "scale": "1",
                            "directions": DIRS}}, f, indent=1)

    # preview ---------------------------------------------------------------
    Z, PAD, LABEL = 4, 4, 130
    W = LABEL + COLS * (CELL * Z + PAD)
    H = rows * (CELL * Z + PAD)
    pv = Image.new("RGBA", (W, H), (176, 214, 238, 255))
    d = ImageDraw.Draw(pv)
    font = ImageFont.load_default()
    for r, (name, a) in enumerate(anims.items()):
        y = r * (CELL * Z + PAD)
        d.text((6, y + CELL * Z // 2 - 5), name, fill=(10, 20, 40, 255), font=font)
        for i in range(COLS):
            x = LABEL + i * (CELL * Z + PAD)
            d.rectangle([x, y, x + CELL * Z - 1, y + CELL * Z - 1], outline=(150, 190, 215, 255))
        for i, fr in enumerate(a["frames"]):
            big = fr.resize((CELL * Z, CELL * Z), Image.NEAREST)
            pv.alpha_composite(big, (LABEL + i * (CELL * Z + PAD), y))
    pv.convert("RGB").save(os.path.join(out_dir, "penguin_preview.png"))
    return sheet.size


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="client/assets")
    args = ap.parse_args()
    size = write_outputs(build(), args.out)
    print(f"wrote penguin.png ({size[0]}x{size[1]}), penguin.json, penguin_preview.png -> {args.out}")
