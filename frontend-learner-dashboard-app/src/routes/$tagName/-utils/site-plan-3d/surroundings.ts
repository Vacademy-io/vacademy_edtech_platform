import * as THREE from "three";
import { PAINT } from "./paint";
import { Boxes, boundsOf, paintedTexture, type Pt } from "./solids";

/** Everything around the plots: fields, hills, walls, the entrance gate, parks and trees. */

export interface Tree {
  x: number;
  z: number;
  size: number;
  /** Garden trees are greener than the ones out in the fields. */
  garden: boolean;
}

export const addLand = (scene: THREE.Scene, random: () => number, scale: number) => {
  const tones = [PAINT.fieldOchre, PAINT.fieldGreen, PAINT.fieldStraw, PAINT.fieldOlive, PAINT.fieldDeep, PAINT.fieldDry, PAINT.fieldMoss];
  const fields = paintedTexture(1024, 1024, (g, w) => {
    for (let y = 0; y < w; y += 64) {
      for (let x = -40; x < w; ) {
        const width = 50 + random() * 110;
        g.fillStyle = tones[Math.floor(random() * tones.length)]!;
        g.fillRect(x, y, width, 64);
        g.fillStyle = PAINT.furrow;
        g.globalAlpha = 0.16;
        for (let k = 0; k < width; k += 5) g.fillRect(x + k, y, 1.4, 64);
        g.globalAlpha = 0.5;
        g.fillRect(x, y, 2, 64);
        g.fillRect(x, y, width, 2);
        g.globalAlpha = 1;
        x += width;
      }
    }
  });
  fields.wrapS = fields.wrapT = THREE.RepeatWrapping;
  fields.repeat.set(4, 4);
  const land = new THREE.Mesh(
    new THREE.CircleGeometry(2200 * scale, 48).rotateX(-Math.PI / 2),
    new THREE.MeshLambertMaterial({ map: fields })
  );
  land.position.y = -0.35;
  land.receiveShadow = true;
  scene.add(land);

  // two low ridges on the horizon
  for (const [z0, tint, height] of [
    [-1000 * scale, PAINT.ridgeFar, 46 * scale],
    [960 * scale, PAINT.ridgeNear, 78 * scale],
  ] as const) {
    const steps = 90;
    const at = (i: number): Pt => [
      (i / steps - 0.5) * 3000 * scale,
      height * (0.55 + 0.28 * Math.sin(i * 0.17 + z0) + 0.17 * Math.sin(i * 0.43)),
    ];
    const v: number[] = [];
    for (let i = 0; i < steps; i++) {
      const [ax, ay] = at(i);
      const [bx, by] = at(i + 1);
      v.push(ax, -5, z0, bx, -5, z0, bx, by, z0, ax, -5, z0, bx, by, z0, ax, ay, z0);
    }
    const g = new THREE.BufferGeometry();
    g.setAttribute("position", new THREE.Float32BufferAttribute(v, 3));
    scene.add(new THREE.Mesh(g, new THREE.MeshBasicMaterial({ color: tint, side: THREE.DoubleSide, fog: false })));
  }
};

export interface Gate {
  x0: number;
  x1: number;
  z: number;
}

const addWall = (boxes: Boxes, a: Pt, b: Pt) => {
  const len = Math.hypot(b[0] - a[0], b[1] - a[1]);
  if (len < 0.3) return;
  const turn = -Math.atan2(b[1] - a[1], b[0] - a[0]);
  const x = (a[0] + b[0]) / 2;
  const z = (a[1] + b[1]) / 2;
  boxes.add([x, 0.85, z], [len + 0.2, 1.9, 0.22], PAINT.wall, turn);
  boxes.add([x, 1.85, z], [len + 0.3, 0.14, 0.36], PAINT.wallCap, turn);
};

/** The boundary wall, open where the entrance road meets it. */
export const addWalls = (boxes: Boxes, ground: readonly Pt[], gate: Gate | null) =>
  ground.forEach((a, i) => {
    const b = ground[(i + 1) % ground.length]!;
    const lo = Math.min(a[0], b[0]);
    const hi = Math.max(a[0], b[0]);
    const atGate = gate && Math.abs(a[1] - gate.z) < 2 && Math.abs(b[1] - gate.z) < 2 && lo < gate.x0 && hi > gate.x1;
    if (!atGate) return addWall(boxes, a, b);
    addWall(boxes, [lo, a[1]], [gate.x0, a[1]]);
    addWall(boxes, [gate.x1, a[1]], [hi, a[1]]);
  });

