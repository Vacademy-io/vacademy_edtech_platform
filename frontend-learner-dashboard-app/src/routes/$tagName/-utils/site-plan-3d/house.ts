import { PAINT } from "./paint";
import { Boxes } from "./solids";

export interface HouseSpot {
  code: string;
  x: number;
  z: number;
  /** Direction the front looks in, radians around the vertical; 0 is down on the drawing. */
  turn: number;
  /** Metres along the road, and away from it. */
  frontage: number;
  depth: number;
}

const ACCENTS = [PAINT.brick, PAINT.brick, PAINT.terracotta, PAINT.umber];
const WALLS = [PAINT.plaster, PAINT.plaster, PAINT.plasterWarm];
const TAN = PAINT.band;
const GLASS = PAINT.window;
const PLANTS = PAINT.planter;
const ROOF = PAINT.roofTile;

/**
 * A two-storey sample house that fills its plot: porch and gate on one side,
 * tan bands, a brick-red tower, planters and a sloping stair roof.
 */
export const addHouse = (boxes: Boxes, spot: HouseSpot, random: () => number, mirrored = false) => {
  const w = Math.min(spot.frontage - 0.5, 13);
  const d = Math.min(spot.depth - 3.4, 13.5);
  const front = spot.depth / 2 - 2.9;
  const mid = front - d / 2;
  const back = mid - d / 2;
  const yard = spot.depth / 2 - 0.25;
  const cos = Math.cos(spot.turn);
  const sin = Math.sin(spot.turn);
  const flip = mirrored ? -1 : 1;
  const accent = ACCENTS[Math.floor(random() * ACCENTS.length)]!;
  const wall = WALLS[Math.floor(random() * WALLS.length)]!;
  // x along the road, z towards it
  const b = (x: number, y: number, z: number, sx: number, sy: number, sz: number, tint: string, lean = 0) =>
    boxes.add(
      [spot.x + x * flip * cos + z * sin, y, spot.z - x * flip * sin + z * cos],
      [sx, sy, sz],
      tint,
      spot.turn,
      lean * flip,
      spot.code
    );

  // ground floor, open porch on one side
  b(0, 0.3, mid + 0.6, w, 0.3, d + 1.2, PAINT.plinth);
  b(w * 0.25, 1.9, mid, w * 0.5, 3, d, wall);
  b(-w * 0.25, 1.9, mid - 1.6, w * 0.5, 3, d - 3.2, wall);
  b(-w * 0.48, 1.9, front - 0.2, 0.35, 3, 0.35, TAN);
  b(w * 0.3, 2, front + 0.03, w * 0.2, 1.3, 0.1, GLASS);
  b(-w * 0.12, 1.6, front - 3.15, w * 0.13, 2.2, 0.1, PAINT.door);
  b(0, 3.5, mid + 0.35, w, 0.34, d + 0.7, TAN);
  // first floor
  b(-w * 0.2, 5, mid - 0.5, w * 0.6, 2.8, d - 1, wall);
  b(w * 0.32, 5, mid - 1.1, w * 0.36, 2.8, d - 2.2, wall);
  b(w * 0.13, 5.3, front - 0.1, w * 0.15, 4, 1.1, accent);
  b(-w * 0.42, 5, front - 0.95, w * 0.04, 2.4, 0.12, accent);
  b(-w * 0.22, 5.1, front - 0.98, w * 0.3, 1.5, 0.1, GLASS);
  b(w * 0.34, 5, front - 2.18, w * 0.2, 1.7, 0.1, GLASS);
  b(-w * 0.22, 3.95, front + 0.2, w * 0.34, 0.45, 0.5, PLANTS);
  b(w * 0.35, 3.95, front + 0.2, w * 0.26, 0.45, 0.5, PLANTS);
  // roof, parapet, stair room, water tank
  b(0, 6.55, mid + 0.1, w, 0.3, d + 0.2, TAN);
  b(0, 6.72, mid, w - 0.3, 0.08, d - 0.3, PAINT.roofFloor);
  b(0, 6.95, front + 0.1, w, 0.5, 0.14, wall);
  b(0, 6.95, back, w, 0.5, 0.14, wall);
  for (const side of [-1, 1]) b(side * (w / 2 - 0.07), 6.95, mid, 0.14, 0.5, d, wall);
  b(w * 0.16, 7.7, mid - d * 0.2, w * 0.42, 2, d * 0.32, wall);
  b(w * 0.05, 8.95, mid - d * 0.2, w * 0.27, 0.16, d * 0.38, ROOF, 0.3);
  b(w * 0.28, 8.95, mid - d * 0.2, w * 0.27, 0.16, d * 0.38, ROOF, -0.3);
  b(-w * 0.28, 7.6, mid + d * 0.12, 0.9, 0.9, 0.9, PAINT.tank);
  // back
  for (const side of [-1, 1]) for (const y of [2.1, 5.1]) b(side * w * 0.24, y, back - 0.02, w * 0.17, 1.3, 0.1, GLASS);
  b(0, 3.5, back - 0.02, w, 0.34, 0.14, TAN);
  // front wall and gate
  b(w * 0.27, 0.9, yard, w * 0.46, 1.4, 0.2, wall);
  b(w * 0.27, 1.65, yard, w * 0.48, 0.14, 0.3, TAN);
  b(-w * 0.22, 0.85, yard, w * 0.48, 1.25, 0.1, PAINT.houseGate);
  b(-w * 0.22, 0.85, yard + 0.03, w * 0.48, 0.12, 0.12, GLASS);
  b(-w * 0.47, 0.95, yard, 0.3, 1.6, 0.3, TAN);
  b(w * 0.5, 0.95, yard, 0.3, 1.6, 0.3, TAN);
};
