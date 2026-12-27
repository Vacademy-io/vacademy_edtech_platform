import React, { useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Cube, MagnifyingGlassMinus, MagnifyingGlassPlus } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import {
  getSitePlan,
  type PlotStatus,
  type SitePlan,
  type SitePlanPlot,
} from "../../-services/site-plan-service";
import {
  MAX_COMPARE,
  PLOT_STATUSES,
  SIZE_RANGES,
  asksFor3d,
  countByStatus,
  matchesFilter,
  plotFromSearch,
  telHref,
  type SizeRangeId,
} from "../../-utils/site-plan";
import { SitePlan3D } from "./SitePlan3D";
import { SitePlanCompare } from "./SitePlanCompare";
import { SitePlanPlotCard } from "./SitePlanPlotCard";
import { PLOT_CLASS, SWATCH_CLASS, usePlotText } from "./site-plan-look";

/**
 * Plot layout: a colony's plan as a map a buyer can tap.
 *
 * The drawing and each plot's status are rows staff change in Manage Pages →
 * Plot layouts, read live here, so marking a plot booked never means
 * republishing the site. Status is shown by colour AND by a cross (booked), a
 * single stroke (on hold) or a dashed edge (not confirmed), so it does not depend on colour alone. The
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
  /** Lead list whose form "Request a call back" opens, with the plot filled in. */
  audienceId?: string;
  /** Google Maps link to the site. */
  directionsUrl?: string;
  /** Offers the layout as a 3D colony (see SitePlan3D). */
  show3d?: boolean;
  /** 3D: name on the entrance gate. */
  gateSign3d?: string;
  /** 3D: the park nearest the gate has a stage, a fountain and a play area. */
  parkAmenities3d?: boolean;
  /** 3D: opens with sample houses on the booked plots; false = plots only. */
  houses3d?: boolean;
  /** False where no institute is known, so a form could not be sent. */
  canEnquire?: boolean;
  isPreviewMode?: boolean;
}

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
  audienceId,
  directionsUrl,
  show3d = false,
  gateSign3d,
  parkAmenities3d = false,
  houses3d = true,
  canEnquire = true,
  isPreviewMode = false,
}) => {
  const { t } = useTranslation("coursePlayerB");
  const [plan, setPlan] = useState<SitePlan | null>(null);
  const [failed, setFailed] = useState(false);
  const [status, setStatus] = useState<PlotStatus | null>(null);
  const [size, setSize] = useState<SizeRangeId | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [zoom, setZoom] = useState(0);
  const [compared, setCompared] = useState<string[]>([]);
  /** The site's theme root while the 3D view is open. */
  const [in3d, setIn3d] = useState<HTMLElement | null>(null);
  const compareRef = useRef<HTMLDivElement>(null);
  const text = usePlotText();
  const mapRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!planId) return;
    let live = true;
    setFailed(false);
    getSitePlan(planId)
      .then((p) => {
        if (!live) return;
        setPlan(p);
        // A shared link (?plot=B-12) opens on its plot.
        const asked = plotFromSearch(window.location.search, p.units);
        if (!asked) return;
        setSelected(asked);
        requestAnimationFrame(() => mapRef.current?.scrollIntoView?.({ block: "start" }));
      })
      .catch(() => live && setFailed(true));
    return () => {
      live = false;
    };
  }, [planId]);

  const open3d = () =>
    // Into the site's theme root, so its colours and font apply.
    setIn3d(mapRef.current?.closest<HTMLElement>("[data-catalogue-theme]") ?? document.body);
  useEffect(() => {
    if (plan && show3d && asksFor3d(window.location.search)) open3d();
  }, [plan, show3d]);

  const plots = useMemo(() => new Map((plan?.units || []).map((u) => [u.code, u])), [plan]);
  const counts = useMemo(() => countByStatus(plan?.units || []), [plan]);
  const available = useMemo(
    () => (plan?.units || []).filter((u) => u.status === "AVAILABLE" && matchesFilter(u, null, size)),
    [plan, size]
  );
  const matching = useMemo(
    () =>
      plan && (status || size)
        ? new Set(plan.units.filter((u) => matchesFilter(u, status, size)).map((u) => u.code))
        : null,
    [plan, status, size]
  );

  if (!planId) {
    return isPreviewMode ? (
      <p className="p-8 text-center text-sm text-catalogue-text-muted">{t("sitePlan.chooseLayout")}</p>
    ) : null;
  }

  const describe = (p: SitePlanPlot) =>
    [t("sitePlan.plot", { code: p.code }), p.dimensions, text.area(p), text.status(p.status)].filter(Boolean).join(", ");
  const current = selected ? plots.get(selected) : undefined;
  const comparedPlots = compared.flatMap((code) => plots.get(code) || []);

  const toggleCompare = (code: string) =>
    setCompared((prev) =>
      prev.includes(code) ? prev.filter((c) => c !== code) : prev.length < MAX_COMPARE ? [...prev, code] : prev
    );
  const seeOnMap = (code: string) => {
    setSelected(code);
    // The plot and its contact card are up at the map.
    mapRef.current?.scrollIntoView?.({ behavior: "smooth", block: "start" });
  };
  // The page shell owns the form dialog (see AudienceFormModal).
  const enquire = (code: string) =>
    window.dispatchEvent(
      new CustomEvent("openAudienceForm", {
        detail: {
          audienceId,
          title: t("sitePlan.enquiryTitle", { code }),
          initialMessage: t("sitePlan.enquiryMessage", { code }),
        },
      })
    );

  const seeCompare = () => {
    setIn3d(null);
    // After the 3D view has let go of the page's scrolling.
    window.setTimeout(() => compareRef.current?.scrollIntoView?.({ behavior: "smooth", block: "start" }), 50);
  };

  const chip = (active: boolean) =>
    cn(
      "inline-flex min-h-11 items-center gap-2 rounded-full border px-4 text-sm font-medium transition-colors",
      active
        ? "border-primary-500 bg-primary-500 text-white"
        : "border-catalogue-border bg-catalogue-bg-elevated text-catalogue-text-primary hover:border-primary-300"
    );

  const statusChips = PLOT_STATUSES.filter((s) => counts[s] > 0).map((s) => (
    <button
      key={s}
      type="button"
      aria-pressed={status === s}
      onClick={() => setStatus(status === s ? null : s)}
      className={chip(status === s)}
    >
      <span className={cn("size-4 rounded border-2", SWATCH_CLASS[s])} aria-hidden />
      {text.status(s)} <span className="tabular-nums">{counts[s]}</span>
    </button>
  ));
  const plotCard = plan && current && (
    <SitePlanPlotCard
      // A new plot starts with its details closed and nothing "copied".
      key={current.code}
      plan={plan}
      plot={current}
      phone={phone}
      whatsapp={whatsapp}
      whatsappMessage={whatsappMessage}
      directionsUrl={directionsUrl}
      onEnquire={audienceId && canEnquire ? () => enquire(current.code) : undefined}
      compared={compared}
      onToggleCompare={() => toggleCompare(current.code)}
      onSeeCompare={seeCompare}
      onClose={() => setSelected(null)}
      in3d={!!in3d}
    />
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
            {statusChips}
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

          {show3d && (
            <button
              type="button"
              onClick={open3d}
              className="mb-4 inline-flex min-h-12 w-full items-center justify-center gap-2 rounded-lg bg-primary-500 px-6 text-base font-semibold text-white sm:w-auto"
            >
              <Cube className="size-6" weight="fill" /> {t("sitePlan.v3d.open")}
            </button>
          )}
          {in3d && (
            <SitePlan3D
              plan={plan}
              title={plan.name}
              gateSign={gateSign3d}
              parkAmenities={parkAmenities3d}
              startWithHouses={houses3d}
              matching={matching}
              picked={current}
              onPick={setSelected}
              onClose={() => setIn3d(null)}
              filters={statusChips}
              card={plotCard}
              container={in3d}
            />
          )}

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
                        {(p.status === "BOOKED" || p.status === "HOLD") && (
                          <path
                            d={`M${b.x1 - 3} ${b.y0 + 3}L${b.x0 + 3} ${b.y1 - 3}${
                              p.status === "BOOKED" ? `M${b.x0 + 3} ${b.y0 + 3}L${b.x1 - 3} ${b.y1 - 3}` : ""
                            }`}
                            strokeWidth={0.8}
                            className={p.status === "BOOKED" ? "stroke-neutral-400" : "stroke-info-500"}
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
                              : p.status === "HOLD"
                                ? "fill-neutral-900 stroke-info-100 font-semibold"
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
                {plotCard ?? (
                  <p className="text-base text-catalogue-text-secondary">{t("sitePlan.tapHint")}</p>
                )}
              </div>
            </div>
          </div>

          {comparedPlots.length > 0 && (
            <div ref={compareRef} className="mt-8 scroll-mt-24">
              <SitePlanCompare
                plots={comparedPlots}
                onRemove={toggleCompare}
                onSee={seeOnMap}
                onClear={() => setCompared([])}
              />
            </div>
          )}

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
                        onClick={() => seeOnMap(p.code)}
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
                        <span className="block text-sm text-catalogue-text-secondary">{text.area(p)}</span>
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
