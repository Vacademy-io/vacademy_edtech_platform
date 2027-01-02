import React, { useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import {
  ArrowsLeftRight,
  CaretDown,
  CaretUp,
  NavigationArrow,
  Phone,
  PhoneIncoming,
  ShareNetwork,
  WhatsappLogo,
  X,
} from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import type { SitePlan, SitePlanPlot } from "../../-services/site-plan-service";
import {
  MAX_COMPARE,
  cornersOf,
  irregularSides,
  plotLink,
  plotPrice,
  safeLink,
  telHref,
  toDecimal,
  toGaj,
  whatsappHref,
} from "../../-utils/site-plan";
import { PLOT_CLASS, SWATCH_CLASS, usePlotText } from "./site-plan-look";

interface SitePlanPlotCardProps {
  plan: SitePlan;
  plot: SitePlanPlot;
  phone?: string;
  whatsapp?: string;
  whatsappMessage?: string;
  directionsUrl?: string;
  /** Opens the enquiry form; absent when the section has no lead list. */
  onEnquire?: () => void;
  compared: string[];
  onToggleCompare: () => void;
  onSeeCompare: () => void;
  onClose: () => void;
  /** Shown in the 3D view, so a shared link opens there too. */
  in3d?: boolean;
}

/** The plot's own outline, with north up as on the plan. */
const PlotShape = ({ plan, plot }: { plan: SitePlan; plot: SitePlanPlot }) => {
  const shape = plan.drawing.units.find((u) => u.code === plot.code);
  if (!shape) return null;
  const p = cornersOf(shape.d);
  const xs = p.map((c) => c[0]);
  const ys = p.map((c) => c[1]);
  const x = Math.min(...xs);
  const y = Math.min(...ys);
  const width = Math.max(...xs) - x;
  const height = Math.max(...ys) - y;
  return (
    <svg
      viewBox={`${x - 2} ${y - 2} ${width + 4} ${height + 4}`}
      className="size-20 shrink-0"
      aria-hidden
    >
      <path d={shape.d} strokeWidth={Math.max(width, height) / 40} className={PLOT_CLASS[plot.status]} />
    </svg>
  );
};

/** Everything known about the picked plot, and every way to ask about it. */
export const SitePlanPlotCard: React.FC<SitePlanPlotCardProps> = ({
  plan,
  plot,
  phone,
  whatsapp,
  whatsappMessage,
  directionsUrl,
  onEnquire,
  compared,
  onToggleCompare,
  onSeeCompare,
  onClose,
  in3d = false,
}) => {
  const { t } = useTranslation("coursePlayerB");
  const text = usePlotText();
  // On a phone the card floats over the map, so the details open on request.
  const [open, setOpen] = useState(false);
  const [copied, setCopied] = useState(false);
  const sides = useMemo(() => irregularSides(plan, plot.code), [plan, plot.code]);
  const sqft = Number(plot.area_sqft) || 0;
  const booked = plot.status === "BOOKED";
  const price = plotPrice(plot);
  const chat = whatsappHref(whatsapp || phone, whatsappMessage || t("sitePlan.whatsappMessage"), plot);
  const call = telHref(phone);
  const route = safeLink(directionsUrl);
  const inCompare = compared.includes(plot.code);
  const compareFull = !inCompare && compared.length >= MAX_COMPARE;

  const facts: Array<[string, string]> = [
    [t("sitePlan.gaj"), sqft ? t("sitePlan.gajValue", { value: toGaj(sqft).toLocaleString("en-IN") }) : ""],
    [t("sitePlan.decimal"), sqft ? t("sitePlan.decimalValue", { value: toDecimal(sqft) }) : ""],
    [t("sitePlan.facing"), text.facing(plot)],
    [t("sitePlan.road"), text.roadWidth(plot)],
  ];

  const share = async () => {
    const url = plotLink(window.location, plot.code, in3d);
    const title = [`${plan.name}: ${t("sitePlan.plot", { code: plot.code })}`, plot.dimensions, text.area(plot)]
      .filter(Boolean)
      .join(", ");
    if (navigator.share) {
      // Closing the phone's share sheet rejects; there is nothing to tell the visitor.
      await navigator.share({ title, text: title, url }).catch(() => undefined);
      return;
    }
    await navigator.clipboard?.writeText(url).then(() => setCopied(true)).catch(() => undefined);
  };

  const small =
    "inline-flex min-h-11 items-center gap-1.5 text-sm font-medium text-catalogue-text-primary underline-offset-4 hover:underline disabled:opacity-40";

  return (
    <>
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="text-xl font-bold text-catalogue-text-primary">{t("sitePlan.plot", { code: plot.code })}</p>
          <p className="mt-1 text-base text-catalogue-text-secondary">
            {[plot.dimensions, text.area(plot)].filter(Boolean).join(" · ")}
          </p>
        </div>
        <button
          type="button"
          aria-label={t("sitePlan.close")}
          onClick={onClose}
          className="-mr-2 -mt-2 flex size-11 shrink-0 items-center justify-center text-catalogue-text-muted"
        >
          <X className="size-5" />
        </button>
      </div>
      <p className="mt-3 flex flex-wrap items-center gap-x-2 text-base font-semibold text-catalogue-text-primary">
        <span className={cn("size-4 rounded border-2", SWATCH_CLASS[plot.status])} aria-hidden />
        {text.status(plot.status)}
        {text.isCorner(plot) && (
          <span className="font-normal text-catalogue-text-secondary">· {t("sitePlan.corner")}</span>
        )}
      </p>
      {!booked && (
        <p className="mt-1 text-base text-catalogue-text-primary">
          {price ? (
            <>
              <strong className="text-lg">{text.money(price)}</strong>{" "}
              <span className="text-sm text-catalogue-text-secondary">
                {t("sitePlan.rate", { value: Number(plot.rate_per_sqft).toLocaleString("en-IN") })}
              </span>
            </>
          ) : (
            t("sitePlan.callForPrice")
          )}
        </p>
      )}

      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className={cn(small, "text-primary-500 lg:hidden")}
      >
        {open ? t("sitePlan.less") : t("sitePlan.more")}
        {open ? <CaretUp className="size-4" /> : <CaretDown className="size-4" />}
      </button>
      <div className={cn("max-h-52 overflow-y-auto lg:mt-4 lg:block lg:max-h-none", !open && "hidden")}>
        <div className="flex items-center gap-4 border-t border-catalogue-border py-4">
          <PlotShape plan={plan} plot={plot} />
          <dl className="grid flex-1 grid-cols-2 gap-x-3 gap-y-3">
            {facts.map(([label, value]) =>
              value ? (
                <div key={label}>
                  <dt className="text-sm text-catalogue-text-muted">{label}</dt>
                  <dd className="text-base font-semibold text-catalogue-text-primary">{value}</dd>
                </div>
              ) : null
            )}
          </dl>
        </div>
        {sides.length > 0 && (
          <p className="pb-4 text-sm text-catalogue-text-secondary">
            {t("sitePlan.sides")}:{" "}
            <span className="font-semibold text-catalogue-text-primary">
              {sides.map((s) => t("sitePlan.feet", { value: s })).join(" · ")}
            </span>
          </p>
        )}
      </div>

      {booked || plot.status === "HOLD" ? (
        <p className="mt-2 text-sm text-catalogue-text-secondary">
          {t(booked ? "sitePlan.bookedHint" : "sitePlan.holdHint")}
        </p>
      ) : null}
      {!booked && (
        <div className="mt-3 flex flex-wrap gap-2">
          {chat && (
            <a
              href={chat}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex min-h-11 flex-1 items-center justify-center gap-2 whitespace-nowrap rounded-lg bg-success-600 px-4 text-sm font-semibold text-white"
            >
              <WhatsappLogo className="size-5" weight="fill" /> {t("sitePlan.askOnWhatsapp")}
            </a>
          )}
          {call && (
            <a
              href={call}
              className="inline-flex min-h-11 flex-1 items-center justify-center gap-2 whitespace-nowrap rounded-lg border border-primary-500 px-4 text-sm font-semibold text-primary-500"
            >
              <Phone className="size-5" weight="fill" /> {t("sitePlan.call")}
            </a>
          )}
        </div>
      )}
      <div className="mt-2 flex flex-wrap items-center gap-x-5">
        {onEnquire && !booked && (
          <button type="button" onClick={onEnquire} className={small}>
            <PhoneIncoming className="size-4" /> {t("sitePlan.enquire")}
          </button>
        )}
        <button type="button" onClick={onToggleCompare} disabled={compareFull} aria-pressed={inCompare} className={small}>
          <ArrowsLeftRight className="size-4" /> {t(inCompare ? "sitePlan.compareRemove" : "sitePlan.compareAdd")}
        </button>
        <button type="button" onClick={() => void share()} className={small}>
          <ShareNetwork className="size-4" /> {t(copied ? "sitePlan.linkCopied" : "sitePlan.share")}
        </button>
        {route && (
          <a href={route} target="_blank" rel="noopener noreferrer" className={small}>
            <NavigationArrow className="size-4" /> {t("sitePlan.directions")}
          </a>
        )}
        {compared.length > 0 && (
          <button type="button" onClick={onSeeCompare} className={cn(small, "text-primary-500")}>
            {t("sitePlan.compareSee", { total: compared.length })}
          </button>
        )}
      </div>
      {compareFull && (
        <p className="text-sm text-catalogue-text-muted">{t("sitePlan.compareFull", { max: MAX_COMPARE })}</p>
      )}
    </>
  );
};
