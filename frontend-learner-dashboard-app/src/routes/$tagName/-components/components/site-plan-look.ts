import { useTranslation } from "react-i18next";
import type { PlotStatus, SitePlanPlot } from "../../-services/site-plan-service";
import { parseRoads } from "../../-utils/site-plan";

/** Colours and wording shared by the map, the plot card and the comparison. */

export const PLOT_CLASS: Record<PlotStatus, string> = {
  AVAILABLE: "fill-success-100 stroke-success-600",
  HOLD: "fill-info-100 stroke-info-500",
  ON_REQUEST: "fill-warning-50 stroke-warning-500",
  BOOKED: "fill-neutral-200 stroke-neutral-400",
};
export const SWATCH_CLASS: Record<PlotStatus, string> = {
  AVAILABLE: "border-success-600 bg-success-100",
  HOLD: "border-info-500 bg-info-100",
  ON_REQUEST: "border-dashed border-warning-500 bg-warning-50",
  BOOKED: "border-neutral-400 bg-neutral-200",
};

const FEET_PER_METRE = 3.281;
const LAKH = 100_000;
const CRORE = 10_000_000;

export const usePlotText = () => {
  const { t } = useTranslation("coursePlayerB");
  const short = (value: number) => (Math.round(value * 100) / 100).toLocaleString("en-IN");
  return {
    status: (s: PlotStatus) => t(`sitePlan.status.${s}`),
    area: (p: SitePlanPlot) =>
      p.area_sqft ? t("sitePlan.sqft", { area: Math.round(p.area_sqft).toLocaleString("en-IN") }) : "",
    facing: (p: SitePlanPlot) =>
      parseRoads(p.roads)
        .map((r) => t(`sitePlan.dir.${r.dir}`))
        .join(t("sitePlan.joiner")),
    /** One width when every side has the same one. */
    roadWidth: (p: SitePlanPlot) =>
      [...new Set(parseRoads(p.roads).flatMap((r) => (r.metres ? [r.metres] : [])))]
        .map((m) => t("sitePlan.roadWidth", { metres: m, feet: Math.round(m * FEET_PER_METRE) }))
        .join(", "),
    isCorner: (p: SitePlanPlot) => parseRoads(p.roads).length > 1,
    money: (rupees: number) =>
      rupees >= CRORE
        ? t("sitePlan.crore", { value: short(rupees / CRORE) })
        : rupees >= LAKH
          ? t("sitePlan.lakh", { value: short(rupees / LAKH) })
          : `₹${rupees.toLocaleString("en-IN")}`,
  };
};