export const addGate = (scene: THREE.Scene, boxes: Boxes, { x0, x1, z }: Gate, sign: string) => {
  const cream = PAINT.gateCream;
  const white = PAINT.gateWhite;
  const px = (x0 + x1) / 2 + 0.6;
  boxes.add([x0 + 0.3, 2.7, z], [0.7, 5.4, 3], cream);
  boxes.add([x1 - 0.3, 2.3, z], [0.7, 4.6, 3], cream);
  boxes.add([px, 2.9, z], [2.5, 5.8, 2.6], PAINT.gateBrick);
  boxes.add([(x0 + px + 1.6) / 2, 5.55, z], [px + 1.6 - x0, 0.4, 3.6], white);
  boxes.add([(x1 + px - 2.2) / 2, 4.55, z + 0.2], [x1 - px + 2.2, 0.4, 3.6], white);
  boxes.add([px, 3.1, z], [2.9, 0.25, 3], white);
  boxes.add([px, 1.9, z + 1.31], [1.9, 1.9, 0.08], PAINT.gateGlass);
  boxes.add([px, 0.4, z + 2.3], [2.6, 0.7, 1.2], PAINT.gatePlants);
  // both gates stand open
  for (const [a, b] of [
    [x0 + 0.76, px - 1.36],
    [px + 1.36, x1 - 0.76],
  ] as const) {
    const leaf = (b - a) * 0.48;
    for (const x of [a, b])
      for (let k = 0; k < 6; k++)
        boxes.add([x, 0.45 + k * 0.32, z - leaf / 2], [0.08, 0.2, leaf], k % 2 ? PAINT.gateSteel : PAINT.gateWood);
  }
  const [first, ...rest] = sign.trim().split(/\s+/);
  const board = (text: string, x: number, y: number, width: number) => {
    const map = paintedTexture(512, 215, (g, w, h) => {
      g.font = "800 170px Mukta, sans-serif";
      g.textAlign = "center";
      g.textBaseline = "middle";
      g.fillStyle = PAINT.signRed;
      g.fillText(text, w / 2, h * 0.55, w - 16);
    });
    const m = new THREE.Mesh(
      new THREE.PlaneGeometry(width, width * 0.42),
      new THREE.MeshBasicMaterial({ map, transparent: true, alphaTest: 0.3, side: THREE.DoubleSide })
    );
    m.position.set(x, y, z + 0.6);
    scene.add(m);
  };
  if (first) board(first, px - 1.6, 6.7, 4.4);
  if (rest.length) board(rest.join(" "), px + 3.3, 5.95, 5.2);
};

const LAWN = PAINT.lawn;

