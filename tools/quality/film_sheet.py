"""Synthetic test target and lossless layout for film_matrix.py. GPL-3.0-only.

No photographs or external scene assets. The scene and test patches are
generated in sRGB code values. Pillow only lays out native pixels, lines
and text; it never tones, recolors or rescales a film result.
"""
from functools import lru_cache
from math import exp, sin, sqrt

from PIL import Image, ImageDraw, ImageFont

W, H = 352, 176
ORDER = """
kodak_portra_160 kodak_portra_400 kodak_portra_800 kodak_portra_800_push1 kodak_portra_800_push2
kodak_ektar_100 kodak_gold_200 kodak_ultramax_400 fujifilm_pro_400h fujifilm_c200
fujifilm_xtra_400 cinestill_800t kodak_tri_x_400 ilford_hp5_plus_400 kodak_tmax_100
fujifilm_neopan_acros_100_ii kodak_ektachrome_100 fujifilm_provia_100f fujifilm_velvia_100 kodak_kodachrome_64
kodak_vision3_50d kodak_vision3_250d kodak_vision3_200t kodak_vision3_500t kodak_verita_200d
""".split()
HUES = [(160, 38, 46), (230, 96, 48), (245, 188, 56), (156, 185, 67),
        (36, 123, 83), (29, 186, 177), (60, 159, 207), (42, 72, 147),
        (102, 64, 149), (191, 64, 134), (121, 73, 53), (234, 181, 148)]
CODES = (0, 12, 32, 59, 89, 118, 147, 176, 205, 230, 245, 255)


def mix(a, b, u):
    v = min(1.0, max(0.0, u))
    return tuple(x + v * (y - x) for x, y in zip(a, b))


def scene(x, y):
    # A matte ball, a glazed ball, pale plaster, a hard shadow and a sea
    # horizon through an arch expose both neutral and saturated responses.
    for cx, cy, radius, dark, light in [
        (0.60, .545, .218, (57, 50, 69), (255, 245, 217)),
        (1.53, .682, .137, (6, 31, 36), (71, 182, 128)),
    ]:
        u, v = (x - cx) / radius, (y - cy) / radius
        t = 1 - u * u - v * v
        if t > 0:
            z = sqrt(t)
            lum = min(1.0, max(0.0, u * .59 - v * .74 + z * .32))
            c = mix(dark, light, .1 + .9 * sqrt(lum))
            c = mix(c, (249, 114, 52), .26 * max(0, -u) * max(0, v))
            return mix(c, (255, 255, 245), max(0, .39 * u - .48 * v + .785 * z) ** 90)
    if y >= .644:
        c = mix((251, 207, 150), (226, 140, 84), (y - .64) * 3.1)
        if x < 1.15 - (y - .644) * 2.5:
            c = mix((91, 68, 75), (170, 87, 64), x)
        for xx, yy, a, b in ((.45, .766, .30, .052), (1.435, .818, .20, .033)):
            shade = ((x - xx) / a) ** 2 + ((y - yy) / b) ** 2
            if shade < 1:
                c = mix(c, (36, 27, 39), .83 - .45 * shade)
        return c
    if x < .42 - y * .12:
        if .09 < x < .195 and y > .19 - x * .44:
            return mix((18, 19, 42), (61, 36, 50), y)
        return mix((190, 45, 31), (246, 121, 57), x * 2.1 + y * .22)
    arch = (x - 1.245) ** 2 + max(0, .463 - y) ** 2
    if arch > .429 ** 2:
        if x > 1.81 + y * .23:
            return (137, 55, 51)
        c = mix((246, 204, 143), (250, 235, 203), (x - .35) / 1.30)
        return mix(c, (105, 57, 58), .56 if x < .75 - y else 0)
    if (x - 1.273) ** 2 + max(0, .488 - y) ** 2 > .408 ** 2:
        return mix((127, 65, 49), (221, 136, 76), 1 - y)
    if y > .455:
        if abs(x - 1.373) < .068 and sin(590 * y + sin(73 * x)) > .72:
            return (255, 224, 164)
        wave = .055 * sin(416 * y + 3 * sin(14 * x)) + .024 * sin(180 * x)
        return mix((26, 74, 115), (28, 181, 173), (y - .455) * 4.85 + wave)
    if y > .477 - .132 * exp(-((x - .93) / .167) ** 2):
        return (91, 104, 124)
    if (x - 1.373) ** 2 + (y - .272) ** 2 < .081 ** 2:
        return (255, 253, 226)
    return mix((22, 90, 162), (161, 217, 214), y * 2.13)


