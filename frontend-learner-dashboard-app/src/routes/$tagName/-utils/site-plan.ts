import type { PlotStatus, SitePlanPlot } from "../-services/site-plan-service";

/** Pure helpers of the `sitePlan` section. */

export const PLOT_STATUSES: PlotStatus[] = ["AVAILABLE", "ON_REQUEST", "BOOKED"];

/** Plot sizes a buyer picks between, in square feet; max is not included. */
export const SIZE_RANGES = [
  { id: "small", min: 0, max: 1000 },
  { id: "medium", min: 1000, max: 1500 },
  { id: "large", min: 1500, max: Infinity },
] as const;
export type SizeRangeId = (typeof SIZE_RANGES)[number]["id"];

export const countByStatus = (plots: SitePlanPlot[]): Record<PlotStatus, number> => {
  const counts: Record<PlotStatus, number> = { AVAILABLE: 0, ON_REQUEST: 0, BOOKED: 0 };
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
