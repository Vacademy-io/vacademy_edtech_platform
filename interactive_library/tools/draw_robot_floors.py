"""Draws the floors of the robot pages (our own pictures). One pixel is 1 mm. usage: draw_robot_floors.py <folder>"""
import sys, math, random, pathlib
from PIL import Image, ImageDraw
to = pathlib.Path(sys.argv[1]); to.mkdir(parents=True, exist_ok=True); random.seed(7)
def grid(n, px, back, line, w=3):
    im = Image.new('RGB', (n * px, n * px), back); d = ImageDraw.Draw(im)
    for i in range(n + 1):
        a = min(i * px, n * px - 1); d.line([(a, 0), (a, n * px)], line, w); d.line([(0, a), (n * px, a)], line, w)
    return im
grid(9, 125, '#eef2f7', '#b9c4d3').save(to / 'grid.png', optimize=True)        # 225 cm, 25 cm squares, shown at double size
grid(1, 250, '#eef2f7', '#b9c4d3', 5).save(to / 'cell.png', optimize=True)      # one square of a maze
def stone(name, cracks):
    im = Image.new('RGB', (250, 250), '#4d5561'); d = ImageDraw.Draw(im)
    for y in range(2):
        for x in range(3):
            o = -42 if y else 0; g = random.randint(-9, 9); c = tuple(v + g for v in (134, 142, 152))
            d.rounded_rectangle([x * 84 + o + 4, y * 125 + 4, x * 84 + o + 80, y * 125 + 121], 9, c)
            if o: d.rounded_rectangle([252 - 42 + 4, 129, 290, 246], 9, (134, 142, 152))
    for _ in range(500):
        x, y = random.randrange(250), random.randrange(250); c = im.getpixel((x, y)); d.point((x, y), tuple(max(0, v - 14) for v in c))
    if cracks:
        for s in range(7):
            a, p = s * math.tau / 7, (125, 125)
            for k in range(1, 5): q = (125 + math.cos(a) * 28 * k + random.randint(-9, 9), 125 + math.sin(a) * 28 * k + random.randint(-9, 9)); d.line([p, q], '#20262e', 7 - k); p = q
    im.save(to / name, quality=85)
stone('stone.jpg', False); stone('cracked.jpg', True)
w = Image.new('RGB', (256, 256), '#2b7fd0'); d = ImageDraw.Draw(w)
for y in range(16, 256, 32):
    d.line([(x, y + 6 * math.sin(x / 256 * math.tau * 3 + y)) for x in range(0, 257, 4)], '#6fb1ea', 3)
w.save(to / 'water.png', optimize=True)
grid(9, 125, '#f7f8fa', '#e3e7ec', 2).save(to / 'plain.png', optimize=True)     # pale lines, so that a colour sensor reads white
Image.new('RGB', (1500, 1500), '#ffffff').resize((750, 750)).save(to / 'paper.png')
c = grid(9, 125, '#f7f8fa', '#e3e7ec', 2); ImageDraw.Draw(c).ellipse([562 - 225, 562 - 225, 562 + 225, 562 + 225], None, '#1565c0', 12); c.save(to / 'circle.png', optimize=True)
W = 2000
def track(name, points):                                                     # cm from the middle, y ahead
    im = Image.new('RGB', (W * 2, W * 2), '#ffffff'); d = ImageDraw.Draw(im); q = [((x * 10 + W / 2) * 2, (W / 2 - y * 10) * 2) for x, y in points]
    d.line(q, '#000000', 50)
    for x, y in q: d.ellipse([x - 25, y - 25, x + 25, y + 25], '#000000')
    im.resize((W, W), Image.LANCZOS).quantize(16).save(to / name, optimize=True)
track('curve.png', [(35 * math.sin(t / 60 * math.pi) if 0 else -60 + t + 0, -75 + t * 1.15 + 18 * math.sin(t / 24)) for t in [i / 2 for i in range(0, 260)]])
track('corners.png', [(-70, -75), (-70, 0), (-20, 0), (-20, -50), (30, -50), (30, 40), (-40, 40), (-40, 80), (70, 80)])
track('loop.png', [((62 + 10 * math.cos(3 * a)) * math.cos(a), (62 + 10 * math.cos(3 * a)) * math.sin(a)) for a in [i * math.tau / 360 for i in range(361)]])
