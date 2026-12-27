import * as THREE from "three";

/** Geometry the 3D plan is made of: outlines in metres, merged prisms, instanced boxes. */

/** x to the right, z towards the viewer (down on the drawing), in metres. */
export type Pt = readonly [number, number];
type V3 = readonly [number, number, number];

const next = <T>(p: readonly T[], i: number) => p[(i + 1) % p.length]!;
const prev = <T>(p: readonly T[], i: number) => p[(i + p.length - 1) % p.length]!;

export const signedArea = (p: readonly Pt[]) =>
  p.reduce((sum, a, i) => sum + a[0] * next(p, i)[1] - next(p, i)[0] * a[1], 0) / 2;

export const isInside = (x: number, z: number, p: readonly Pt[]) => {
  let hit = false;
  p.forEach(([x1, z1], i) => {
    const [x2, z2] = next(p, i);
    if (z1 > z !== z2 > z && x < ((x2 - x1) * (z - z1)) / (z2 - z1) + x1) hit = !hit;
  });
  return hit;
};

export interface Box2 {
  x0: number;
  z0: number;
  x1: number;
  z1: number;
}
export const boundsOf = (p: readonly Pt[]): Box2 => {
  const xs = p.map((q) => q[0]);
  const zs = p.map((q) => q[1]);
  return { x0: Math.min(...xs), z0: Math.min(...zs), x1: Math.max(...xs), z1: Math.max(...zs) };
};
export const rect = (x0: number, z0: number, x1: number, z1: number): Pt[] => [
  [x0, z0],
  [x1, z0],
  [x1, z1],
  [x0, z1],
];

/** Moves every side inwards by `gap` metres (outwards when negative). */
export const inset = (p: readonly Pt[], gap: number): Pt[] => {
  const s = signedArea(p) > 0 ? 1 : -1;
  const lines = p.map((a, i) => {
    const b = next(p, i);
    const dx = b[0] - a[0];
    const dz = b[1] - a[1];
    const len = Math.hypot(dx, dz) || 1;
    return { x: a[0] - (dz / len) * s * gap, z: a[1] + (dx / len) * s * gap, dx, dz };
  });
  return lines.map((l, i) => {
    const k = prev(lines, i);
    const cross = k.dx * l.dz - k.dz * l.dx;
    if (Math.abs(cross) < 1e-6) return [l.x, l.z];
    const t = ((l.x - k.x) * l.dz - (l.z - k.z) * l.dx) / cross;
    return [k.x + k.dx * t, k.z + k.dz * t];
  });
};

/** Repeatable "random" numbers, so the same colony always looks the same. */
export const seeded = (seed: number) => () => (seed = (seed * 16807) % 2147483647) / 2147483647;

/** Coloured prisms merged into one mesh. */
export class Prisms {
  private position: number[] = [];
  private normal: number[] = [];
  private color: number[] = [];

  /** Triangles so far. */
  get count() {
    return this.position.length / 9;
  }

  private triangle(a: V3, b: V3, c: V3, n: V3, tint: THREE.Color) {
    const u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]] as const;
    const v = [c[0] - a[0], c[1] - a[1], c[2] - a[2]] as const;
    const facing =
      (u[1] * v[2] - u[2] * v[1]) * n[0] + (u[2] * v[0] - u[0] * v[2]) * n[1] + (u[0] * v[1] - u[1] * v[0]) * n[2];
    for (const p of facing < 0 ? [a, c, b] : [a, b, c]) {
      this.position.push(...p);
      this.normal.push(...n);
      this.color.push(tint.r, tint.g, tint.b);
    }
  }

  add(outline: readonly Pt[], y0: number, y1: number, top: string, side = top) {
    const topTint = new THREE.Color(top);
    const sideTint = new THREE.Color(side);
    const flat = outline.map((p) => new THREE.Vector2(p[0], p[1]));
    const at = (i: number, y: number): V3 => [outline[i]![0], y, outline[i]![1]];
    for (const face of THREE.ShapeUtils.triangulateShape(flat, [])) {
      this.triangle(at(face[0]!, y1), at(face[1]!, y1), at(face[2]!, y1), [0, 1, 0], topTint);
    }
    const s = signedArea(outline) > 0 ? 1 : -1;
    outline.forEach((a, i) => {
      const j = (i + 1) % outline.length;
      const b = outline[j]!;
      const len = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1;
      const n: V3 = [((b[1] - a[1]) / len) * s, 0, (-(b[0] - a[0]) / len) * s];
      this.triangle(at(i, y0), at(j, y0), at(j, y1), n, sideTint);
      this.triangle(at(i, y0), at(j, y1), at(i, y1), n, sideTint);
    });
  }

  mesh(material: THREE.Material) {
    const g = new THREE.BufferGeometry();
    g.setAttribute("position", new THREE.Float32BufferAttribute(this.position, 3));
    g.setAttribute("normal", new THREE.Float32BufferAttribute(this.normal, 3));
    g.setAttribute("color", new THREE.Float32BufferAttribute(this.color, 3));
    return new THREE.Mesh(g, material);
  }
}

interface BoxItem {
  at: V3;
  size: V3;
  tint: string;
  /** Turn around the vertical, then lean, in radians. */
  turn: number;
  lean: number;
  /** The plot this box belongs to. */
  code: string | null;
}

/** Thousands of boxes in one draw call; everything built is made of these. */
export class Boxes {
  private items: BoxItem[] = [];

  add(at: V3, size: V3, tint: string, turn = 0, lean = 0, code: string | null = null) {
    this.items.push({ at, size, tint, turn, lean, code });
  }

  codeOf(instance: number) {
    return this.items[instance]?.code ?? null;
  }

  mesh() {
    const m = new THREE.InstancedMesh(
      new THREE.BoxGeometry(1, 1, 1),
      new THREE.MeshLambertMaterial(),
      Math.max(1, this.items.length)
    );
    const o = new THREE.Object3D();
    const tint = new THREE.Color();
    o.rotation.order = "YXZ";
    m.count = this.items.length;
    this.items.forEach((b, i) => {
      o.position.set(...b.at);
      o.scale.set(...b.size);
      o.rotation.set(0, b.turn, b.lean);
      o.updateMatrix();
      m.setMatrixAt(i, o.matrix);
      m.setColorAt(i, tint.set(b.tint));
    });
    m.castShadow = true;
    m.receiveShadow = true;
    m.frustumCulled = false;
    return m;
  }
}

export const paintedTexture = (
  width: number,
  height: number,
  paint: (g: CanvasRenderingContext2D, width: number, height: number) => void
) => {
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const g = canvas.getContext("2d");
  if (g) paint(g, width, height);
  const t = new THREE.CanvasTexture(canvas);
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = 8;
  return t;
};
