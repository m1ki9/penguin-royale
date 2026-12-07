#!/usr/bin/env python3
"""
generate_tiles.py (v2)  -  Penguin Floe map tileset generator (Pillow only)

Outputs (default dir: client/assets):
    tiles.png          tile sheet, 32x32 cells, 16 columns
    tiles.json         Phaser-style atlas + "animations" + "autotile" info
    tiles_preview.png  labelled preview of every tile
    tiles_demo.png     a big sample map composed from the tiles (sanity check only)

AUTOTILING (curved floe edges)
    For every ice cell compute a bit mask of its neighbours:
        N=1  E=2  S=4  W=8   NE=16  SE=32  SW=64  NW=128
    A diagonal bit only counts when BOTH of its adjacent side bits are set, otherwise clear it
    (that leaves exactly 47 distinct masks). Then, for that mask, use these three tiles:
        foam_<mask>   drawn first, over the water      (foam ring just outside the ice)
        side_<mask>   drawn second, shifted DOWN by SIDE_OFFSET px  (the cliff / ice thickness)
        ice_<mask>    drawn last, at the cell position  (top surface, rounded corners, outline)
    Interior cells (mask 255) can pick randomly between ice_255, ice_255_b, ice_255_c.

OTHER TILES
    crack_1..3 (overlay on ice), hole_1..4 (overlay, centred), water_0..5 (animated),
    fall_0..6 (falling tile, over water), decals + props for the floe, chunk_* floating ice.
"""
import argparse
import json
import math
import os
import random

from PIL import Image, ImageDraw, ImageFont

T = 32
COLS = 16
SIDE_OFFSET = 10      # px the cliff layer is shifted down
M = 4                 # margin: floe boundary sits ~4px inside the cell (room for foam)
R_OUT = 12            # outer corner radius
R_IN = 5              # inner corner notch radius

N_, E_, S_, W_, NE_, SE_, SW_, NW_ = 1, 2, 4, 8, 16, 32, 64, 128


def C(r, g, b, a=255):
    return (r, g, b, a)


# ---- palette -------------------------------------------------------------
ICE        = C(220, 242, 253)
ICE_LIGHT  = C(242, 252, 255)
ICE_MID    = C(200, 228, 247)
ICE_DEEP   = C(172, 208, 236)
RIM1       = C(250, 255, 255)
RIM2       = C(232, 247, 255)
OUTLINE    = C(26, 58, 108)
CRACK      = C(58, 104, 164)
CRACK_DARK = C(48, 88, 148)
CRACK_GAP  = C(36, 78, 146)
CRACK_HI   = C(252, 254, 255)
CLIFF_TOP  = C(176, 218, 242)
CLIFF_MID  = C(128, 180, 222)
CLIFF_LOW  = C(86, 138, 196)
W_DK       = C(36, 98, 176)
W_BASE     = C(48, 120, 200)
W_LT       = C(62, 142, 216)
W_CREST    = C(150, 212, 248)
W_GLINT    = C(226, 244, 255)
WHITE      = C(255, 255, 255)
HOLE_DEEP  = C(20, 66, 136)
HOLE_MID   = C(30, 90, 164)
HOLE_EDGE  = C(46, 120, 196)
HOLE_WALL  = C(150, 196, 230)
FOAM       = C(240, 250, 255)
FOAM_DIM   = C(196, 228, 248, 210)
DROP       = C(215, 240, 255)
SNOW       = C(250, 253, 255)
SNOW_LO    = C(208, 228, 246)


def blank():
    im = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    return im, im.load()


def setp(px, x, y, c):
    x, y = int(x), int(y)
    if 0 <= x < T and 0 <= y < T:
        px[x, y] = c


def inside(x, y, cx, cy, rx, ry):
    return ((x + .5 - cx) / rx) ** 2 + ((y + .5 - cy) / ry) ** 2 <= 1.0


def ell(px, cx, cy, rx, ry, col, hi=None, lo=None, clip=None):
    for y in range(max(0, int(cy - ry - 2)), min(T, int(cy + ry + 3))):
        for x in range(max(0, int(cx - rx - 2)), min(T, int(cx + rx + 3))):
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


def hsh(x, y, salt=0):
    return ((x * 73856093) ^ (y * 19349663) ^ (salt * 83492791)) % 100


