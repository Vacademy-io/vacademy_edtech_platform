import React, { useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { MagnifyingGlassMinus, MagnifyingGlassPlus, Phone, WhatsappLogo, X } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import {
  getSitePlan,
  type PlotStatus,
  type SitePlan,
  type SitePlanPlot,
} from "../../-services/site-plan-service";
import {
  PLOT_STATUSES,
  SIZE_RANGES,
  countByStatus,
  matchesFilter,
  telHref,
  whatsappHref,
  type SizeRangeId,
} from "../../-utils/site-plan";

/**
 * Plot layout: a colony's plan as a map a buyer can tap.
 *
 * The drawing and each plot's status are rows staff change in Manage Pages →
 * Plot layouts, read live here, so marking a plot booked never means
 * republishing the site. Status is shown by colour AND by a cross (booked) or
 * a dashed edge (not confirmed), so it does not depend on colour alone. The
 * available plots are also listed as text under the map.
 */

export interface SitePlanComponentProps {
  headerText?: string;
  subheading?: string;
  planId?: string;
  phone?: string;
  whatsapp?: string;
  /** Sent with the WhatsApp button; {plot}, {size} and {area} are filled in. */
  whatsappMessage?: string;
  showAvailableList?: boolean;
  /** Small print under the map. */
  note?: string;
  isPreviewMode?: boolean;
}

const PLOT_CLASS: Record<PlotStatus, string> = {
  AVAILABLE: "fill-success-100 stroke-success-600",
  ON_REQUEST: "fill-warning-50 stroke-warning-500",
  BOOKED: "fill-neutral-200 stroke-neutral-400",
};
const SWATCH_CLASS: Record<PlotStatus, string> = {
  AVAILABLE: "border-success-600 bg-success-100",
  ON_REQUEST: "border-dashed border-warning-500 bg-warning-50",
  BOOKED: "border-neutral-400 bg-neutral-200",
};
const SHAPE_CLASS: Record<string, string> = {
  ground: "fill-neutral-50 stroke-neutral-300",
  park: "fill-success-200",
  road: "fill-neutral-200",
};

const ZOOMS = [1, 1.5, 2.2];
/** Narrower than this the plot numbers cannot be read, so a phone scrolls sideways instead. */
const MIN_MAP_WIDTH = 660;

/** The corners of a path made of straight lines, as the server guarantees. */
const boundsOf = (d: string) => {
  const n = (d.match(/-?\d+(\.\d+)?/g) || []).map(Number);
  const xs = n.filter((_, i) => i % 2 === 0);
  const ys = n.filter((_, i) => i % 2 === 1);
  return { x0: Math.min(...xs), y0: Math.min(...ys), x1: Math.max(...xs), y1: Math.max(...ys) };
};

export const SitePlanComponent: React.FC<SitePlanComponentProps> = ({
  headerText,
  subheading,
  planId,
  phone,
  whatsapp,
  whatsappMessage,
  showAvailableList = true,
  note,
  isPreviewMode = false,
}) => {
  const { t } = useTranslation("coursePlayerB");
  const [plan, setPlan] = useState<SitePlan | null>(null);
  const [failed, setFailed] = useState(false);
  const [status, setStatus] = useState<PlotStatus | null>(null);
  const [size, setSize] = useState<SizeRangeId | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [zoom, setZoom] = useState(0);
  const mapRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!planId) return;
    let live = true;
    setFailed(false);
    getSitePlan(planId)
      .then((p) => live && setPlan(p))
      .catch(() => live && setFailed(true));
    return () => {
      live = false;
    };
  }, [planId]);

  const plots = useMemo(() => new Map((plan?.units || []).map((u) => [u.code, u])), [plan]);
  const counts = useMemo(() => countByStatus(plan?.units || []), [plan]);
  const available = useMemo(
    () => (plan?.units || []).filter((u) => u.status === "AVAILABLE" && matchesFilter(u, null, size)),
    [plan, size]
  );

  if (!planId) {
    return isPreviewMode ? (
      <p className="p-8 text-center text-sm text-catalogue-text-muted">{t("sitePlan.chooseLayout")}</p>
    ) : null;
  }

  const statusLabel = (s: PlotStatus) => t(`sitePlan.status.${s}`);
  const area = (p: SitePlanPlot) =>
    p.area_sqft ? t("sitePlan.sqft", { area: Math.round(p.area_sqft).toLocaleString("en-IN") }) : "";
  const describe = (p: SitePlanPlot) =>
    [t("sitePlan.plot", { code: p.code }), p.dimensions, area(p), statusLabel(p.status)].filter(Boolean).join(", ");
  const current = selected ? plots.get(selected) : undefined;
  const message = whatsappMessage || t("sitePlan.whatsappMessage");

  const chip = (active: boolean) =>
    cn(
      "inline-flex min-h-11 items-center gap-2 rounded-full border px-4 text-sm font-medium transition-colors",
      active
        ? "border-primary-500 bg-primary-500 text-white"
        : "border-catalogue-border bg-catalogue-bg-elevated text-catalogue-text-primary hover:border-primary-300"
    );

  const contactButtons = (p: SitePlanPlot) => (
    <div className="flex flex-wrap gap-2">
      {whatsappHref(whatsapp || phone, message, p) && (
        <a
          href={whatsappHref(whatsapp || phone, message, p)}
          target="_blank"
          rel="noopener noreferrer"
          className="inline-flex min-h-11 flex-1 items-center justify-center gap-2 whitespace-nowrap rounded-lg bg-success-600 px-4 text-sm font-semibold text-white"
        >
          <WhatsappLogo className="size-5" weight="fill" /> {t("sitePlan.askOnWhatsapp")}
        </a>
      )}
      {telHref(phone) && (
        <a
          href={telHref(phone)}
          className="inline-flex min-h-11 flex-1 items-center justify-center gap-2 whitespace-nowrap rounded-lg border border-primary-500 px-4 text-sm font-semibold text-primary-500"
        >
          <Phone className="size-5" weight="fill" /> {t("sitePlan.call")}
        </a>
      )}
    </div>
  );

  return (
    <section className="mx-auto w-full max-w-7xl px-4 py-10 sm:px-6 lg:px-8" data-site-plan>
      {(headerText || subheading) && (
        <div className="mb-6 max-w-3xl">
          {headerText && (
            <h2 className="text-2xl font-bold text-catalogue-text-primary sm:text-3xl">{headerText}</h2>
          )}
          {subheading && <p className="mt-2 text-base text-catalogue-text-secondary">{subheading}</p>}
        </div>
      )}

      {failed && (
        <div className="rounded-xl border border-catalogue-border p-6 text-center">
          <p className="text-sm text-catalogue-text-secondary">{t("sitePlan.loadFailed")}</p>
          {telHref(phone) && (
            <a href={telHref(phone)} className="mt-3 inline-block text-lg font-semibold text-primary-500">
              {phone}
            </a>
          )}
        </div>
      )}
      {!plan && !failed && (
        <div className="h-96 animate-pulse rounded-xl bg-neutral-100" aria-label={t("sitePlan.loading")} role="status" />
      )}

      {plan && (
        <>
          <div className="mb-3 flex flex-wrap gap-2" role="group" aria-label={t("sitePlan.filterStatus")}>
            {PLOT_STATUSES.filter((s) => counts[s] > 0).map((s) => (
              <button
                key={s}
                type="button"
                aria-pressed={status === s}
                onClick={() => setStatus(status === s ? null : s)}
                className={chip(status === s)}
              >
                <span className={cn("size-4 rounded border-2", SWATCH_CLASS[s])} aria-hidden />
                {statusLabel(s)} <span className="tabular-nums">{counts[s]}</span>
              </button>
            ))}
          </div>
          <div className="mb-4 flex flex-wrap gap-2" role="group" aria-label={t("sitePlan.filterSize")}>
            {SIZE_RANGES.map((r) => (
              <button
                key={r.id}
                type="button"
                aria-pressed={size === r.id}
                onClick={() => setSize(size === r.id ? null : r.id)}
                className={chip(size === r.id)}
              >
                {t(`sitePlan.size.${r.id}`)}
              </button>
            ))}
          </div>

          <div ref={mapRef} className="scroll-mt-24 lg:grid lg:grid-cols-3 lg:gap-6">
            <div className="relative lg:col-span-2">
              <div className="absolute right-2 top-2 z-10 flex flex-col gap-1">
                <button
                  type="button"
                  aria-label={t("sitePlan.zoomIn")}
                  disabled={zoom === ZOOMS.length - 1}
                  onClick={() => setZoom(zoom + 1)}
                  className="flex size-11 items-center justify-center rounded-lg border border-catalogue-border bg-catalogue-bg-elevated text-catalogue-text-primary shadow-sm disabled:opacity-40"
                >
                  <MagnifyingGlassPlus className="size-5" />
                </button>
                <button
                  type="button"
                  aria-label={t("sitePlan.zoomOut")}
                  disabled={zoom === 0}
                  onClick={() => setZoom(zoom - 1)}
                  className="flex size-11 items-center justify-center rounded-lg border border-catalogue-border bg-catalogue-bg-elevated text-catalogue-text-primary shadow-sm disabled:opacity-40"
                >
                  <MagnifyingGlassMinus className="size-5" />
                </button>
              </div>
              <div className="overflow-x-auto rounded-xl border border-catalogue-border bg-white">{/* design-lint-ignore: the plan is drawn on paper white in every theme */}
                <svg
                  viewBox={`0 0 ${plan.drawing.width} ${plan.drawing.height}`}
                  // Size follows the zoom step, so it cannot be a class.
                  style={{ width: `${(ZOOMS[zoom] ?? 1) * 100}%`, minWidth: MIN_MAP_WIDTH * (ZOOMS[zoom] ?? 1) }}
                  className="block h-auto select-none"
                  role="group"
                  aria-label={plan.name}
                >
                  {(plan.drawing.shapes || []).map((s, i) => (
                    <path key={i} d={s.d} className={SHAPE_CLASS[s.kind] || SHAPE_CLASS.ground} />
                  ))}
                  {(plan.drawing.labels || []).map((l, i) => (
                    <text
                      key={i}
                      transform={`translate(${l.x} ${l.y}) rotate(${l.angle || 0})`}
                      textAnchor="middle"
                      dominantBaseline="central"
                      fontSize={l.kind === "park" ? 20 : 14}
                      className={l.kind === "park" ? "fill-success-700 font-semibold" : "fill-neutral-600"}
                    >
                      {l.text}
                    </text>
                  ))}
                  {plan.drawing.units.map((u) => {
                    const p = plots.get(u.code);
                    if (!p) return null;
                    const b = boundsOf(u.d);
                    const on = matchesFilter(p, status, size);
                    return (
                      <g
                        key={u.code}
                        role="button"
                        tabIndex={on ? 0 : -1}
                        aria-label={describe(p)}
                        aria-pressed={selected === u.code}
                        onClick={() => setSelected(u.code)}
                        onKeyDown={(e) => {
                          if (e.key !== "Enter" && e.key !== " ") return;
                          e.preventDefault();
                          setSelected(u.code);
                        }}
                        className={cn(
                          "cursor-pointer outline-none transition-opacity focus-visible:[&>path]:stroke-primary-500",
                          !on && "opacity-20"
                        )}
                      >
                        <path
                          d={u.d}
                          strokeWidth={selected === u.code ? 4 : 1.2}
                          strokeDasharray={p.status === "ON_REQUEST" && selected !== u.code ? "4 3" : undefined}
                          className={cn(PLOT_CLASS[p.status], selected === u.code && "stroke-primary-500")}
                        />
                        {p.status === "BOOKED" && (
                          <path
                            d={`M${b.x0 + 3} ${b.y0 + 3}L${b.x1 - 3} ${b.y1 - 3}M${b.x1 - 3} ${b.y0 + 3}L${b.x0 + 3} ${b.y1 - 3}`}
                            strokeWidth={0.8}
                            className="stroke-neutral-400"
                          />
                        )}
                        <text
                          x={u.x}
                          y={u.y}
                          textAnchor="middle"
                          dominantBaseline="central"
                          fontSize={Math.min(14, (b.y1 - b.y0) * 0.68)}
                          strokeWidth={3}
                          paintOrder="stroke"
                          className={
                            p.status === "BOOKED"
                              ? "fill-neutral-600 stroke-neutral-200"
                              : "fill-neutral-900 stroke-transparent font-semibold"
                          }
                        >
                          {u.code}
                        </text>
                      </g>
                    );
                  })}
                </svg>
              </div>
              {note && <p className="mt-3 text-sm text-catalogue-text-muted">{note}</p>}
            </div>

            <div className={cn("lg:block", current ? "sticky bottom-3 z-20 mt-3 lg:static lg:mt-0" : "hidden")}>
              <div
                className="rounded-xl border border-catalogue-border bg-catalogue-bg-elevated p-5 shadow-lg lg:sticky lg:top-24 lg:shadow-none"
                aria-live="polite"
              >
                {current ? (
                  <>
                    <div className="flex items-start justify-between gap-3">
                      <div>
                        <p className="text-xl font-bold text-catalogue-text-primary">
                          {t("sitePlan.plot", { code: current.code })}
                        </p>
                        <p className="mt-1 text-base text-catalogue-text-secondary">
                          {[current.dimensions, area(current)].filter(Boolean).join(" · ")}
                        </p>
                      </div>
                      <button
                        type="button"
                        aria-label={t("sitePlan.close")}
                        onClick={() => setSelected(null)}
                        className="-mr-2 -mt-2 flex size-11 shrink-0 items-center justify-center text-catalogue-text-muted"
                      >
                        <X className="size-5" />
                      </button>
                    </div>
                    <p className="my-4 flex items-center gap-2 text-base font-semibold text-catalogue-text-primary">
                      <span className={cn("size-4 rounded border-2", SWATCH_CLASS[current.status])} aria-hidden />
                      {statusLabel(current.status)}
                    </p>
                    {current.status === "BOOKED" ? (
                      <p className="text-sm text-catalogue-text-secondary">{t("sitePlan.bookedHint")}</p>
                    ) : (
                      contactButtons(current)
                    )}
                  </>
                ) : (
                  <p className="text-base text-catalogue-text-secondary">{t("sitePlan.tapHint")}</p>
                )}
              </div>
            </div>
          </div>

          {showAvailableList && (
            <div className="mt-8">
              <h3 className="text-xl font-bold text-catalogue-text-primary">
                {t("sitePlan.availableList", { total: available.length })}
              </h3>
              {available.length === 0 ? (
                <p className="mt-3 text-base text-catalogue-text-secondary">{t("sitePlan.noneAvailable")}</p>
              ) : (
                <ul className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-6">
                  {available.map((p) => (
                    <li key={p.code}>
                      <button
                        type="button"
                        onClick={() => {
                          setSelected(p.code);
                          // The plot and its contact card are up at the map.
                          mapRef.current?.scrollIntoView?.({ behavior: "smooth", block: "start" });
                        }}
                        aria-pressed={selected === p.code}
                        className={cn(
                          "w-full rounded-lg border px-3 py-2 text-left",
                          selected === p.code
                            ? "border-primary-500 bg-catalogue-bg-elevated ring-1 ring-primary-500"
                            : "border-catalogue-border bg-catalogue-bg-elevated"
                        )}
                      >
                        <span className="block font-semibold text-catalogue-text-primary">{p.code}</span>
                        <span className="block text-sm text-catalogue-text-secondary">{p.dimensions}</span>
                        <span className="block text-sm text-catalogue-text-secondary">{area(p)}</span>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
        </>
      )}
    </section>
  );
};