/** A lawn with a paved walk and hedges; `amenities` adds an open-air stage, a fountain and a play area. */
export const addPark = (
  scene: THREE.Scene,
  boxes: Boxes,
  trees: Tree[],
  outline: readonly Pt[],
  amenities: boolean,
  random: () => number
) => {
  const { x0, z0, x1, z1 } = boundsOf(outline);
  const w = x1 - x0;
  const h = z1 - z0;
  const cx = (x0 + x1) / 2;
  const cz = (z0 + z1) / 2;
  const roomy = w > 22 && h > 60;
  const map = paintedTexture(Math.max(64, Math.min(2048, Math.round((w * 1024) / h))), 1024, (g, W, H) => {
    const px = H / h;
    g.fillStyle = LAWN;
    g.fillRect(0, 0, W, H);
    for (let k = 0; k < 2600; k++) {
      g.fillStyle = random() < 0.5 ? PAINT.grassLight : PAINT.grassDark;
      g.fillRect(random() * W, random() * H, 3, 5);
    }
    g.strokeStyle = PAINT.walk;
    g.lineWidth = 2.6 * px;
    g.strokeRect(3.6 * px, 3.6 * px, W - 7.2 * px, H - 7.2 * px);
    g.fillStyle = PAINT.walkEntry;
    const path = 2.6 * px;
    g.fillRect(0, (H - path) / 2, 3 * px, path);
    g.fillRect(W - 3 * px, (H - path) / 2, 3 * px, path);
    g.fillRect((W - path) / 2, 0, path, 3 * px);
    g.fillRect((W - path) / 2, H - 3 * px, path, 3 * px);
    if (!amenities) return;
    // the red and yellow zigzag in the paving
    const zigzag = (x: number, y: number, step: number, upright: boolean) => {
      g.lineWidth = 0.32 * px;
      g.strokeStyle = step % 2 ? PAINT.zigzagYellow : PAINT.zigzagRed;
      g.beginPath();
      for (let k = 0; k < 5; k++) {
        const along = (k / 4 - 0.5) * 2.4 * px;
        const across = (k % 2 ? 0.3 : -0.3) * px;
        if (upright) g.lineTo(x + across, y + along);
        else g.lineTo(x + along, y + across);
      }
      g.stroke();
    };
    for (let y = 7 * px, step = 0; y < H - 6 * px; y += path, step++) {
      zigzag(3.6 * px, y, step, false);
      zigzag(W - 3.6 * px, y, step, false);
    }
    for (let x = 7 * px, step = 0; x < W - 6 * px; x += path, step++) {
      zigzag(x, 3.6 * px, step, true);
      zigzag(x, H - 3.6 * px, step, true);
    }
  });
  const lawn = new THREE.Mesh(new THREE.PlaneGeometry(w, h).rotateX(-Math.PI / 2), new THREE.MeshLambertMaterial({ map }));
  lawn.position.set(cx, 0.3, cz);
  lawn.receiveShadow = true;
  scene.add(lawn);

  const full = amenities && roomy;
  if (w > 16)
    for (let z = z0 + 6.6; z < z1 - 5; z += full ? 6 : 8)
      for (const x of [x0 + 6.4, x1 - 6.4])
        trees.push({ x: x + random(), z: z + random() * 1.5, size: 0.5 + random() * 0.22, garden: true });
  for (let z = z0 + 1.2; z < z1; z += 1.5)
    for (const x of [x0 + 0.8, x1 - 0.8])
      if (Math.abs(z - cz) > 2) boxes.add([x, 0.65, z], [0.9, 0.75, 1.5], z % 2 > 1 ? PAINT.hedgeA : PAINT.hedgeB);
  for (let x = x0 + 1.5; x < x1; x += 1.5)
    for (const z of [z0 + 0.8, z1 - 0.8]) if (Math.abs(x - cx) > 2) boxes.add([x, 0.65, z], [1.5, 0.75, 0.9], PAINT.hedgeC);
  if (!full) {
    if (w > 20 && h > 20)
      for (let k = 0; k < 12; k++)
        trees.push({ x: x0 + 9 + random() * (w - 18), z: z0 + 9 + random() * (h - 18), size: 0.7 + random() * 0.3, garden: true });
    return;
  }

  const solid = (g: THREE.BufferGeometry, tint: string, x: number, y: number, z: number) => {
    const m = new THREE.Mesh(g, new THREE.MeshLambertMaterial({ color: tint }));
    m.position.set(x, y, z);
    m.castShadow = m.receiveShadow = true;
    scene.add(m);
  };
  const disc = (r: number, y: number, height: number, z: number, tint: string) =>
    solid(new THREE.CylinderGeometry(r, r, height, 48), tint, cx, y, z);

  // open-air stage with curved steps
  const r = w * 0.29;
  const stage = z0 + 8 + r;
  disc(r, 0.38, 0.16, stage, PAINT.stage);
  for (let k = 0; k < 4; k++) {
    const inner = r - 3.6 + k * 0.9;
    const step = new THREE.Shape();
    step.absarc(0, 0, inner + 0.9, 0, Math.PI, false);
    step.absarc(0, 0, inner, Math.PI, 0, true);
    const g = new THREE.ExtrudeGeometry(step, { depth: 0.35 * (k + 1), bevelEnabled: false, curveSegments: 36 });
    solid(g.rotateX(-Math.PI / 2), k % 2 ? PAINT.stepDark : PAINT.stepLight, cx, 0.45, stage);
  }
  // fountain
  disc(w * 0.3, 0.36, 0.14, cz, PAINT.fountainRim);
  disc(w * 0.265, 0.4, 0.14, cz, PAINT.pond);
  disc(2.6, 0.55, 0.4, cz, PAINT.basin);
  disc(2.2, 0.62, 0.4, cz, PAINT.water);
  disc(0.35, 1.2, 1.5, cz, PAINT.fountainStone);
  disc(1.1, 1.95, 0.16, cz, PAINT.fountainStone);
  const drops: number[] = [];
  for (let k = 0; k < 340; k++) {
    const a = random() * Math.PI * 2;
    const t = random();
    drops.push(cx + Math.cos(a) * t * 2.1, 2.4 + 9 * t * (1 - t) - t * 1.3, cz + Math.sin(a) * t * 2.1);
  }
  const spray = new THREE.BufferGeometry();
  spray.setAttribute("position", new THREE.Float32BufferAttribute(drops, 3));
  scene.add(new THREE.Points(spray, new THREE.PointsMaterial({ color: PAINT.spray, size: 0.22, transparent: true, opacity: 0.8 })));
  // play area
  const play = z0 + h * 0.79;
  const yellow = PAINT.playYellow;
  const red = PAINT.playRed;
  disc(w * 0.3, 0.34, 0.1, play, PAINT.sand);
  for (const [x, z, floor, roof] of [
    [cx - 1.6, play - 1, PAINT.playBlue, PAINT.roofBlue],
    [cx + 2.6, play + 1.6, red, PAINT.roofRed],
  ] as const) {
    for (const i of [-0.8, 0.8]) for (const j of [-0.8, 0.8]) boxes.add([x + i, 1.7, z + j], [0.16, 3, 0.16], yellow);
    boxes.add([x, 1.6, z], [1.9, 0.16, 1.9], floor);
    solid(new THREE.ConeGeometry(1.7, 1.3, 8), roof, x, 3.8, z);
  }
  boxes.add([cx + 0.5, 1.6, play + 0.3], [3, 0.14, 0.9], PAINT.bridge, -0.55);
  boxes.add([cx - 4.1, 1, play - 1], [3.6, 0.14, 0.9], PAINT.roofRed, 0, 0.42);
  boxes.add([cx + 4.8, 1, play + 1.6], [3.4, 0.14, 0.9], PAINT.slideGreen, 0, -0.42);
  for (const x of [-3, 0, 3]) boxes.add([cx + x, 1.6, play + 6.6], [0.12, 2.6, 0.12], red);
  boxes.add([cx, 2.9, play + 6.6], [6.2, 0.12, 0.12], yellow);
  for (const x of [-1.5, 1.5]) boxes.add([cx + x, 0.95, play + 6.6], [0.9, 0.08, 0.4], PAINT.playBlue);
};