def outline_img(img, col=OUTLINE):
    src = img.load()
    out = img.copy()
    o = out.load()
    for y in range(img.height):
        for x in range(img.width):
            if src[x, y][3] == 0:
                for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                    if 0 <= nx < img.width and 0 <= ny < img.height and src[nx, ny][3] > 0:
                        o[x, y] = col
                        break
    return out


def tint(img, target, amount):
    img = img.copy()
    p = img.load()
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = p[x, y]
            if a:
                p[x, y] = (int(r + (target[0] - r) * amount), int(g + (target[1] - g) * amount),
                           int(b + (target[2] - b) * amount), a)
    return img


# ============================================================================
# FLOE SHAPE (shared by ice / side / foam tiles)
# ============================================================================
def wob(i, phase):
    v = math.sin(2 * math.pi * 2 * i / T + phase) + .6 * math.sin(2 * math.pi * 5 * i / T + phase * 1.7)
    return max(-1, min(1, round(v)))


def shape(x, y, mask):
    """True if pixel (x, y) of a cell with this neighbour mask is solid ice.
    Works for x,y in [-1, 32] (outside the cell it answers from the neighbour bits)."""
    n, e, s, w = (bool(mask & b) for b in (N_, E_, S_, W_))
    ne, se, sw, nw = (bool(mask & b) for b in (NE_, SE_, SW_, NW_))
    if x < 0 or x > T - 1 or y < 0 or y > T - 1:
        xs = -1 if x < 0 else (1 if x > T - 1 else 0)
        ys = -1 if y < 0 else (1 if y > T - 1 else 0)
        if xs == 0:
            return n if ys < 0 else s
        if ys == 0:
            return w if xs < 0 else e
        return {(-1, -1): nw, (1, -1): ne, (1, 1): se, (-1, 1): sw}[(xs, ys)]
    fx, fy = x + .5, y + .5
    # outer rounded corners
    z = M + R_OUT
    if not n and not w and fx < z and fy < z:
        return math.hypot(fx - z, fy - z) <= R_OUT
    if not n and not e and fx > T - z and fy < z:
        return math.hypot(fx - (T - z), fy - z) <= R_OUT
    if not s and not e and fx > T - z and fy > T - z:
        return math.hypot(fx - (T - z), fy - (T - z)) <= R_OUT
    if not s and not w and fx < z and fy > T - z:
        return math.hypot(fx - z, fy - (T - z)) <= R_OUT
    # straight wobbly edges
    if not n and y < M + wob(x, 0.0):
        return False
    if not s and y >= T - M - wob(x, 3.1):
        return False
    if not w and x < M + wob(y, 4.6):
        return False
    if not e and x >= T - M - wob(y, 1.7):
        return False
    # inner (concave) corners
    if n and w and not nw and math.hypot(fx, fy) < R_IN:
        return False
    if n and e and not ne and math.hypot(T - fx, fy) < R_IN:
        return False
    if s and e and not se and math.hypot(T - fx, T - fy) < R_IN:
        return False
    if s and w and not sw and math.hypot(fx, T - fy) < R_IN:
        return False
    return True


def all_masks():
    out = []
    for card in range(16):
        n, e, s, w = card & 1, (card >> 1) & 1, (card >> 2) & 1, (card >> 3) & 1
        diag = []
        if n and e: diag.append(NE_)
        if e and s: diag.append(SE_)
        if s and w: diag.append(SW_)
        if w and n: diag.append(NW_)
        for sub in range(1 << len(diag)):
            m = card
            for i, d in enumerate(diag):
                if sub >> i & 1:
                    m |= d
            out.append(m)
    return out


def dist_to_water(x, y, mask, maxd=3):
    """smallest k<=maxd such that a 4-neighbour at distance k is not ice (else maxd+1)."""
    for k in range(1, maxd + 1):
        for dx, dy in ((k, 0), (-k, 0), (0, k), (0, -k)):
            if not shape(x + dx, y + dy, mask):
                return k
    return maxd + 1


def dist_to_ice(x, y, mask, maxd=3):
    for k in range(1, maxd + 1):
        for dx in range(-k, k + 1):
            for dy in range(-k, k + 1):
                if max(abs(dx), abs(dy)) == k and shape(x + dx, y + dy, mask):
                    return k
    return maxd + 1


