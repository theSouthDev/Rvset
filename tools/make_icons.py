#!/usr/bin/env python3
"""Draw the Rvset launcher icon: iOS-style gradient squircle with a white R."""
import os
from PIL import Image, ImageDraw
from PIL import ImageChops

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
RES = os.path.join(ROOT, 'module', 'app', 'src', 'main', 'res')
SS = 4
C0 = (100, 210, 255)   # #64D2FF
C1 = (10, 132, 255)    # #0A84FF
C2 = (88, 86, 214)     # #5856D6


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(size):
    small = Image.new('RGB', (64, 64))
    px = small.load()
    for y in range(64):
        for x in range(64):
            t = (x + y) / 126.0
            if t < 0.55:
                c = lerp(C0, C1, t / 0.55)
            else:
                c = lerp(C1, C2, (t - 0.55) / 0.45)
            px[x, y] = c
    return small.resize((size, size), Image.LANCZOS)


def round_line(d, pts, width, fill):
    d.line(pts, fill=fill, width=width, joint='curve')
    r = width / 2.0
    for (x, y) in pts:
        d.ellipse([x - r, y - r, x + r, y + r], fill=fill)


def draw_r(d, cx, cy, u, color=(255, 255, 255, 255)):
    w = max(2, int(round(0.085 * u)))
    def P(x, y):
        return (cx + x * u, cy + y * u)
    stroke = lambda pts: round_line(d, [P(*p) for p in pts], w, color)
    stroke([(-0.16, -0.21), (-0.16, 0.22)])
    stroke([(-0.16, -0.24), (-0.02, -0.24)])
    stroke([(-0.16, 0.08), (-0.02, 0.08)])
    stroke([(0.02, 0.08), (0.19, 0.22)])
    # bowl: right half circle centered (-0.02, -0.08), radius 0.16
    bx0, by0 = P(-0.18, -0.24)
    bx1, by1 = P(0.14, 0.08)
    d.arc([bx0, by0, bx1, by1], -90, 90, fill=color, width=w)
    r = w / 2.0
    for (x, y) in (P(-0.02, -0.24), P(-0.02, 0.08)):
        d.ellipse([x - r, y - r, x + r, y + r], fill=color)


def render(size, mode):
    """mode: legacy | round | fg"""
    S = size * SS
    if mode == 'fg':
        img = Image.new('RGBA', (S, S), (0, 0, 0, 0))
        d = ImageDraw.Draw(img)
        draw_r(d, S / 2.0, S / 2.0, S)
        return img.resize((size, size), Image.LANCZOS)
    bg = gradient(S).convert('RGBA')
    d = ImageDraw.Draw(bg)
    draw_r(d, S / 2.0, S / 2.0, S)
    mask = Image.new('L', (S, S), 0)
    md = ImageDraw.Draw(mask)
    if mode == 'round':
        md.ellipse([0, 0, S - 1, S - 1], fill=255)
    else:
        md.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.225), fill=255)
    bg.putalpha(mask)
    return bg.resize((size, size), Image.LANCZOS)


def save(img, rel):
    path = os.path.join(RES, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, 'PNG')


def main():
    # colors + theme
    os.makedirs(os.path.join(RES, 'values'), exist_ok=True)
    with open(os.path.join(RES, 'values', 'colors.xml'), 'w') as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                '    <color name="ios_bg">#F2F2F7</color>\n'
                '    <color name="ios_blue">#007AFF</color>\n'
                '    <color name="ios_green">#34C759</color>\n'
                '    <color name="ios_indigo">#5856D6</color>\n</resources>\n')
    with open(os.path.join(RES, 'values', 'styles.xml'), 'w') as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                '    <style name="RvsetTheme" parent="@android:style/Theme.Material.Light.NoActionBar">\n'
                '        <item name="android:windowBackground">@color/ios_bg</item>\n'
                '        <item name="android:colorAccent">@color/ios_blue</item>\n'
                '        <item name="android:statusBarColor">@color/ios_bg</item>\n'
                '        <item name="android:navigationBarColor">@color/ios_bg</item>\n'
                '        <item name="android:windowLightStatusBar">true</item>\n'
                '        <item name="android:windowSplashScreenBackground">@color/ios_bg</item>\n'
                '    </style>\n</resources>\n')
    # gradient background drawable for adaptive icon
    bgdraw = os.path.join(RES, 'drawable', 'ic_launcher_bg.xml')
    os.makedirs(os.path.dirname(bgdraw), exist_ok=True)
    with open(bgdraw, 'w') as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n'
                '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
                '    <gradient android:type="linear" android:angle="315"\n'
                '        android:startColor="#64D2FF" android:centerColor="#0A84FF" android:endColor="#5856D6" />\n'
                '</shape>\n')
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n'
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/ic_launcher_bg" />\n'
                '    <foreground android:drawable="@drawable/ic_fg" />\n'
                '</adaptive-icon>\n')
    for name in ('ic_launcher.xml', 'ic_launcher_round.xml'):
        p = os.path.join(RES, 'mipmap-anydpi-v26', name)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        open(p, 'w').write(adaptive)
    save(render(432, 'fg'), 'drawable-xxxhdpi/ic_fg.png')
    dens = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for dpi, px in dens.items():
        save(render(px, 'legacy'), 'mipmap-%s/ic_launcher.png' % dpi)
        save(render(px, 'round'), 'mipmap-%s/ic_launcher_round.png' % dpi)
    print('icons written to', RES)


if __name__ == '__main__':
    main()
