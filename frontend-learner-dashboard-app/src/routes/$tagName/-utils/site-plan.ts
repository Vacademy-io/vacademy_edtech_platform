import type { PlotStatus, SitePlan, SitePlanPlot } from "../-services/site-plan-service";

/** Pure helpers of the `sitePlan` section. */

export const PLOT_STATUSES: PlotStatus[] = ["AVAILABLE", "HOLD", "ON_REQUEST", "BOOKED"];

/** Plot sizes a buyer picks between, in square feet; max is not included. */
export const SIZE_RANGES = [
  { id: "small", min: 0, max: 1000 },
  { id: "medium", min: 1000, max: 1500 },
  { id: "large", min: 1500, max: Infinity },
] as const;
export type SizeRangeId = (typeof SIZE_RANGES)[number]["id"];

export const countByStatus = (plots: SitePlanPlot[]): Record<PlotStatus, number> => {
  const counts: Record<PlotStatus, number> = { AVAILABLE: 0, HOLD: 0, ON_REQUEST: 0, BOOKED: 0 };
  plots.forEach((p) => {
    if (p.status in counts) counts[p.status] += 1;
  });
  return counts;
};

export const matchesFilter = (
  plot: SitePlanPlot,
  status: PlotStatus | null,
  size: SizeRangeId | null
): boolean => {
  if (status && plot.status !== status) return false;
  if (!size) return true;
  const range = SIZE_RANGES.find((r) => r.id === size);
  const area = Number(plot.area_sqft) || 0;
  return !!range && area >= range.min && area < range.max;
};

const digits = (value: unknown) => String(value ?? "").replace(/\D/g, "");

/** A ten-digit Indian number gets its country code; anything else is used as typed. */
export const dialNumber = (value: unknown): string => {
  const d = digits(value);
  return d.length === 10 ? `91${d}` : d;
};

export const telHref = (value: unknown): string => (dialNumber(value) ? `tel:+${dialNumber(value)}` : "");

/** {plot}, {size} and {area} in the message are filled from the plot. */
export const whatsappHref = (value: unknown, message: string, plot: SitePlanPlot): string => {
  const number = dialNumber(value);
  if (!number) return "";
  const text = message
    .replace(/\{plot\}/g, plot.code)
    .replace(/\{size\}/g, plot.dimensions || "")
    .replace(/\{area\}/g, plot.area_sqft ? String(Math.round(plot.area_sqft)) : "");
  return `https://wa.me/${number}?text=${encodeURIComponent(text)}`;
};

/** How many plots a visitor can put side by side. */
export const MAX_COMPARE = 3;

const SQFT_PER_GAJ = 9;
const SQFT_PER_DECIMAL = 435.6;
export const toGaj = (sqft: number) => Math.round((sqft / SQFT_PER_GAJ) * 10) / 10;
export const toDecimal = (sqft: number) => Math.round((sqft / SQFT_PER_DECIMAL) * 100) / 100;

const DIRECTIONS = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"] as const;
export interface PlotRoad {
  dir: (typeof DIRECTIONS)[number];
  metres?: number;
}

/** "W:9,S:12" → the sides on a road, front first. Two sides make a corner plot. */
export const parseRoads = (roads: string | null | undefined): PlotRoad[] =>
  (roads || "").split(",").flatMap((part) => {
    const [name, width] = part.trim().split(":");
    const dir = DIRECTIONS.find((d) => d === name);
    return dir ? [{ dir, metres: Number(width) || undefined }] : [];
  });

/** Whole-plot price in rupees, or null when staff have not set a rate. */
export const plotPrice = (plot: SitePlanPlot): number | null => {
  const price = (Number(plot.rate_per_sqft) || 0) * (Number(plot.area_sqft) || 0);
  return price > 0 ? Math.round(price) : null;
};

type Point = [number, number];
const dist = (a: Point, b: Point) => Math.hypot(a[0] - b[0], a[1] - b[1]);

/** Corners of a straight-line outline, without repeats or points lying along a side. */
export const cornersOf = (d: string): Point[] => {
  const n = (d.match(/-?\d+(\.\d+)?/g) || []).map(Number);
  const all: Point[] = [];
  for (let i = 0; i + 1 < n.length; i += 2) {
    const p: Point = [n[i]!, n[i + 1]!];
    if (!all.length || dist(p, all[all.length - 1]!) > 0.8) all.push(p);
  }
  if (all.length > 1 && dist(all[0]!, all[all.length - 1]!) <= 0.8) all.pop();
  return all.filter((b, i) => {
    const a = all[(i + all.length - 1) % all.length]!;
    const c = all[(i + 1) % all.length]!;
    const turn = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]);
    return Math.abs(turn) > 0.035 * dist(a, b) * dist(b, c);
  });
};

const outlineArea = (p: Point[]) =>
  Math.abs(p.reduce((sum, a, i) => sum + a[0] * p[(i + 1) % p.length]![1] - p[(i + 1) % p.length]![0] * a[1], 0)) / 2;

/**
 * Side lengths in feet of a plot that is not a rectangle, measured on the
 * drawing. Empty for a rectangle (its printed size says it all) and for a plot
 * whose drawn area does not agree with its printed one.
 */
export const irregularSides = (plan: SitePlan, code: string): number[] => {
  const areas = new Map(plan.units.map((u) => [u.code, Number(u.area_sqft) || 0]));
  const scaleOf = (d: string, unitCode: string) =>
    Math.sqrt((areas.get(unitCode) || 0) / (outlineArea(cornersOf(d)) || Infinity));
  const shape = plan.drawing.units.find((u) => u.code === code);
  if (!shape) return [];
  const scales = plan.drawing.units.map((u) => scaleOf(u.d, u.code)).filter((s) => s > 0).sort((a, b) => a - b);
  const scale = scales[Math.floor(scales.length / 2)];
  if (!scale || Math.abs(scaleOf(shape.d, code) / scale - 1) > 0.02) return [];
  const p = cornersOf(shape.d);
  const sides = p.map((a, i) => dist(a, p[(i + 1) % p.length]!));
  const same = (a: number, b: number) => Math.abs(a / b - 1) <= 0.03;
  if (sides.length === 4 && same(sides[0]!, sides[2]!) && same(sides[1]!, sides[3]!)) return [];
  return sides.map((s) => Math.round(s * scale)).filter((s) => s > 0);
};

/** Only a real web address is linked to. */
export const safeLink = (value: unknown): string => {
  const url = String(value ?? "").trim();
  return /^https:\/\//i.test(url) ? url : "";
};

/** "b12", "B 12" and "B-12" all name plot B-12. */
const plotKey = (value: string) => value.toUpperCase().replace(/[^\p{L}\p{N}]/gu, "");

/** The plot a shared link (?plot=B-12) points at. */
export const plotFromSearch = (search: string, plots: SitePlanPlot[]): string | null => {
  const asked = plotKey(new URLSearchParams(search).get("plot") || "");
  return (asked && plots.find((p) => plotKey(p.code) === asked)?.code) || null;
};

/** A link with ?view=3d opens straight into the 3D view. */
export const asksFor3d = (search: string): boolean =>
  (new URLSearchParams(search).get("view") || "").toLowerCase() === "3d";

/** This page's address with the plot in it, without anything else from the query. */
export const plotLink = (location: { origin: string; pathname: string }, code: string, in3d = false): string =>
  `${location.origin}${location.pathname}?plot=${encodeURIComponent(code)}${in3d ? "&view=3d" : ""}`;