# ============================================================================
# ICE TOP
# ============================================================================
def ice_texture(variant):
    rng = random.Random(1000 + variant)
    px_ = [[ICE] * T for _ in range(T)]
    for _ in range(60):
        x, y = rng.randrange(0, T), rng.randrange(0, T)
        px_[y][x] = ICE_MID if rng.random() < .7 else ICE_LIGHT
    for _ in range(3 + variant):
        x, y, n = rng.randrange(3, T - 10), rng.randrange(3, T - 3), rng.randrange(3, 7)
        for i in range(n):
            px_[y][x + i] = ICE_MID
        for i in range(1, n - 1):
            if px_[y + 1][x + i] == ICE:
                px_[y + 1][x + i] = ICE_LIGHT
    for _ in range(1 + variant % 2):
        x, y = rng.randrange(4, T - 4), rng.randrange(4, T - 4)
        px_[y][x] = WHITE
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            px_[y + dy][x + dx] = ICE_LIGHT
    return px_


TEX = [ice_texture(v) for v in range(3)]


def ice_autotile(mask, variant=0):
    im, px = blank()
    tex = TEX[variant]
    for y in range(T):
        for x in range(T):
            if not shape(x, y, mask):
                continue
            k = dist_to_water(x, y, mask, 3)
            if k == 1:
                px[x, y] = OUTLINE
            elif k == 2:
                px[x, y] = RIM1
            elif k == 3:
                px[x, y] = RIM2
            else:
                px[x, y] = tex[y][x]
    return im


def side_autotile(mask):
    """Flat cliff silhouette. Engine draws it shifted DOWN by SIDE_OFFSET; ice goes on top."""
    im, px = blank()
    for y in range(T):
        for x in range(T):
            if not shape(x, y, mask):
                continue
            if dist_to_water(x, y, mask, 1) == 1:
                px[x, y] = OUTLINE
                continue
            b = 0                                   # rows above the column's bottom boundary
            while b < 12 and shape(x, y + b + 1, mask):
                b += 1
            if b <= 2:
                c = CLIFF_LOW
            elif b <= 6:
                c = CLIFF_MID
            else:
                c = CLIFF_TOP
            if 3 <= b <= 6 and hsh(x, 0, 7) < 22:
                c = CLIFF_TOP                      # icicle streaks
            px[x, y] = c
    return im


def foam_autotile(mask):
    im, px = blank()
    for y in range(T):
        for x in range(T):
            if shape(x, y, mask):
                continue
            d = dist_to_ice(x, y, mask, 3)
            h = hsh(x, y, 3)
            if d == 1 and h < 90:
                px[x, y] = FOAM
            elif d == 2 and h < 58:
                px[x, y] = FOAM_DIM
            elif d == 3 and h < 20:
                px[x, y] = FOAM_DIM
    return im


