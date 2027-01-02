import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import type { PlotStatus, SitePlan, SitePlanPlot } from "../../-services/site-plan-service";
import { cornersOf, parseRoads, type PlotRoad } from "../site-plan";
import { addHouse, type HouseSpot } from "./house";
import { PAINT } from "./paint";
import { Boxes, Prisms, boundsOf, inset, isInside, paintedTexture, rect, seeded, signedArea, type Pt } from "./solids";
import { addGate, addLand, addPark, addTrees, addWalls, type Gate, type Tree } from "./surroundings";

/**
 * The plot layout as a 3D colony, built from the same drawing and statuses as
 * the flat map. Loaded only when a visitor opens it (three.js is large).
 *
 * The drawing is taken to have its main road at the bottom and up = roughly
 * north; sizes in metres come from the plots' printed areas.
 */

export type ColonyView = "all" | "top" | "gate" | "park";

export interface ColonyOptions {
  /** Name on the entrance gate; none = a plain gate. */
  gateSign?: string;
  /** The park nearest the gate has a stage, a fountain and a play area. */
  parkAmenities?: boolean;
  houses: boolean;
  onPick: (code: string | null) => void;
  /** After each drawn frame: where the picked plot is on screen, and the compass turn in degrees. */
  onFrame: (pin: { x: number; y: number } | null, north: number) => void;
}

export interface Colony {
  hasGate: boolean;
  hasPark: boolean;
  intro: () => void;
  view: (name: ColonyView) => void;
  select: (code: string | null) => void;
  showHouses: (on: boolean) => void;
  tryHouse: (on: boolean) => void;
  fromRoad: () => void;
  /** Plots outside the set are greyed out; null = all. */
  highlight: (codes: ReadonlySet<string> | null) => void;
  dispose: () => void;
}

const TINT: Record<PlotStatus, string> = {
  AVAILABLE: PAINT.available,
  HOLD: PAINT.hold,
  ON_REQUEST: PAINT.onRequest,
  BOOKED: PAINT.booked,
};
const TURN: Record<PlotRoad["dir"], number> = {
  N: Math.PI,
  NE: Math.PI,
  NW: Math.PI,
  E: Math.PI / 2,
  W: -Math.PI / 2,
  S: 0,
  SE: 0,
  SW: 0,
};
const QUARTER = Math.PI / 2;
/** Length of the colony the camera positions were set up on, in metres. */
const REFERENCE_LENGTH = 340;
const FEET = 0.3048;
const vec = (x: number, y: number, z: number) => new THREE.Vector3(x, y, z);

interface Plot extends HouseSpot {
  data: SitePlanPlot;
  outline: Pt[];
  /** Half width and half height of the rectangle that fits in the outline. */
  hx: number;
  hz: number;
  label: Pt;
  firstVertex: number;
  lastVertex: number;
}

/** Largest rectangle about the middle that stays inside the outline. */
const fitRect = (outline: Pt[]) => {
  const b = boundsOf(outline);
  const x = outline.reduce((s, p) => s + p[0], 0) / outline.length;
  const z = outline.reduce((s, p) => s + p[1], 0) / outline.length;
  let hx = (b.x1 - b.x0) / 2;
  let hz = (b.z1 - b.z0) / 2;
  const fits = () =>
    [-1, 1].every((i) => [-1, 1].every((j) => isInside(x + i * hx * 0.985, z + j * hz * 0.985, outline)));
  for (let k = 0; k < 40 && !fits(); k++) {
    hx *= 0.97;
    hz *= 0.985;
  }
  return { x, z, hx, hz };
};

/** Metres per drawing unit: the middle value over all plots with a printed area. */
export const metresPerUnit = (plan: SitePlan) => {
  const areas = new Map(plan.units.map((u) => [u.code, Number(u.area_sqft) || 0]));
  const scales = plan.drawing.units
    .map((u) => Math.sqrt((areas.get(u.code) || 0) / Math.abs(signedArea(cornersOf(u.d)) || Infinity)))
    .filter((s) => s > 0)
    .sort((a, b) => a - b);
  const middle = scales[Math.floor(scales.length / 2)];
  return middle ? middle * FEET : null;
};