def write_target(work):
    data = bytearray()
    for row in range(H):
        for col in range(W):
            k = col * len(HUES) // W
            if row >= H - 10:
                rgb = (CODES[k],) * 3
            elif row >= H - 20:
                rgb = HUES[k]
            else:
                # Four deterministic subpixel samples; the native result
                # itself is never resampled for the contact sheet.
                samples = [scene((col + dx) / H, (row + dy) / H)
                           for dx in (.25, .75) for dy in (.25, .75)]
                rgb = tuple(round(sum(c) / 4) for c in zip(*samples))
            data.extend((*rgb, 255))
    (work / 'source.rgba').write_bytes(data)


@lru_cache(maxsize=None)
def font(family, size):
    return ImageFont.truetype(f'DejaVuSans{family}.ttf', size=size)


def compose(work, by_id, tiles, dest):
    actual = {f: (paper, scan, group) for f, paper, scan, group in tiles}
    if sorted(actual) != sorted(ORDER):
        raise ValueError('Review the 25-stock contact sheet order')
    gap, margin, top, pitch = 24, 64, 308, 258
    width, height = 2 * margin + 5 * W + 4 * gap, top + 5 * pitch + 74
    canvas = Image.new('RGB', (width, height), '#151619')
    draw = ImageDraw.Draw(canvas)
    ivory, accent, grey = '#F6F1E8', '#F9AF52', '#AFB3BB'

    def put(x, y, text, pt, color=ivory, kind='', limit=None):
        face = font(kind, pt)
        if limit:
            while draw.textlength(text, font=face) > limit and pt > 12:
                pt -= 1
                face = font(kind, pt)
            if draw.textlength(text, font=face) > limit:
                raise ValueError(f'Label too wide: {text}')
        draw.text((x, y), text, font=face, anchor='lt', fill=color)

    def paste(name, x, y):
        buf = (work / f'{name}.rgba').read_bytes()
        if len(buf) != W * H * 4 or any(v != 255 for v in buf[3::4]):
            raise ValueError(f'Invalid native tile: {name}')
        canvas.paste(Image.frombytes('RGBA', (W, H), buf), (x, y))

    right = width - margin
    put(margin, 53, 'ARGENTROOM    /    NATIVE FILM INDEX', 21, accent, 'Mono')
    put(margin - 4, 103, 'One frame, 25 stocks.', 78, ivory, '-Bold')
    put(margin, 211, 'Fixed exposure. Identical color patches. Grain and glare off.', 26, grey)
    paste('source', right - W, 47)
    put(right - W, 238, '00   /   sRGB test target', 18, ivory, 'Mono')
    draw.line((margin, 278, right, 278), fill='#45474A', width=2)
    for i, key in enumerate(ORDER):
        x = margin + (i % 5) * (W + gap)
        y = top + (i // 5) * pitch
        paper, slide, _ = actual[key]
        label = 'Direct slide scan' if slide else by_id[paper]['name']
        if paper == 'ilford_multigrade_iv_rc':
            label += '  /  Grade 2'
        paste(key, x, y)
        put(x, y + H + 16, f'{i + 1:02}', 20, accent, 'Mono')
        put(x + 38, y + H + 15, by_id[key]['name'], 20, ivory, '-Bold', W - 38)
        put(x + 38, y + H + 44, label, 16, grey, '', W - 38)
    draw.line((margin, height - 82, right, height - 82), fill='#45474A', width=2)
    put(margin, height - 53, 'FAST CPU    /    4 EV HALATION HEADROOM    /    sRGB OUTPUT', 19, accent, 'Mono')
    put(right - 555, height - 54, 'Synthetic reference only. Not a camera photograph.', 20, grey)
    canvas.save(dest, format='PNG', compress_level=9)