# ============================================================================
# CRACKS  (inset overlays; never reach the cell border / rounded corners)
# ============================================================================
def crack_paths():
    rng = random.Random(77)

    def walk(start, target, steps, jitter):
        x, y = start
        pts = [(x, y)]
        for _ in range(steps):
            dx, dy = target[0] - x, target[1] - y
            d = max(1.0, math.hypot(dx, dy))
            x += dx / d + rng.uniform(-jitter, jitter)
            y += dy / d + rng.uniform(-jitter, jitter)
            pts.append((x, y))
            if math.hypot(target[0] - x, target[1] - y) < 1.2:
                break
        return pts

    A = walk((7, 13), (25, 19), 60, .5)
    B = walk(A[len(A) // 2], (20, 25), 40, .5)
    Cc = walk((15, 6), (13, 15), 40, .45)
    D = walk((24, 22), (19, 23), 30, .45)
    E = walk(A[int(len(A) * .3)], (9, 25), 40, .45)
    return A, B, Cc, D, E


def draw_path(px, pts, upto=1.0, wide=False):
    n = max(1, int(len(pts) * upto))
    seen = []
    for (x, y) in pts[:n]:
        p = (int(x), int(y))
        if p not in seen:
            seen.append(p)
    for (x, y) in seen:
        setp(px, x + 1, y + 1, CRACK_HI)
    for (x, y) in seen:
        setp(px, x, y, CRACK_DARK if wide else CRACK)
        if wide:
            setp(px, x, y + 1, CRACK_GAP)


def crack_overlay(stage):
    im, px = blank()
    A, B, Cc, D, E = crack_paths()
    if stage == 1:
        draw_path(px, A, .52)
    elif stage == 2:
        draw_path(px, A, .88, wide=True)
        draw_path(px, B, .6)
        draw_path(px, Cc, .5)
    else:
        for pts, up in ((A, 1.0), (B, 1.0), (Cc, 1.0), (D, 1.0), (E, .8)):
            draw_path(px, pts, up, wide=True)
        for (sx, sy) in ((10, 9), (21, 13), (12, 21), (22, 20)):
            for dx, dy in ((0, 0), (1, 0), (0, 1), (1, 1), (2, 1)):
                if px[sx + dx, sy + dy][3] == 0:
                    px[sx + dx, sy + dy] = C(172, 208, 236, 200)
    return im


# ============================================================================
# HOLES
# ============================================================================
def hole_tile(R, seed):
    rng = random.Random(seed)
    ph1, ph2 = rng.uniform(0, 6.28), rng.uniform(0, 6.28)
    cx = cy = 16.0
    im, px = blank()

    def rad(th):
        return R * (1 + .11 * math.sin(3 * th + ph1) + .07 * math.sin(5 * th + ph2))

    for y in range(T):
        for x in range(T):
            dx, dy = x + .5 - cx, y + .5 - cy
            d = math.hypot(dx, dy)
            r = rad(math.atan2(dy, dx))
            if d < r:
                k = d / r
                col = HOLE_DEEP if k < .45 else HOLE_MID if k < .78 else HOLE_EDGE
                if dy < -r * .35 and d > r - 2.6 and R > 4:
                    col = HOLE_WALL if d > r - 1.6 else C(110, 170, 220)
                px[x, y] = col
            elif d < r + 1.0:
                px[x, y] = OUTLINE
            elif d < r + 2.3:
                px[x, y] = C(246, 252, 255)
    if R >= 6:
        setp(px, cx + R * .25, cy + R * .1, HOLE_EDGE)
        setp(px, cx - R * .3, cy + R * .35, C(100, 170, 228))
    return im


# ============================================================================
# WATER  (seamless in space and time, ordered dither between bands)
# ============================================================================
BAYER = ((0, 2), (3, 1))


def water_tile(t, n=6):
    im, px = blank()
    tt = 2 * math.pi * t / n
    for y in range(T):
        for x in range(T):
            # one slow swell per tile (32px wavelength), gently bent by a second wave
            a = math.sin(2 * math.pi * y / T - tt + .55 * math.sin(2 * math.pi * x / T + tt))
            b = math.sin(2 * math.pi * (x - y) / T + tt) * .5 + math.sin(4 * math.pi * x / T - 2 * tt) * .25
            v = .75 * a + .25 * b + (BAYER[y & 1][x & 1] - 1.5) * .09
            if v > .80:
                c = W_CREST
            elif v > .30:
                c = W_LT
            elif v < -.50:
                c = W_DK
            else:
                c = W_BASE
            px[x, y] = c
    # a few foam-white glints that drift with time (loop-safe: fixed positions per frame set)
    rng = random.Random(4242)
    for k in range(3):
        gx, gy = rng.randrange(T), rng.randrange(T)
        if (t + 2 * k) % n < 2:
            px[gx, gy] = W_GLINT
            px[(gx + 1) % T, gy] = W_GLINT
    return im


# ============================================================================
# FALLING ICE
# ============================================================================
def ring(px, cx, cy, rx, ry, col):
    for y in range(T):
        for x in range(T):
            if inside(x, y, cx, cy, rx, ry) and not inside(x, y, cx, cy, rx - 1.1, ry - .8):
                setp(px, x, y, col)


def fall_frames():
    base = ice_autotile(0, 0)
    base.alpha_composite(crack_overlay(3))
    spec = [
        (-1, 0, 1.00, 0,  0.00, 0, []),
        (1, 0, 1.00, 0,   0.00, 0, []),
        (0, 1, 0.94, 5,   0.08, 0, []),
        (0, 2, 0.80, -10, 0.28, 1, [(6, 6), (26, 5), (3, 12), (29, 11)]),
        (0, 3, 0.62, 20,  0.50, 2, [(5, 4), (27, 3), (9, 1), (23, 1)]),
        (0, 4, 0.38, -38, 0.75, 3, [(8, 8), (24, 7)]),
        (0, 0, 0.0, 0,    0.0, 4, []),
    ]
    frames = []
    for (ox, oy, sc, rot, tn, rg, drops) in spec:
        fr = Image.new("RGBA", (T, T), (0, 0, 0, 0))
        if sc > 0:
            s = base.rotate(rot, resample=Image.NEAREST)
            size = max(2, round(T * sc))
            s = s.resize((size, size), Image.NEAREST)
            s = tint(s, (60, 130, 200), tn)
            fr.alpha_composite(s, (T // 2 - size // 2 + ox, T // 2 - size // 2 + oy))
        layer, lp = blank()
        if rg:
            ring(lp, 16, 17, 8 + rg * 3, 5 + rg * 1.6, C(215, 240, 255, 230 if rg < 4 else 150))
            if rg >= 2:
                ring(lp, 16, 17, 4 + rg * 1.6, 3 + rg * .8, C(215, 240, 255, 200))
        for (x, y) in drops:
            setp(lp, x, y, DROP)
            setp(lp, x + 1, y, DROP)
        frames.append(Image.alpha_composite(fr, layer))
    return frames


# ============================================================================
# DECALS & PROPS (on the floe)  +  floating chunks (in the water)
# ============================================================================
def snow_patch(var):
    rng = random.Random(300 + var)
    ph1, ph2 = rng.uniform(0, 6.28), rng.uniform(0, 6.28)
    im, px = blank()
    R = 10 + var
    for y in range(T):
        for x in range(T):
            dx, dy = x + .5 - 16, (y + .5 - 16) * 1.25
            d = math.hypot(dx, dy)
            r = R * (1 + .18 * math.sin(3 * math.atan2(dy, dx) + ph1) + .1 * math.sin(5 * math.atan2(dy, dx) + ph2))
            if d < r - 1.5:
                px[x, y] = SNOW if hsh(x, y, var) > 12 else ICE_LIGHT
            elif d < r:
                if hsh(x, y, var + 5) < 55:
                    px[x, y] = ICE_LIGHT
    return im


def ice_patch(var):
    rng = random.Random(500 + var)
    ph1, ph2 = rng.uniform(0, 6.28), rng.uniform(0, 6.28)
    im, px = blank()
    R = 11 + var
    for y in range(T):
        for x in range(T):
            dx, dy = (x + .5 - 16) * (1.0 + .3 * var), (y + .5 - 16) * 1.15
            d = math.hypot(dx, dy)
            th = math.atan2(dy, dx)
            r = R * (1 + .2 * math.sin(2 * th + ph1) + .12 * math.sin(4 * th + ph2))
            if d < r - 3:
                px[x, y] = C(176, 212, 240, 120)
            elif d < r:
                if hsh(x, y, var + 9) < 60:
                    px[x, y] = C(176, 212, 240, 90)
    return im


def frost(var):
    im, px = blank()
    ell(px, 16, 16, 12, 9, C(150, 205, 240, 55))
    ox = (0, 3)[var]
    for i, (x0, y0, ln) in enumerate(((7 + ox, 22, 9), (12 + ox, 24, 12), (17 + ox, 22, 7))):
        for k in range(ln):
            setp(px, x0 + k, y0 - k, C(255, 255, 255, 190 - i * 30))
    return im


def snow_mound(var):
    im, px = blank()
    ell(px, 17, 25, 11, 3, C(150, 190, 225, 110))
    mound = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    mp = mound.load()
    ell(mp, 16, 20, 9 + var, 6, SNOW, hi=(WHITE, 1.5), lo=(SNOW_LO, 1.5))
    if var:
        ell(mp, 23, 22, 5, 4, SNOW, hi=(WHITE, 1.2), lo=(SNOW_LO, 1.2))
    else:
        ell(mp, 10, 22, 4, 3, SNOW, hi=(WHITE, 1), lo=(SNOW_LO, 1))
    mound = outline_img(mound, C(110, 150, 196))
    im.alpha_composite(mound)
    setp(im.load(), 14, 17, WHITE)
    return im


def crystal(var):
    im = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    s = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    ell(s.load(), 16, 27, 11, 3, C(150, 190, 225, 110))
    LIT, MIDC, SH = C(214, 242, 254), C(168, 214, 244), C(122, 176, 226)
    parts = ([(16, 4, 21, 10, 20, 26, 12, 26, 11, 10)] +
             [(24, 12, 27, 17, 26, 26, 21, 26, 22, 17)]) if var == 0 else \
            ([(14, 6, 19, 12, 18, 26, 10, 26, 9, 12)] + [(23, 9, 26, 15, 25, 26, 20, 26, 20, 15)] +
             [(5, 16, 8, 20, 7, 26, 2, 26, 2, 20)])
    for (tx, ty, rx, ry, brx, bry, blx, bly, lx, ly) in parts:
        mid = (tx + (brx + blx) // 2) // 2
        d.polygon([(tx, ty), (lx, ly), (blx, bly), (mid, bly)], fill=LIT)
        d.polygon([(tx, ty), (mid, bly), (brx, bry), (rx, ry)], fill=SH)
        d.line([(tx, ty), (mid, bly)], fill=MIDC)
        d.line([(lx + 2, ly + 3), (lx + 2, ly + 8)], fill=WHITE)
    im = outline_img(im, C(52, 96, 160))
    out = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    out.alpha_composite(s)
    out.alpha_composite(im)
    return out


def fishbone():
    im = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    B = C(244, 247, 250)
    d.line([(7, 18), (23, 18)], fill=B)
    for x in (10, 13, 16, 19):
        d.line([(x, 14), (x, 22)], fill=B)
    d.polygon([(2, 14), (2, 22), (7, 18)], fill=B)
    d.ellipse([22, 14, 29, 22], fill=B)
    d.point([(26, 17)], fill=C(40, 60, 100))
    d.point([(27, 17)], fill=C(40, 60, 100))
    im = outline_img(im, C(100, 134, 178))
    sh = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    ell(sh.load(), 16, 24, 12, 2.2, C(150, 190, 225, 90))
    sh.alpha_composite(im)
    return sh


def frozen_fish():
    im, px = blank()
    ell(px, 15, 16, 8, 4.2, C(118, 168, 214, 175))
    d = ImageDraw.Draw(im)
    d.polygon([(22, 16), (29, 11), (29, 21)], fill=C(118, 168, 214, 175))
    ell(px, 14, 14.5, 5, 1, C(190, 225, 248, 150))
    setp(px, 10, 15, C(30, 60, 110, 200))
    return im


def chunk(kind, i):
    bob = (0, -1, 0, 1)[i]
    im = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    sh = im.load()
    ell(sh, 16, 25, 12 + (i % 2), 3.4, C(14, 50, 110, 110))
    body = Image.new("RGBA", (T, T), (0, 0, 0, 0))
    bp = body.load()
    if kind == "a":
        ell(bp, 16, 18 + bob + 3, 9, 6, CLIFF_MID, lo=(CLIFF_LOW, 1.5))
        ell(bp, 16, 16 + bob, 9, 6, ICE_LIGHT, hi=(WHITE, 1.2), lo=(ICE_MID, 1.5))
    else:
        ell(bp, 11, 19 + bob + 3, 6, 4.5, CLIFF_MID, lo=(CLIFF_LOW, 1.2))
        ell(bp, 11, 17 + bob, 6, 4.5, ICE_LIGHT, hi=(WHITE, 1), lo=(ICE_MID, 1.2))
        ell(bp, 21, 17 + bob + 3, 5, 3.6, CLIFF_MID, lo=(CLIFF_LOW, 1.2))
        ell(bp, 21, 15 + bob, 5, 3.6, ICE_LIGHT, hi=(WHITE, 1), lo=(ICE_MID, 1.2))
    body = outline_img(body)
    im.alpha_composite(body)
    ring(im.load(), 16, 24, 11 + i * 1.2, 3 + i * .4, C(215, 240, 255, 200 - i * 45))
    return im


# ============================================================================
# BUILD / WRITE
# ============================================================================
def build():
    tiles = {}
    masks = all_masks()
    for m in masks:
        tiles[f"ice_{m}"] = ice_autotile(m, 0)
    tiles["ice_255_b"] = ice_autotile(255, 1)
    tiles["ice_255_c"] = ice_autotile(255, 2)
    for m in masks:
        tiles[f"side_{m}"] = side_autotile(m)
    for m in masks:
        tiles[f"foam_{m}"] = foam_autotile(m)
    for s in (1, 2, 3):
        tiles[f"crack_{s}"] = crack_overlay(s)
    for i, R in enumerate((3.6, 6.0, 9.0, 11.6), start=1):
        tiles[f"hole_{i}"] = hole_tile(R, 40 + i)
    for t in range(6):
        tiles[f"water_{t}"] = water_tile(t)
    for i, f in enumerate(fall_frames()):
        tiles[f"fall_{i}"] = f
    for v in range(3):
        tiles[f"snow_patch_{v}"] = snow_patch(v)
    for v in range(3):
        tiles[f"ice_patch_{v}"] = ice_patch(v)
    for v in range(2):
        tiles[f"frost_{v}"] = frost(v)
        tiles[f"snow_mound_{v}"] = snow_mound(v)
        tiles[f"crystal_{v}"] = crystal(v)
    tiles["fishbone"] = fishbone()
    tiles["frozen_fish"] = frozen_fish()
    for kind in "ab":
        for i in range(4):
            tiles[f"chunk_{kind}_{i}"] = chunk(kind, i)
    anims = {
        "water": {"frames": [f"water_{t}" for t in range(6)], "frameRate": 4, "loop": True},
        "fall": {"frames": [f"fall_{i}" for i in range(7)], "frameRate": 12, "loop": False},
        "chunk_a": {"frames": [f"chunk_a_{i}" for i in range(4)], "frameRate": 3, "loop": True},
        "chunk_b": {"frames": [f"chunk_b_{i}" for i in range(4)], "frameRate": 3, "loop": True},
    }
    return tiles, anims, masks


def write(tiles, anims, masks, out_dir):
    os.makedirs(out_dir, exist_ok=True)
    names = list(tiles)
    rows = (len(names) + COLS - 1) // COLS
    sheet = Image.new("RGBA", (COLS * T, rows * T), (0, 0, 0, 0))
    frames = {}
    for i, n in enumerate(names):
        x, y = (i % COLS) * T, (i // COLS) * T
        sheet.alpha_composite(tiles[n], (x, y))
        frames[n] = {"frame": {"x": x, "y": y, "w": T, "h": T},
                     "spriteSourceSize": {"x": 0, "y": 0, "w": T, "h": T},
                     "sourceSize": {"w": T, "h": T}, "rotated": False, "trimmed": False}
    sheet.save(os.path.join(out_dir, "tiles.png"))
    with open(os.path.join(out_dir, "tiles.json"), "w") as f:
        json.dump({"frames": frames, "animations": anims,
                   "autotile": {"bits": {"N": 1, "E": 2, "S": 4, "W": 8, "NE": 16, "SE": 32, "SW": 64, "NW": 128},
                                "rule": "clear a diagonal bit unless BOTH adjacent side bits are set",
                                "masks": masks, "layers": ["foam_<mask>", "side_<mask> (+sideOffset px down)", "ice_<mask>"],
                                "sideOffset": SIDE_OFFSET, "interiorVariants": ["ice_255", "ice_255_b", "ice_255_c"]},
                   "meta": {"image": "tiles.png", "format": "RGBA8888", "tileSize": T,
                            "size": {"w": sheet.width, "h": sheet.height}, "scale": "1"}}, f, indent=1)
    Z, PAD, LAB = 2, 4, 10
    pw = COLS * (T * Z + PAD)
    ph = rows * (T * Z + PAD + LAB)
    pv = Image.new("RGBA", (pw, ph), (74, 70, 96, 255))
    d = ImageDraw.Draw(pv)
    font = ImageFont.load_default()
    for i, n in enumerate(names):
        x = (i % COLS) * (T * Z + PAD)
        y = (i // COLS) * (T * Z + PAD + LAB)
        d.text((x + 1, y), n.replace("snow_", "s_").replace("chunk_", "ch_")[:11], fill=(255, 255, 255, 255), font=font)
        pv.alpha_composite(tiles[n].resize((T * Z, T * Z), Image.NEAREST), (x, y + LAB))
    pv.convert("RGB").save(os.path.join(out_dir, "tiles_preview.png"))
    return sheet.size


# ============================================================================
# DEMO MAP
# ============================================================================
def canon(ice, x, y):
    b = lambda dx, dy: ice(x + dx, y + dy)
    m = 0
    if b(0, -1): m |= N_
    if b(1, 0): m |= E_
    if b(0, 1): m |= S_
    if b(-1, 0): m |= W_
    if b(1, -1) and m & N_ and m & E_: m |= NE_
    if b(1, 1) and m & S_ and m & E_: m |= SE_
    if b(-1, 1) and m & S_ and m & W_: m |= SW_
    if b(-1, -1) and m & N_ and m & W_: m |= NW_
    return m


def demo(tiles, out_dir, W=34, H=22):
    rng = random.Random(11)
    ph = [rng.uniform(0, 6.28) for _ in range(4)]
    cx, cy = W / 2 - .5, H / 2 - .5

    def solid(x, y):
        if not (0 <= x < W and 0 <= y < H):
            return False
        dx, dy = (x - cx) / (W * .40), (y - cy) / (H * .38)
        th = math.atan2(dy, dx)
        r = 1 + .13 * math.sin(2 * th + ph[0]) + .09 * math.sin(3 * th + ph[1]) + .06 * math.sin(5 * th + ph[2]) + .045 * math.sin(9 * th + ph[3])
        return math.hypot(dx, dy) < r

    grid = [[solid(x, y) for x in range(W)] for y in range(H)]
    # remove 1-tile spikes / holes in the silhouette so autotiling stays valid
    for _ in range(2):
        for y in range(H):
            for x in range(W):
                nb = sum(solid2(grid, x + dx, y + dy, W, H) for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)))
                if grid[y][x] and nb <= 1:
                    grid[y][x] = False
                elif not grid[y][x] and nb >= 3:
                    grid[y][x] = True
    ice = lambda x, y: solid2(grid, x, y, W, H)
    img = Image.new("RGBA", (W * T, H * T), (0, 0, 0, 255))
    for y in range(H):
        for x in range(W):
            img.alpha_composite(tiles["water_0"], (x * T, y * T))
    # a few floating chunks in the sea
    chunks = [(1, 2, "a", 0), (31, 1, "b", 2), (2, 18, "b", 1), (32, 19, "a", 3), (16, 0, "a", 1), (28, 20, "b", 0), (5, 9, "a", 2)]
    for (x, y, k, f) in chunks:
        if not ice(x, y):
            img.alpha_composite(tiles[f"chunk_{k}_{f}"], (x * T, y * T))
    ice_cells = [(x, y) for y in range(H) for x in range(W) if ice(x, y)]
    for (x, y) in ice_cells:
        img.alpha_composite(tiles[f"foam_{canon(ice, x, y)}"], (x * T, y * T))
    for (x, y) in ice_cells:
        img.alpha_composite(tiles[f"side_{canon(ice, x, y)}"], (x * T, y * T + SIDE_OFFSET))
    interior = []
    for (x, y) in ice_cells:
        m = canon(ice, x, y)
        name = f"ice_{m}"
        if m == 255:
            name = rng.choice(["ice_255", "ice_255", "ice_255_b", "ice_255_c"])
            interior.append((x, y))
        img.alpha_composite(tiles[name], (x * T, y * T))
    rng.shuffle(interior)
    for (x, y) in interior[:70]:
        if rng.random() < .55:
            img.alpha_composite(tiles[f"ice_patch_{rng.randrange(3)}"], (x * T, y * T))
    props = ["snow_patch_0", "snow_patch_1", "snow_patch_2", "frost_0", "frost_1", "frozen_fish",
             "snow_mound_0", "snow_mound_1", "crystal_0", "crystal_1", "fishbone"]
    used = set()
    k = 0
    for (x, y) in interior:
        if any(abs(x - ux) < 2 and abs(y - uy) < 2 for ux, uy in used):
            continue
        if k >= 46:
            break
        p = props[k % len(props)] if k < len(props) else rng.choice(props)
        used.add((x, y))
        img.alpha_composite(tiles[p], (x * T, y * T))
        k += 1
    crack_cells = [c for c in interior if c not in used][:9]
    for i, (x, y) in enumerate(crack_cells):
        img.alpha_composite(tiles[f"crack_{1 + i % 3}"], (x * T, y * T))
    for (hx, hy, kk) in ((250, 250, 2), (700, 180, 3), (520, 470, 4), (860, 420, 1), (330, 560, 2)):
        img.alpha_composite(tiles[f"hole_{kk}"], (hx - 16, hy - 16))
    edge_cells = [(x, y) for (x, y) in ice_cells if canon(ice, x, y) != 255]
    fx, fy = edge_cells[len(edge_cells) // 3]
    img.alpha_composite(tiles["fall_3"], (fx * T, fy * T))
    img.convert("RGB").save(os.path.join(out_dir, "tiles_demo.png"))


def solid2(grid, x, y, W, H):
    return 0 <= x < W and 0 <= y < H and grid[y][x]


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="client/assets")
    a = ap.parse_args()
    tiles, anims, masks = build()
    sz = write(tiles, anims, masks, a.out)
    demo(tiles, a.out)
    print(f"wrote tiles.png ({sz[0]}x{sz[1]}, {len(tiles)} tiles), tiles.json, tiles_preview.png, tiles_demo.png -> {a.out}")
