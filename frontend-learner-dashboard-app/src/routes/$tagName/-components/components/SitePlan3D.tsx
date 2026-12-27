import React, { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { useTranslation } from "react-i18next";
import { CaretUp, House, PersonSimpleWalk, X } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import type { SitePlan, SitePlanPlot } from "../../-services/site-plan-service";
import type { Colony, ColonyView } from "../../-utils/site-plan-3d/scene";

interface SitePlan3DProps {
  plan: SitePlan;
  title: string;
  gateSign?: string;
  parkAmenities?: boolean;
  /** Start with sample houses on the booked plots. */
  startWithHouses: boolean;
  /** Plots matching the map's filters; null when nothing is filtered. */
  matching: ReadonlySet<string> | null;
  picked?: SitePlanPlot;
  onPick: (code: string | null) => void;
  onClose: () => void;
  /** Status buttons, the same ones as above the flat map. */
  filters: React.ReactNode;
  /** The picked plot's card. */
  card: React.ReactNode;
  /** Theme root of the site, so its colours and font apply. */
  container: HTMLElement;
}

const VIEWS: ColonyView[] = ["all", "top", "gate", "park"];

/**
 * The colony in 3D, full screen over the page. The scene and three.js are
 * fetched only when this opens; if they fail or the device has no WebGL, the
 * visitor is sent back to the flat map.
 */
export const SitePlan3D: React.FC<SitePlan3DProps> = ({
  plan,
  title,
  gateSign,
  parkAmenities,
  startWithHouses,
  matching,
  picked,
  onPick,
  onClose,
  filters,
  card,
  container,
}) => {
  const { t } = useTranslation("coursePlayerB");
  const [colony, setColony] = useState<Colony | null>(null);
  const [failed, setFailed] = useState(false);
  const [houses, setHouses] = useState(startWithHouses);
  const [trial, setTrial] = useState(false);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const pinRef = useRef<HTMLDivElement>(null);
  const northRef = useRef<HTMLSpanElement>(null);
  const closeRef = useRef<HTMLButtonElement>(null);
  const code = picked?.code ?? null;
  // The scene is built once; it reads the latest callbacks through this.
  const live = useRef({ code, onPick, onClose });
  live.current = { code, onPick, onClose };

  useEffect(() => {
    let gone = false;
    let made: Colony | null = null;
    import("../../-utils/site-plan-3d/scene")
      .then(({ createColony }) =>
        gone || !canvasRef.current
          ? null
          : createColony(canvasRef.current, plan, {
              gateSign,
              parkAmenities,
              houses: startWithHouses,
              onPick: (picks) => live.current.onPick(picks === live.current.code ? null : picks),
              onFrame: (pin, north) => {
                const el = pinRef.current;
                if (el) {
                  el.style.visibility = pin ? "visible" : "hidden";
                  if (pin) el.style.transform = `translate(${pin.x}px, ${pin.y}px) translate(-50%, -130%)`;
                }
                if (northRef.current) northRef.current.style.transform = `rotate(${north}deg)`;
              },
            })
      )
      .then((c) => {
        if (!c) return;
        if (gone) return c.dispose();
        made = c;
        setColony(c);
        if (!live.current.code) c.intro();
      })
      .catch((error) => {
        console.warn("3D plan could not open", error);
        if (!gone) setFailed(true);
      });
    return () => {
      gone = true;
      made?.dispose();
    };
    // The plan and its settings do not change while this is open.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (!colony) return;
    setTrial(false);
    colony.select(code);
  }, [colony, code]);
  useEffect(() => colony?.highlight(matching), [colony, matching]);

  useEffect(() => {
    const before = document.activeElement as HTMLElement | null;
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    closeRef.current?.focus();
    const onKey = (e: KeyboardEvent) => {
      // The enquiry form opens on top of this and closes first.
      if (e.key === "Escape" && document.querySelectorAll('[aria-modal="true"]').length < 2) live.current.onClose();
    };
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("keydown", onKey);
      document.body.style.overflow = overflow;
      before?.focus?.({ preventScroll: true });
    };
  }, []);

  const segment = (on: boolean) =>
    cn(
      "min-h-10 whitespace-nowrap rounded-md px-3 text-sm font-semibold",
      on ? "bg-primary-500 text-white" : "text-catalogue-text-primary"
    );
  const action =
    "inline-flex min-h-11 flex-1 items-center justify-center gap-2 rounded-lg border border-primary-500 px-3 text-sm font-semibold";
  const views = VIEWS.filter((v) => (v !== "gate" || colony?.hasGate) && (v !== "park" || colony?.hasPark));

  return createPortal(
    // z-50 is the phone's call bar, which this covers; the enquiry form (z-60) opens above.
    <div
      className="fixed inset-0 z-50 flex flex-col overflow-hidden bg-catalogue-bg-subtle"
      role="dialog"
      aria-modal="true"
      aria-label={title}
      data-site-plan-3d
    >
      <canvas
        ref={canvasRef}
        className="absolute inset-0 size-full touch-none"
        aria-label={t("sitePlan.v3d.canvas")}
        role="img"
      />
      <div
        ref={pinRef}
        className={cn(
          "pointer-events-none absolute left-0 top-0 rounded-md bg-primary-500 px-3 py-1 text-base font-bold text-white",
          !code && "hidden"
        )}
        aria-hidden
      >
        {code}
      </div>

      <div className="pointer-events-none relative space-y-2 p-3 [&>*]:pointer-events-auto">
        <div className="flex items-start justify-between gap-2">
          <div
            className="flex rounded-lg bg-catalogue-bg-elevated p-1 shadow-md"
            role="group"
            aria-label={t("sitePlan.v3d.show")}
          >
            {[true, false].map((on) => (
              <button
                key={String(on)}
                type="button"
                aria-pressed={houses === on}
                disabled={!colony}
                onClick={() => {
                  setHouses(on);
                  colony?.showHouses(on);
                }}
                className={segment(houses === on)}
              >
                {t(on ? "sitePlan.v3d.withHouses" : "sitePlan.v3d.plotsOnly")}
              </button>
            ))}
          </div>
          <button
            ref={closeRef}
            type="button"
            onClick={onClose}
            className="inline-flex min-h-12 items-center gap-2 rounded-lg bg-catalogue-bg-elevated px-4 text-sm font-semibold text-catalogue-text-primary shadow-md"
          >
            <X className="size-5" /> {t("sitePlan.v3d.close")}
          </button>
        </div>
        <div className="flex w-full gap-2 overflow-x-auto pb-2 sm:w-fit [&>button]:shrink-0">{filters}</div>
      </div>

      {!colony && (
        <div className="relative m-auto max-w-sm rounded-xl bg-catalogue-bg-elevated p-6 text-center" role="status">
          <p className="text-base text-catalogue-text-primary">{t(failed ? "sitePlan.v3d.failed" : "sitePlan.v3d.loading")}</p>
          {failed && (
            <button type="button" onClick={onClose} className={cn(action, "mt-4 text-primary-500")}>
              {t("sitePlan.v3d.backToMap")}
            </button>
          )}
        </div>
      )}

      {colony && (
        <div className="pointer-events-none relative mt-auto flex flex-col items-center gap-3 [&>*]:pointer-events-auto">
          <button
            type="button"
            onClick={() => colony.view("all")}
            aria-label={t("sitePlan.v3d.view.all")}
            className={cn(
              "mr-3 flex size-12 items-center justify-center self-end rounded-full bg-catalogue-bg-elevated text-primary-500 shadow-md",
              code && "hidden lg:flex"
            )}
          >
            <span ref={northRef} className="flex flex-col items-center text-xs font-bold leading-none">
              <CaretUp className="size-4" weight="fill" />
              {t("sitePlan.v3d.north")}
            </span>
          </button>
          <div
            className={cn("flex max-w-full rounded-lg bg-catalogue-bg-elevated p-1 shadow-md", code && "hidden lg:flex")}
          >
            {views.map((v) => (
              <button
                key={v}
                type="button"
                onClick={() => colony.view(v)}
                className="min-h-11 whitespace-nowrap rounded-md px-3 text-sm font-semibold text-catalogue-text-primary hover:bg-catalogue-bg-muted sm:px-4"
              >
                {t(`sitePlan.v3d.view.${v}`)}
              </button>
            ))}
          </div>
          {picked && (
            <div
              className="max-h-screen-60 w-full overflow-y-auto rounded-t-xl bg-catalogue-bg-elevated p-4 shadow-lg lg:fixed lg:right-4 lg:top-20 lg:max-h-screen-80 lg:w-96 lg:rounded-xl lg:p-5"
              aria-live="polite"
            >
              {card}
              <div className="mt-2 flex gap-2">
                {picked.status !== "BOOKED" && (
                  <button
                    type="button"
                    aria-pressed={trial}
                    onClick={() => {
                      setTrial(!trial);
                      colony.tryHouse(!trial);
                    }}
                    className={cn(action, trial ? "bg-primary-500 text-white" : "text-primary-500")}
                  >
                    <House className="size-5" /> {t(trial ? "sitePlan.v3d.removeHouse" : "sitePlan.v3d.tryHouse")}
                  </button>
                )}
                <button type="button" onClick={() => colony.fromRoad()} className={cn(action, "text-primary-500")}>
                  <PersonSimpleWalk className="size-5" /> {t("sitePlan.v3d.fromRoad")}
                </button>
              </div>
            </div>
          )}
          <p className={cn("w-full bg-catalogue-bg-elevated px-3 py-2 text-center text-xs text-catalogue-text-secondary", picked && "-mt-3 lg:mt-0")}>
            <strong className="text-primary-500">{t("sitePlan.v3d.imagined")}</strong> {t("sitePlan.v3d.imaginedNote")}
          </p>
        </div>
      )}
    </div>,
    container
  );
};
