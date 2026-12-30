#!/usr/bin/env python3
"""Generate the README capability icons.

All icons are drawn here from scratch (no emoji, no third-party icon set):
24x24 line art, 1.9px round-cap strokes, brand gradient #3d8bff -> #63e2ff.

Outputs:
  docs/icons/<name>.svg    vector source (also handy for docs / website use)
  docs/icons/<name>.png    48x48 raster used by the README (2.4x of the 20px display size)

Usage:  python3 tools/make_readme_icons.py
Needs:  cairosvg, pillow
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "icons"

GRAD = (
    '<defs><linearGradient id="g" x1="0" y1="0" x2="24" y2="24" '
    'gradientUnits="userSpaceOnUse">'
    '<stop offset="0" stop-color="#3d8bff"/>'
    '<stop offset="1" stop-color="#63e2ff"/>'
    '</linearGradient></defs>'
)

# name -> stroke geometry (each entry is drawn with stroke="url(#g)")
ICONS = {
    # MCP 直连 —— 两个链环
    "mcp": [
        '<path d="M10.6 13.4l2.8-2.8"/>',
        '<path d="M13.2 16.2l-1.9 1.9a3.1 3.1 0 01-4.4-4.4l1.9-1.9"/>',
        '<path d="M10.8 7.8l1.9-1.9a3.1 3.1 0 014.4 4.4l-1.9 1.9"/>',
    ],
    # Java 逆向 —— 咖啡杯
    "java": [
        '<path d="M5.6 9.4h10.8v5.2a4.4 4.4 0 01-4.4 4.4h-2a4.4 4.4 0 01-4.4-4.4z"/>',
        '<path d="M16.4 11.2h1.5a2.3 2.3 0 010 4.6h-1.5"/>',
        '<path d="M8.6 6.2V4.1M12 6.2V3.4M15.4 6.2V4.1"/>',
    ],
    # 反射调用 —— 对象 + 出/回两条调用箭头
    "reflect": [
        '<circle cx="5.4" cy="12" r="2.5"/>',
        '<path d="M7.9 10.4h9.6"/>',
        '<path d="M15.3 8.1l2.4 2.3-2.4 2.3"/>',
        '<path d="M17.5 15.6H8"/>',
        '<path d="M10.4 13.3L8 15.6l2.4 2.3"/>',
    ],
    # Java Hook —— 挂钩
    "hook": [
        '<circle cx="12" cy="4.4" r="1.8"/>',
        '<path d="M12 6.2V13"/>',
        '<path d="M12 13a4.5 4.5 0 11-9 0V11"/>',
    ],
    # 原生插桩 —— 芯片
    "native": [
        '<rect x="6.5" y="6.5" width="11" height="11" rx="2.2"/>',
        '<rect x="10" y="10" width="4" height="4" rx="1"/>',
        '<path d="M9 3v3.5M15 3v3.5M9 17.5V21M15 17.5V21"/>',
        '<path d="M3 9h3.5M3 15h3.5M17.5 9H21M17.5 15H21"/>',
    ],
    # Rhino JS —— 花括号 + 分号
    "rhino": [
        '<path d="M9.4 4.6c-1.6 0-2.3.8-2.3 2.2v2.1c0 1.4-.6 2.2-1.6 3.1 '
        '1 1 1.6 1.7 1.6 3.1v2.1c0 1.4.7 2.2 2.3 2.2"/>',
        '<path d="M14.6 4.6c1.6 0 2.3.8 2.3 2.2v2.1c0 1.4.6 2.2 1.6 3.1 '
        '-1 1-1.6 1.7-1.6 3.1v2.1c0 1.4-.7 2.2-2.3 2.2"/>',
        '<path d="M12 10.2v.01"/>',
        '<path d="M12 13.6v3"/>',
    ],
    # 运行期插件 —— 拼图
    "plugin": [
        '<path d="M9.6 4.6a1.9 1.9 0 013.8 0V6h3.1a1 1 0 011 1v3.1h1.5a1.9 1.9 0 010 3.8h-1.5V17a1 1 0 01-1 1h-3.1v1.5'
        'a1.9 1.9 0 01-3.8 0V18H5.9a1 1 0 01-1-1v-3.1h1.6a1.9 1.9 0 000-3.8H4.9V7a1 1 0 011-1h3.7z"/>',
    ],
    # UI 自动化 —— 按钮 + 落点准星
    "ui": [
        '<rect x="4" y="4" width="16" height="16" rx="4"/>',
        '<circle cx="12" cy="12" r="2.3"/>',
        '<path d="M12 7v1.4M12 15.6V17M7 12h1.4M15.6 12H17"/>',
    ],
    # 事件流 —— 脉冲波形
    "events": [
        '<path d="M2.4 12h3.8l2.4-5.6 4 11.2 2.4-5.6h6.2"/>',
    ],
    # 崩溃诊断 —— 警告三角
    "crash": [
        '<path d="M12 4.2l8.6 15H3.4z"/>',
        '<path d="M12 10v3.8"/>',
        '<path d="M12 16.6v.01"/>',
    ],
    # APK 静态分析 —— 包裹盒子
    "apk": [
        '<path d="M3.5 8.2L12 4l8.5 4.2v7.6L12 20l-8.5-4.2z"/>',
        '<path d="M3.5 8.2L12 12.4l8.5-4.2"/>',
        '<path d="M12 12.4V20"/>',
    ],
    # 双传输 —— 插头
    "transport": [
        '<path d="M9 3.5v4M15 3.5v4"/>',
        '<path d="M7 7.5h10v4.2a5 5 0 01-5 5 5 5 0 01-5-5z"/>',
        '<path d="M12 16.7V21"/>',
    ],
}

TPL = (
    '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" '
    'fill="none" stroke="url(#g)" stroke-width="1.9" stroke-linecap="round" '
    'stroke-linejoin="round">\n'
    + GRAD
    + "\n"
    + "{body}\n"
    + "</svg>\n"
)


def main():
    from cairosvg import svg2png
    from PIL import Image
    import io

    OUT.mkdir(parents=True, exist_ok=True)
    for name, parts in ICONS.items():
        svg = TPL.format(body="\n".join(parts))
        (OUT / f"{name}.svg").write_text(svg, encoding="utf-8")
        big = svg2png(bytestring=svg.encode(), output_width=96, output_height=96)
        im = Image.open(io.BytesIO(big)).convert("RGBA").resize((48, 48), Image.LANCZOS)
        im.save(OUT / f"{name}.png", optimize=True)
        print(f"{name}: svg+png")
    print(f"{len(ICONS)} icons -> {OUT}")


if __name__ == "__main__":
    main()
