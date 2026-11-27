"""ARGEDA app icons: a geometric "A" whose crossbar is a forward arrow (delivery in motion)."""
import sys
from PIL import Image, ImageDraw

def grad(S, c1, c2):
    g = Image.new("RGBA", (S, S)); px = g.load()
    a = tuple(int(c1[i:i+2], 16) for i in (1, 3, 5)); b = tuple(int(c2[i:i+2], 16) for i in (1, 3, 5))
    for y in range(S):
        for x in range(S):
            t = (x + y) / (2 * S - 2)
            px[x, y] = tuple(int(a[k] + (b[k] - a[k]) * t) for k in range(3)) + (255,)
    return g

def mark(dr, S, a_col, arrow_col, ox=0.0, oy=0.0, k=1.0):
    P = lambda x, y: (S * (ox + x * k), S * (oy + y * k))
    w = S * 0.135 * k
    # legs of the A
    dr.line([P(.22, .82), P(.50, .17), P(.78, .82)], fill=a_col, width=int(w), joint="curve")
    for x, y in ((.22, .82), (.78, .82)):
        cx, cy = P(x, y); dr.ellipse([cx - w / 2, cy - w / 2, cx + w / 2, cy + w / 2], fill=a_col)
    cx, cy = P(.50, .17); dr.ellipse([cx - w / 2, cy - w / 2, cx + w / 2, cy + w / 2], fill=a_col)
    # arrow crossbar shooting to the right
    aw = S * 0.085 * k
    dr.line([P(.14, .60), P(.80, .60)], fill=arrow_col, width=int(aw))
    cx, cy = P(.14, .60); dr.ellipse([cx - aw / 2, cy - aw / 2, cx + aw / 2, cy + aw / 2], fill=arrow_col)
    dr.polygon([P(.76, .47), P(.95, .60), P(.76, .73)], fill=arrow_col)

def app_icon(role, S):
    if role == "client": bg, a_col, ar = grad(S, "#8C5BFF", "#3B22C9"), "white", "#C6F24E"
    else: bg, a_col, ar = grad(S, "#3A2C8C", "#0C0A1C"), "#C6F24E", "white"
    m = Image.new("L", (S, S), 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, S - 1, S - 1], radius=S // 4, fill=255)
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0)); im.paste(bg, (0, 0), m)
    mark(ImageDraw.Draw(im), S, a_col, ar, .12, .12, .76)
    return im

if __name__ == "__main__":
    role, color, res = sys.argv[1], sys.argv[2], sys.argv[3]
    big = app_icon(role, 576)
    for d, px in (("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)):
        import os; os.makedirs(f"{res}/{d}", exist_ok=True)
        big.resize((px, px), Image.LANCZOS).save(f"{res}/{d}/ic_launcher.png")
    # monochrome status-bar icon for notifications
    for d, px in (("drawable-mdpi", 24), ("drawable-xxhdpi", 72)):
        S = px * 8; im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        mark(ImageDraw.Draw(im), S, "white", "white", .04, .04, .92)
        os.makedirs(f"{res}/{d}", exist_ok=True)
        im.resize((px, px), Image.LANCZOS).save(f"{res}/{d}/ic_stat.png")
