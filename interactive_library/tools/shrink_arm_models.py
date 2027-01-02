"""Turns the robot arm models (.dae, .stl) into small files for the arm pages. usage: shrink_arm_models.py <models folder> <out folder> file...
Same shape and colours, stored as whole numbers; points closer than 1/1500 of the part's size (1/350 for very detailed parts) are joined. Read by src/arm.js (mesh())."""
import sys, re, json, struct, pathlib
import xml.etree.ElementTree as ET
import numpy as np

def nums(e, t=float): return np.array((e.text or '').split(), dtype=t)
def dae(path):
    root = ET.fromstring(re.sub(rb'\sxmlns="[^"]+"', b'', path.read_bytes(), count=1))
    byid = {e.get('id'): e for e in root.iter() if e.get('id')}
    u = root.find('asset/unit'); unit = float(u.get('meter', 1)) if u is not None else 1
    def colour(mat):
        fx = byid[mat.find('instance_effect').get('url')[1:]]; d = fx.find('.//diffuse/color'); c = nums(d) if d is not None else np.array([.8, .8, .8, 1])
        tr = fx.find('.//transparent'); tv = fx.find('.//transparency/float'); a = 1.0
        if tr is not None and tr.get('opaque') == 'RGB_ZERO': a = 1.0
        elif tv is not None: a = float(tv.text) or 1.0
        return tuple(np.round(c[:3], 3)) + (round(a, 2),)
    out = {}
    def geometry(g, M, bind):
        mesh = g.find('mesh')
        if mesh is None: return
        def source(ref):
            e = byid[ref[1:]]
            if e.tag == 'vertices': e = byid[next(i for i in e.findall('input') if i.get('semantic') == 'POSITION').get('source')[1:]]
            st = int(e.find('technique_common/accessor').get('stride', 3)); return nums(e.find('float_array')).reshape(-1, st)[:, :3]
        for prim in [p for p in mesh if p.tag in ('triangles', 'polylist')]:
            ins = prim.findall('input'); step = max(int(i.get('offset')) for i in ins) + 1; p = nums(prim.find('p'), np.int64).reshape(-1, step)
            if prim.tag == 'polylist':
                at = 0; keep = []
                for c in nums(prim.find('vcount'), np.int64):
                    for k in range(1, c - 1): keep += [at, at + k, at + k + 1]
                    at += c
                p = p[keep]
            if not len(p): continue
            v = next(i for i in ins if i.get('semantic') == 'VERTEX'); pos = source(v.get('source'))[p[:, int(v.get('offset'))]]
            n = next((i for i in ins if i.get('semantic') == 'NORMAL'), None); pos = pos @ M[:3, :3].T + M[:3, 3]
            if n is not None: nor = source(n.get('source'))[p[:, int(n.get('offset'))]] @ np.linalg.inv(M[:3, :3])
            else: t = pos.reshape(-1, 3, 3); nor = np.repeat(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), 3, 0)
            m = bind.get(prim.get('material')); c = colour(byid[m]) if m else (.8, .8, .8, 1.0)
            out.setdefault(c, []).append((pos * unit, nor))
    def node(e, M):
        for t in e:
            if t.tag == 'matrix': M = M @ nums(t).reshape(4, 4)
            elif t.tag == 'translate': T = np.eye(4); T[:3, 3] = nums(t); M = M @ T
            elif t.tag == 'scale': M = M @ np.diag([*nums(t), 1])
            elif t.tag == 'rotate':
                x, y, z, a = nums(t); a = np.radians(a); k = np.array([x, y, z]); k = k / (np.linalg.norm(k) or 1); K = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]]); R = np.eye(4); R[:3, :3] = np.eye(3) + np.sin(a) * K + (1 - np.cos(a)) * K @ K; M = M @ R
        for g in e.findall('instance_geometry'): geometry(byid[g.get('url')[1:]], M, {i.get('symbol'): i.get('target')[1:] for i in g.iter('instance_material')})
        for c in e.findall('node'): node(c, M)
    scene = byid[root.find('scene/instance_visual_scene').get('url')[1:]]
    for e in scene.findall('node'): node(e, np.eye(4))
    return {c: (np.concatenate([a for a, _ in l]), np.concatenate([b for _, b in l])) for c, l in out.items()}
def stl(path):
    raw = path.read_bytes(); n = struct.unpack('<I', raw[80:84])[0]; d = np.frombuffer(raw[84:84 + 50 * n], dtype=np.dtype([('n', '<3f4'), ('v', '<9f4'), ('a', '<u2')]))
    pos = d['v'].reshape(-1, 3).astype(float); t = pos.reshape(-1, 3, 3); return {None: (pos, np.repeat(np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0]), 3, 0))}
src, dst = map(pathlib.Path, sys.argv[1:3])
for f in sys.argv[3:]:
    parts = (stl if f.lower().endswith('.stl') else dae)(src / f); allp = np.concatenate([p for p, _ in parts.values()]); size = np.ptp(allp, axis=0).max(); head = []; body = b''; before = after = 0
    for c, (pos, nor) in parts.items():
        lo = pos.min(0); grid = size / (350 if sum(len(a) for a, _ in parts.values()) > 60000 else 1500); q = np.round((pos - lo) / grid).astype(np.int64); nor = nor / np.maximum(np.linalg.norm(nor, axis=1), 1e-30)[:, None]
        nq = np.round(nor * 5).astype(np.int64); key = np.concatenate([q, nq], 1); _, first, inv = np.unique(key, axis=0, return_index=True, return_inverse=True); inv = inv.reshape(-1, 3)
        g = q[first]; same = lambda a, b: (g[inv[:, a]] == g[inv[:, b]]).all(1); tri = inv[~(same(0, 1) | same(1, 2) | same(0, 2))]; used, idx = np.unique(tri, return_inverse=True)
        before += len(pos) // 3; after += len(tri)
        head.append(dict(colour=c, n=len(used), t=len(tri), lo=[round(float(x), 6) for x in lo], grid=float(grid)))
        for b in (q[first][used].astype('<u2').tobytes(), np.round(nor[first][used] * 127).astype('i1').tobytes(), idx.astype('<u4').tobytes()): body += b + b'\0' * (-len(b) % 4)
    h = json.dumps(head).encode(); h += b' ' * (-len(h) % 4); to = dst / (f + '.bin'); to.parent.mkdir(parents=True, exist_ok=True); to.write_bytes(struct.pack('<I', len(h)) + h + body)
    print(f'{f}: {before} -> {after} triangles, {(src / f).stat().st_size // 1024} -> {to.stat().st_size // 1024} KB, {len(parts)} colours')
