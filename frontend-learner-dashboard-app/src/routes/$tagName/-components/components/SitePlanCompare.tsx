import React from "react";
import { useTranslation } from "react-i18next";
import { X } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import type { SitePlanPlot } from "../../-services/site-plan-service";
import { plotPrice, toDecimal, toGaj } from "../../-utils/site-plan";
import { SWATCH_CLASS, usePlotText } from "./site-plan-look";

interface SitePlanCompareProps {
  plots: SitePlanPlot[];
  onRemove: (code: string) => void;
  onSee: (code: string) => void;
  onClear: () => void;
}

/** Up to three plots side by side. */
export const SitePlanCompare: React.FC<SitePlanCompareProps> = ({ plots, onRemove, onSee, onClear }) => {
  const { t } = useTranslation("coursePlayerB");
  const text = usePlotText();
  const rows: Array<[string, (p: SitePlanPlot) => React.ReactNode]> = [
    [
      t("sitePlan.statusLabel"),
      (p) => (
        <span className="inline-flex items-center gap-2">
          <span className={cn("size-3 shrink-0 rounded-sm border-2", SWATCH_CLASS[p.status])} aria-hidden />
          {text.status(p.status)}
        </span>
      ),
    ],
    [t("sitePlan.sizeLabel"), (p) => p.dimensions],
    [t("sitePlan.area"), text.area],
    [t("sitePlan.gaj"), (p) => (p.area_sqft ? toGaj(p.area_sqft).toLocaleString("en-IN") : "")],
    [t("sitePlan.decimal"), (p) => (p.area_sqft ? toDecimal(p.area_sqft) : "")],
    [t("sitePlan.facing"), text.facing],
    [t("sitePlan.road"), text.roadWidth],
    [t("sitePlan.corner"), (p) => (p.roads ? t(text.isCorner(p) ? "sitePlan.yes" : "sitePlan.no") : "")],
  ];
  if (plots.some((p) => plotPrice(p))) {
    rows.push([
      t("sitePlan.price"),
      (p) => {
        const price = plotPrice(p);
        return price ? text.money(price) : t("sitePlan.callForPrice");
      },
    ]);
  }
  return (
    <div>
      <div className="flex items-center justify-between gap-3">
        <h3 className="text-xl font-bold text-catalogue-text-primary">{t("sitePlan.compareTitle")}</h3>
        <button type="button" onClick={onClear} className="min-h-11 text-sm font-medium text-primary-500">
          {t("sitePlan.compareClear")}
        </button>
      </div>
      <div className="mt-2 overflow-x-auto rounded-xl border border-catalogue-border bg-catalogue-bg-elevated">
        <table className="w-full text-left text-sm text-catalogue-text-primary">
          <thead>
            <tr className="border-b border-catalogue-border">
              <td className="p-3" />
              {plots.map((p) => (
                <th key={p.code} scope="col" className="p-3 align-top">
                  <span className="flex items-center justify-between gap-1">
                    <span className="whitespace-nowrap text-lg font-bold">{p.code}</span>
                    <button
                      type="button"
                      aria-label={t("sitePlan.removePlot", { code: p.code })}
                      onClick={() => onRemove(p.code)}
                      className="-mr-2 flex size-11 shrink-0 items-center justify-center text-catalogue-text-muted"
                    >
                      <X className="size-4" />
                    </button>
                  </span>
                  <button type="button" onClick={() => onSee(p.code)} className="text-left font-medium text-primary-500">
                    {t("sitePlan.seePlot")}
                  </button>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map(([label, value]) => (
              <tr key={label} className="border-b border-catalogue-border last:border-0">
                <th scope="row" className="p-3 align-top font-normal text-catalogue-text-muted">
                  {label}
                </th>
                {plots.map((p) => (
                  <td key={p.code} className="p-3 align-top font-semibold">
                    {value(p) || "–"}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {plots.length === 1 && (
        <p className="mt-2 text-sm text-catalogue-text-secondary">{t("sitePlan.compareOne")}</p>
      )}
    </div>
  );
};