export const addTrees = (scene: THREE.Scene, trees: readonly Tree[], random: () => number) => {
  const o = new THREE.Object3D();
  const tint = new THREE.Color();
  const crowns = new THREE.InstancedMesh(new THREE.IcosahedronGeometry(1, 1), new THREE.MeshLambertMaterial(), trees.length * 3);
  const trunks = new THREE.InstancedMesh(
    new THREE.CylinderGeometry(0.14, 0.22, 1, 5),
    new THREE.MeshLambertMaterial({ color: PAINT.trunk }),
    trees.length
  );
  trees.forEach(({ x, z, size: s, garden }, i) => {
    o.rotation.set(0, 0, 0);
    o.position.set(x, 1.2 * s + 0.1, z);
    o.scale.set(s, 2.6 * s, s);
    o.updateMatrix();
    trunks.setMatrixAt(i, o.matrix);
    for (let k = 0; k < 3; k++) {
      const a = random() * Math.PI * 2;
      const away = k ? 1.1 * s : 0;
      const r = (k ? 1.35 : 1.9) * s;
      o.position.set(x + Math.cos(a) * away, (3.6 + (k ? random() * 0.7 - 0.3 : 0.5)) * s, z + Math.sin(a) * away);
      o.rotation.set(random(), a, 0);
      o.scale.set(r, r * 0.85, r);
      o.updateMatrix();
      crowns.setMatrixAt(i * 3 + k, o.matrix);
      const hue = garden ? 0.28 + random() * 0.04 : 0.22 + random() * 0.07;
      crowns.setColorAt(i * 3 + k, tint.setHSL(hue, 0.42, 0.25 + random() * 0.1));
    }
  });
  for (const m of [crowns, trunks]) {
    m.castShadow = true;
    m.frustumCulled = false;
    scene.add(m);
  }
};
