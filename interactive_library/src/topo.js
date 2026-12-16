/** Just enough TopoJSON: rings of every shape, and which shape holds a point. */
export const decode = (topo, name) => {
  const { scale: [sx, sy], translate: [tx, ty] } = topo.transform;
  const arcs = topo.arcs.map((arc) => { let x = 0, y = 0; return arc.map(([dx, dy]) => [(x += dx) * sx + tx, (y += dy) * sy + ty]); });
  const ring = (ids) => ids.flatMap((id, i) => {
    const line = id < 0 ? [...arcs[~id]].reverse() : arcs[id];
    return i ? line.slice(1) : line;
  });
  return topo.objects[name].geometries.filter((g) => g.type).map((g) => {
    const polygons = (g.type === 'Polygon' ? [g.arcs] : g.arcs).map((p) => p.map(ring));
    let box = [180, 90, -180, -90];
    polygons.forEach(([outer]) => outer.forEach(([x, y]) => { box = [Math.min(box[0], x), Math.min(box[1], y), Math.max(box[2], x), Math.max(box[3], y)]; }));
    return { ...g.properties, polygons, box, edges: new Set(g.arcs.flat(3).map((id) => (id < 0 ? ~id : id))) };
  });
};
const inside = (ring, x, y) => {
  let odd = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i], [xj, yj] = ring[j];
    if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) odd = !odd;
  }
  return odd;
};
export const shapeAt = (shapes, x, y) =>
  shapes.find(({ box, polygons }) => x >= box[0] && x <= box[2] && y >= box[1] && y <= box[3] &&
    polygons.some(([outer, ...holes]) => inside(outer, x, y) && !holes.some((h) => inside(h, x, y)))) ?? null;