/** Throws when the device cannot draw 3D; the caller falls back to the flat map. */
export const createColony = async (canvas: HTMLCanvasElement, plan: SitePlan, options: ColonyOptions): Promise<Colony> => {
  const K = metresPerUnit(plan);
  if (!K) throw new Error("the plan has no plot areas to take its scale from");
  // Numbers and names are painted into textures, so the lettering has to be there first.
  await Promise.all([document.fonts?.load("700 40px Mukta", "A"), document.fonts?.load("800 40px Mukta", "श")]).catch(
    () => undefined
  );

  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: "high-performance" });
  renderer.toneMapping = THREE.NeutralToneMapping;
  renderer.toneMappingExposure = 1.14;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  renderer.shadowMap.autoUpdate = false;
  let pixelRatio = Math.min(window.devicePixelRatio || 1, 2);
  const random = seeded(7);
  const scene = new THREE.Scene();

  // ---- the drawing in metres, centred on the colony
  const shapes = plan.drawing.shapes || [];
  const groundShape = shapes.find((s) => s.kind === "ground");
  const all = groundShape ? cornersOf(groundShape.d) : plan.drawing.units.flatMap((u) => cornersOf(u.d));
  const raw = boundsOf(all);
  const toX = (x: number) => (x - (raw.x0 + raw.x1) / 2) * K;
  const toZ = (y: number) => (y - (raw.z0 + raw.z1) / 2) * K;
  const toWorld = (d: string): Pt[] => cornersOf(d).map(([x, y]) => [toX(x), toZ(y)]);
  const edge = groundShape ? toWorld(groundShape.d) : inset(rect(toX(raw.x0), toZ(raw.z0), toX(raw.x1), toZ(raw.z1)), -6);
  const ground = boundsOf(edge);
  const size = Math.max(ground.z1 - ground.z0, (ground.x1 - ground.x0) * 1.5) / REFERENCE_LENGTH;

  const roads = shapes.filter((s) => s.kind === "road").map((s) => toWorld(s.d));
  const drawingWidth = plan.drawing.width * K;
  const highwayShape = roads.find((r) => boundsOf(r).x1 - boundsOf(r).x0 > drawingWidth * 0.9 && boundsOf(r).z0 > ground.z1 - 2);
  const highway = highwayShape ? boundsOf(highwayShape) : null;
  const entryShape = highway
    ? roads.find((r) => {
        const b = boundsOf(r);
        return r !== highwayShape && b.z1 > ground.z0 && Math.abs(b.z1 - highway.z0) < 6 && b.x1 - b.x0 < 40;
      })
    : undefined;
  const entry = entryShape ? boundsOf(entryShape) : null;
  const gate: Gate | null = entry ? { x0: entry.x0, x1: entry.x1, z: entry.z0 } : null;
  const parks = shapes
    .filter((s) => s.kind === "park")
    .map((s) => toWorld(s.d))
    .sort((a, b) => boundsOf(a).z1 - boundsOf(b).z1);
  const mainPark = parks[parks.length - 1];

  // ---- light and sky
  const haze = PAINT.haze;
  scene.fog = new THREE.Fog(haze, 420 * size, 1500 * size);
  scene.background = paintedTexture(4, 512, (g, w, h) => {
    const sky = g.createLinearGradient(0, 0, 0, h);
    sky.addColorStop(0, PAINT.skyHigh);
    sky.addColorStop(0.38, PAINT.skyLow);
    sky.addColorStop(0.55, haze);
    sky.addColorStop(1, haze);
    g.fillStyle = sky;
    g.fillRect(0, 0, w, h);
  });
  scene.add(new THREE.HemisphereLight(PAINT.skyLight, PAINT.groundLight, 1.7));
  const sun = new THREE.DirectionalLight(PAINT.sunlight, 2.35);
  sun.position.set(-170, 210, 130).multiplyScalar(size);
  sun.castShadow = true;
  Object.assign(sun.shadow.camera, {
    left: -190 * size,
    right: 190 * size,
    top: 200 * size,
    bottom: -200 * size,
    near: 10,
    far: 640 * size,
  });
  const shadowPixels = Math.min(3072, renderer.capabilities.maxTextureSize);
  sun.shadow.mapSize.set(shadowPixels, shadowPixels);
  sun.shadow.bias = -0.0004;
  sun.shadow.normalBias = 0.7;
  scene.add(sun);
  addLand(scene, random, Math.max(1, size));

  // ---- floor and roads
  const vertexTint = new THREE.MeshLambertMaterial({ vertexColors: true });
  const paving = new Prisms();
  paving.add(edge, -0.3, 0.02, PAINT.concrete);
  if (highway) {
    const { z0, z1 } = highway;
    const far = 1500 * Math.max(1, size);
    const middle = (z0 + z1) / 2;
    paving.add(rect(-far, z0 - 2, far, z1 + 2), -0.3, -0.02, PAINT.verge);
    paving.add(rect(-far, z0, far, z1), -0.3, 0.05, PAINT.asphalt);
    for (const z of [z0 + 0.5, z1 - 0.7]) paving.add(rect(-far, z, far, z + 0.22), 0.05, 0.08, PAINT.edgeLine);
    for (let x = -700; x < 700; x += 9) paving.add(rect(x, middle - 0.13, x + 4, middle + 0.13), 0.05, 0.08, PAINT.centreLine);
    if (entry) {
      const { x0, x1 } = entry;
      const flare: Pt[] = [
        [x0, entry.z0 - 1],
        [x1, entry.z0 - 1],
        [x1, z0 - 7],
        [x1 + 7, z0 + 0.5],
        [x0 - 7, z0 + 0.5],
        [x0, z0 - 7],
      ];
      paving.add(flare, -0.3, 0.04, PAINT.concreteWorn);
    }
  }
  for (const r of roads) if (r !== highwayShape && r !== entryShape) paving.add(r, -0.3, 0.04, PAINT.concreteWorn);
  for (const p of parks) paving.add(p, 0, 0.27, PAINT.parkBase);
  const pavingMesh = paving.mesh(vertexTint);
  pavingMesh.receiveShadow = true;
  scene.add(pavingMesh);

  // ---- plots
  const plotOf = new Map(plan.units.map((u) => [u.code, u]));
  const plots = new Map<string, Plot>();
  const slabs = new Prisms();
  const slabOwner: string[] = [];
  for (const u of plan.drawing.units) {
    const data = plotOf.get(u.code);
    const outline = toWorld(u.d);
    if (!data || outline.length < 3) continue;
    const first = slabs.count;
    slabs.add(inset(outline, 0.22), 0, 0.34, PAINT.white, PAINT.plotSide);
    for (let i = first; i < slabs.count; i++) slabOwner[i] = u.code;
    const fit = fitRect(outline);
    const turn = TURN[parseRoads(data.roads)[0]?.dir ?? "S"];
    const sideways = Math.abs(Math.sin(turn)) > 0.5;
    plots.set(u.code, {
      ...fit,
      code: u.code,
      data,
      outline,
      turn,
      frontage: (sideways ? fit.hz : fit.hx) * 2,
      depth: (sideways ? fit.hx : fit.hz) * 2,
      label: [toX(u.x), toZ(u.y)],
      firstVertex: first * 3,
      lastVertex: slabs.count * 3,
    });
  }
  const floor = slabs.mesh(vertexTint);
  floor.receiveShadow = true;
  scene.add(floor);

  let chosen: Plot | null = null;
  let shown: ReadonlySet<string> | null = null;
  let housesOn = options.houses;
  const paintPlots = () => {
    const tints = floor.geometry.getAttribute("color") as THREE.BufferAttribute;
    const normals = floor.geometry.getAttribute("normal");
    const c = new THREE.Color();
    const faded = new THREE.Color(PAINT.plotFaded);
    const white = new THREE.Color(PAINT.white);
    for (const p of plots.values()) {
      c.set(TINT[p.data.status] ?? TINT.ON_REQUEST);
      if (shown && !shown.has(p.code)) c.lerp(faded, 0.85);
      if (p === chosen) c.lerp(white, 0.25);
      for (let i = p.firstVertex; i < p.lastVertex; i++) if (normals.getY(i) > 0.5) tints.setXYZ(i, c.r, c.g, c.b);
    }
    tints.needsUpdate = true;
  };

  // ---- walls, gate, parks, lamps, trees
  const built = new Boxes();
  const trees: Tree[] = [];
  if (groundShape) addWalls(built, edge, gate);
  if (gate) addGate(scene, built, gate, options.gateSign || "");
  for (const p of parks) addPark(scene, built, trees, p, !!options.parkAmenities && p === mainPark, random);

  const labels = plan.drawing.labels || [];
  const widthOf = (text: string) => Number(/^\s*([\d.]+)/.exec(text)?.[1]) || 0;
  const mainStreet = labels
    .filter((l) => l.kind === "road" && Math.abs(l.angle || 0) > 45 && widthOf(l.text) > 0)
    .sort((a, b) => widthOf(b.text) - widthOf(a.text))[0];
  if (mainStreet) {
    const x = toX(mainStreet.x) - widthOf(mainStreet.text) / 2 + 0.4;
    const beside = (z: number) =>
      [...plots.values()].some((p) => isInside(x - 1.8, z, p.outline)) || parks.some((p) => isInside(x - 1.8, z, p));
    for (let z = ground.z0 + 8; z < ground.z1 - 8; z += 21) {
      if (!isInside(x, z, edge) || !beside(z)) continue;
      built.add([x, 3, z], [0.14, 6, 0.14], PAINT.lampPost);
      built.add([x + 0.7, 6, z], [1.5, 0.1, 0.16], PAINT.lampPost);
      built.add([x + 1.3, 5.92, z], [0.6, 0.1, 0.3], PAINT.lampGlow);
    }
  }

  const clear = (x: number, z: number) => {
    if (highway && z > highway.z0 - 5 && z < highway.z1 + 5) return false;
    // the open strip between the colony and the main road
    if (highway && z > ground.z1 - 25 && z < highway.z0 && x > ground.x0 && x < ground.x1) return false;
    return ![[0, 0], [9, 0], [-9, 0], [0, 9], [0, -9], [6, 6], [-6, 6], [6, -6], [-6, -6]].some(([i, j]) =>
      isInside(x + i!, z + j!, edge)
    );
  };
  for (let k = 0; k < 420; k++) {
    const x = (random() - 0.5) * 1100 * size;
    const z = (random() - 0.5) * 1000 * size;
    const treeSize = 0.8 + random() * 0.9;
    if (clear(x, z)) trees.push({ x, z, size: treeSize, garden: false });
  }
  if (highway)
    for (let x = -420; x < 420; x += 7)
      trees.push({ x: x + random() * 5, z: highway.z1 + 7 + random() * 9, size: 0.7 + random() * 0.7, garden: false });
  addTrees(scene, trees, random);
  scene.add(built.mesh());

  // ---- sample houses on the booked plots
  const houses = new Boxes();
  let n = 0;
  for (const p of plots.values()) if (p.data.status === "BOOKED") addHouse(houses, p, random, n++ % 2 === 1);
  const homes = houses.mesh();
  homes.visible = housesOn;
  scene.add(homes);
  let trial: THREE.InstancedMesh | null = null;

  // ---- plot numbers and road names on the ground, turned so they stay readable
  interface Word {
    text: string;
    x: number;
    z: number;
    plot?: Plot;
    /** Runs down the drawing. */
    upright?: boolean;
    highway?: boolean;
    pixels: number;
  }
  const words: Word[] = [
    ...[...plots.values()].map((p): Word => ({ text: p.code, x: p.label[0], z: p.label[1], plot: p, pixels: 0 })),
    ...labels
      .filter((l) => l.kind !== "park" && l.kind !== "gate")
      .map((l): Word => {
        const z = toZ(l.y);
        return {
          text: l.text,
          x: toX(l.x),
          z,
          upright: Math.abs(l.angle || 0) > 45,
          highway: !!highway && z > highway.z0 && z < highway.z1,
          pixels: 0,
        };
      }),
  ];
  const CELL_W = 256;
  const CELL_H = 64;
  const COLUMNS = 8;
  const atlasW = CELL_W * COLUMNS;
  const rows = Math.ceil(words.length / COLUMNS);
  const atlasH = Math.min(renderer.capabilities.maxTextureSize, THREE.MathUtils.ceilPowerOfTwo(rows * CELL_H));
  const cellH = Math.min(CELL_H, atlasH / rows);
  const atlas = paintedTexture(atlasW, atlasH, (g) => {
    g.textAlign = "center";
    g.textBaseline = "middle";
    words.forEach((w, i) => {
      g.font = `700 ${Math.round(cellH * (w.plot ? 0.84 : 0.62))}px Mukta, sans-serif`;
      g.fillStyle = w.plot ? PAINT.plotText : w.highway ? PAINT.white : PAINT.roadText;
      w.pixels = Math.min(CELL_W - 8, g.measureText(w.text).width + 6);
      g.fillText(w.text, (i % COLUMNS) * CELL_W + CELL_W / 2, (Math.floor(i / COLUMNS) + 0.55) * cellH, CELL_W - 8);
    });
  });
  const wordGeometry = new THREE.BufferGeometry();
  const corners = new THREE.Float32BufferAttribute(new Float32Array(words.length * 18), 3);
  wordGeometry.setAttribute("position", corners);
  wordGeometry.setAttribute(
    "uv",
    new THREE.Float32BufferAttribute(
      words.flatMap((w, i) => {
        const middle = (i % COLUMNS) * CELL_W + CELL_W / 2;
        const u0 = (middle - w.pixels / 2) / atlasW;
        const u1 = (middle + w.pixels / 2) / atlasW;
        const v1 = 1 - (Math.floor(i / COLUMNS) * cellH) / atlasH;
        const v0 = v1 - cellH / atlasH;
        return [u0, v0, u1, v0, u1, v1, u0, v0, u1, v1, u0, v1];
      }),
      2
    )
  );
  const wordMesh = new THREE.Mesh(
    wordGeometry,
    new THREE.MeshBasicMaterial({
      map: atlas,
      transparent: true,
      depthWrite: false,
      side: THREE.DoubleSide,
      polygonOffset: true,
      polygonOffsetFactor: -2,
    })
  );
  wordMesh.frustumCulled = false;
  scene.add(wordMesh);
  let laidFor = "";
  const layWords = (azimuth: number) => {
    const quarter = Math.round(azimuth / QUARTER);
    const q = ((quarter % 4) + 4) % 4;
    const lean = azimuth >= quarter * QUARTER ? 1 : -1;
    if (laidFor === `${q}${lean}`) return;
    laidFor = `${q}${lean}`;
    const sideways = q % 2 === 1;
    words.forEach((w, i) => {
      let turn = q * QUARTER;
      let height = 3.4;
      const wide = w.pixels / cellH;
      if (w.plot) {
        const across = sideways ? w.plot.hz * 2 : w.plot.hx * 2;
        const down = sideways ? w.plot.hx * 2 : w.plot.hz * 2;
        height = Math.min(4.2, down * 0.8, (across * 0.86) / wide);
      } else if (w.highway) {
        turn = q === 2 ? Math.PI : 0;
        height = 7;
      } else if (!!w.upright !== sideways) turn += lean * QUARTER;
      const hw = (height * wide) / 2;
      const hh = height / 2;
      const cos = Math.cos(turn);
      const sin = Math.sin(turn);
      const y = w.plot ? 0.4 : 0.12;
      [
        [-hw, hh],
        [hw, hh],
        [hw, -hh],
        [-hw, hh],
        [hw, -hh],
        [-hw, -hh],
      ].forEach(([x, z], k) => corners.setXYZ(i * 6 + k, w.x + x! * cos + z! * sin, y, w.z - x! * sin + z! * cos));
    });
    corners.needsUpdate = true;
  };

  // ---- frame around the picked plot
  const frameMaterial = new THREE.MeshBasicMaterial({ vertexColors: true });
  let frame: THREE.Mesh | null = null;
  const drawFrame = () => {
    if (frame) {
      scene.remove(frame);
      frame.geometry.dispose();
      frame = null;
    }
    if (!chosen) return;
    const bars = new Prisms();
    const line = inset(chosen.outline, -0.15);
    line.forEach((a, i) => {
      const b = line[(i + 1) % line.length]!;
      const len = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1;
      const ux = ((b[0] - a[0]) / len) * 0.22;
      const uz = ((b[1] - a[1]) / len) * 0.22;
      const bar: Pt[] = [
        [a[0] - ux - uz, a[1] - uz + ux],
        [b[0] + ux - uz, b[1] + uz + ux],
        [b[0] + ux + uz, b[1] + uz - ux],
        [a[0] - ux + uz, a[1] - uz - ux],
      ];
      bars.add(bar, 0.1, 0.46, PAINT.plotFrame);
    });
    frame = bars.mesh(frameMaterial);
    scene.add(frame);
  };

  // ---- camera
  const camera = new THREE.PerspectiveCamera(42, 1, 1, 3200 * Math.max(1, size));
  const controls = new OrbitControls(camera, canvas);
  Object.assign(controls, {
    enableDamping: true,
    dampingFactor: 0.09,
    minDistance: 14,
    maxDistance: 640 * size,
    maxPolarAngle: 1.5,
    zoomToCursor: true,
    rotateSpeed: 0.6,
  });
  controls.touches = { ONE: THREE.TOUCH.ROTATE, TWO: THREE.TOUCH.DOLLY_PAN };
  const still = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;
  const isTall = () => camera.aspect < 0.8;
  let framesDue = 3;
  const wake = () => {
    framesDue = 3;
  };
  interface Flight {
    path: THREE.CatmullRomCurve3;
    from: THREE.Vector3;
    to: THREE.Vector3;
    start: number | null;
    ms: number;
  }
  let flight: Flight | null = null;
  const stopFlight = () => {
    flight = null;
    controls.enableDamping = true;
    wake();
  };
  const fly = (position: THREE.Vector3, target: THREE.Vector3, ms = 1500, via: THREE.Vector3[] = []) => {
    if (still) {
      camera.position.copy(position);
      controls.target.copy(target);
      return stopFlight();
    }
    controls.enableDamping = false;
    flight = {
      path: new THREE.CatmullRomCurve3([camera.position.clone(), ...via, position], false, "centripetal"),
      from: controls.target.clone(),
      to: target,
      start: null,
      ms,
    };
    wake();
  };
  const viewpoint = (name: ColonyView): [THREE.Vector3, THREE.Vector3] | null => {
    const tall = isTall();
    if (name === "top") return [vec(0, (tall ? 560 : 470) * size, 1), vec(0, 0, 0)];
    if (name === "gate") {
      if (!gate) return null;
      const x = (gate.x0 + gate.x1) / 2;
      return [vec(x - 5, tall ? 9 : 7, gate.z + (tall ? 40 : 25)), vec(x, 4, gate.z - 8)];
    }
    if (name === "park") {
      if (!mainPark) return null;
      const b = boundsOf(mainPark);
      return [
        vec(b.x0 - (tall ? 38 : 30), tall ? 52 : 34, b.z1 + (tall ? 42 : 24)),
        vec((b.x0 + b.x1) / 2, 0, (b.z0 + b.z1) / 2),
      ];
    }
    return tall
      ? [vec(78, 455, 422).multiplyScalar(size), vec(4, 0, 20).multiplyScalar(size)]
      : [vec(95, 200, 307).multiplyScalar(size), vec(0, 0, 24).multiplyScalar(size)];
  };
  const frontOf = (p: Plot) => vec(Math.sin(p.turn), 0, Math.cos(p.turn));
  const flyToPlot = (p: Plot) => {
    const f = frontOf(p);
    const k = isTall() ? 1.55 : 1;
    fly(
      vec(p.x + f.x * 34 * k + f.z * 15, 30 * k, p.z + f.z * 34 * k + 8 * Math.abs(f.x)),
      vec(p.x, 0, p.z).addScaledVector(f, isTall() ? 9 : 2)
    );
  };

  const resize = () => {
    const w = canvas.clientWidth;
    const h = canvas.clientHeight;
    if (!w || !h) return;
    renderer.setPixelRatio(pixelRatio);
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    wake();
  };
  const watcher = new ResizeObserver(resize);
  watcher.observe(canvas);
  resize();
  controls.addEventListener("change", wake);

  // ---- a tap picks a plot, a drag turns the colony
  const ray = new THREE.Raycaster();
  let press: { x: number; y: number; at: number } | null = null;
  const onDown = (e: PointerEvent) => {
    stopFlight();
    press = e.isPrimary ? { x: e.clientX, y: e.clientY, at: performance.now() } : null;
  };
  const onUp = (e: PointerEvent) => {
    if (!press || Math.hypot(e.clientX - press.x, e.clientY - press.y) > 8 || performance.now() - press.at > 600) return;
    const b = canvas.getBoundingClientRect();
    const at = new THREE.Vector2(((e.clientX - b.left) / b.width) * 2 - 1, 1 - ((e.clientY - b.top) / b.height) * 2);
    ray.setFromCamera(at, camera);
    const targets: THREE.Object3D[] = [floor];
    if (housesOn) targets.push(homes);
    if (trial) targets.push(trial);
    const hit = ray.intersectObjects(targets, false)[0];
    if (!hit) options.onPick(null);
    else if (hit.object === floor) options.onPick(slabOwner[hit.faceIndex ?? -1] ?? null);
    else if (hit.object === homes) options.onPick(houses.codeOf(hit.instanceId ?? -1));
  };
  canvas.addEventListener("pointerdown", onDown);
  canvas.addEventListener("pointerup", onUp);
  canvas.addEventListener("wheel", stopFlight, { passive: true });

  // ---- drawing: only while something moves; a slow phone gets fewer pixels
  const gaps: number[] = [];
  const watchSpeed = (gap: number) => {
    if (gap < 500) gaps.push(gap);
    if (gaps.length < 45) return;
    const middle = gaps.sort((a, b) => a - b)[22]!;
    gaps.length = 0;
    if (middle < 38 || pixelRatio <= 0.8) return;
    pixelRatio = pixelRatio > 1 ? Math.max(1, pixelRatio - 0.5) : 0.8;
    resize();
  };
  const direction = vec(0, 0, 0);
  const north = Number((plan.drawing as { north?: number }).north) || 0;
  let request = 0;
  let last = 0;
  const loop = (now: number) => {
    request = requestAnimationFrame(loop);
    const gap = now - last;
    last = now;
    if (flight) {
      flight.start ??= now;
      const k = Math.min(1, (now - flight.start) / flight.ms);
      const eased = k < 0.5 ? 4 * k ** 3 : 1 - (2 - 2 * k) ** 3 / 2;
      flight.path.getPoint(eased, camera.position);
      controls.target.lerpVectors(flight.from, flight.to, eased);
      if (k === 1) stopFlight();
      wake();
      watchSpeed(gap);
    }
    if (trial && trial.scale.y < 1) {
      trial.scale.y = Math.min(1, trial.scale.y + (still ? 1 : 0.05));
      renderer.shadowMap.needsUpdate = true;
      wake();
    }
    controls.update();
    controls.target.set(
      THREE.MathUtils.clamp(controls.target.x, ground.x0 - 50, ground.x1 + 50),
      Math.max(0, controls.target.y),
      THREE.MathUtils.clamp(controls.target.z, ground.z0 - 50, ground.z1 + 50)
    );
    camera.position.y = Math.max(1.6, camera.position.y);
    if (framesDue <= 0) return;
    framesDue--;
    camera.getWorldDirection(direction);
    const azimuth = Math.abs(direction.y) > 0.995 ? 0 : Math.atan2(-direction.x, -direction.z);
    layWords(azimuth);
    renderer.render(scene, camera);
    let pin: { x: number; y: number } | null = null;
    if (chosen) {
      const tallHere = trial || (housesOn && chosen.data.status === "BOOKED");
      const p = vec(chosen.x, tallHere ? 11 : 3, chosen.z).project(camera);
      if (p.z < 1) pin = { x: ((p.x + 1) / 2) * canvas.clientWidth, y: ((1 - p.y) / 2) * canvas.clientHeight };
    }
    options.onFrame(pin, THREE.MathUtils.radToDeg(azimuth) + north);
  };

  const removeTrial = () => {
    if (!trial) return;
    scene.remove(trial);
    trial.geometry.dispose();
    (trial.material as THREE.Material).dispose();
    trial.dispose();
    trial = null;
    renderer.shadowMap.needsUpdate = true;
  };

  paintPlots();
  renderer.shadowMap.needsUpdate = true;
  const start = viewpoint("all")!;
  camera.position.copy(start[0]);
  controls.target.copy(start[1]);
  request = requestAnimationFrame(loop);

  return {
    hasGate: !!gate,
    hasPark: !!mainPark,
    intro() {
      if (still || !gate || !highway) return;
      const [position, target] = viewpoint("all")!;
      const x = (gate.x0 + gate.x1) / 2;
      camera.position.set(x - 70, 26, highway.z1 + 95);
      controls.target.set(x, 6, gate.z);
      fly(position, target, 6500, [vec(x - 8, 20, gate.z + 45), vec(x + 6, 48, gate.z - 40), vec(150, 120, 60).multiplyScalar(size)]);
    },
    view(name) {
      const v = viewpoint(name);
      if (v) fly(...v);
    },
    select(code) {
      removeTrial();
      chosen = (code && plots.get(code)) || null;
      drawFrame();
      paintPlots();
      if (chosen) flyToPlot(chosen);
      wake();
    },
    showHouses(on) {
      housesOn = on;
      homes.visible = on;
      renderer.shadowMap.needsUpdate = true;
      wake();
    },
    tryHouse(on) {
      removeTrial();
      if (on && chosen) {
        const one = new Boxes();
        addHouse(one, chosen, random);
        trial = one.mesh();
        trial.scale.y = 0.02;
        scene.add(trial);
        flyToPlot(chosen);
      }
      wake();
    },
    fromRoad() {
      if (!chosen) return;
      const f = frontOf(chosen);
      const out = chosen.depth / 2 + 8.6;
      const along = isTall() ? 27 : 12;
      const { x, z, depth } = chosen;
      fly(
        vec(x + f.x * out + f.z * along, 2.3, z + f.z * out - f.x * along),
        vec(x + f.x * depth * 0.22, isTall() ? -1.5 : 3.2, z + f.z * depth * 0.22)
      );
    },
    highlight(codes) {
      shown = codes;
      paintPlots();
      wake();
    },
    dispose() {
      cancelAnimationFrame(request);
      watcher.disconnect();
      canvas.removeEventListener("pointerdown", onDown);
      canvas.removeEventListener("pointerup", onUp);
      canvas.removeEventListener("wheel", stopFlight);
      controls.dispose();
      scene.traverse((o) => {
        if (!(o instanceof THREE.Mesh || o instanceof THREE.Points)) return;
        o.geometry.dispose();
        for (const m of [o.material].flat() as THREE.MeshBasicMaterial[]) {
          m.map?.dispose();
          m.dispose();
        }
        if (o instanceof THREE.InstancedMesh) o.dispose();
      });
      (scene.background as THREE.Texture).dispose();
      sun.shadow.map?.dispose();
      renderer.dispose();
    },
  };
};
