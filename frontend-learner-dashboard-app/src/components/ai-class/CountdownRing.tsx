import { useTranslation } from "react-i18next";

import { cn } from "@/lib/utils";

import { fractionLeft, secondsLeft } from "./format";

const RADIUS = 28;
const AROUND = 2 * Math.PI * RADIUS;
/** From here on nobody should miss that time is running out. */
export const HURRY_MS = 5_000;

interface CountdownRingProps {
  msLeft: number;
  totalMs: number;
  /** Where there is little height. */
  small?: boolean;
}

/** Seconds left inside a ring that empties; red and larger for the last five. */
export const CountdownRing: React.FC<CountdownRingProps> = ({ msLeft, totalMs, small }) => {
  const { t } = useTranslation("aiClass");
  const seconds = secondsLeft(msLeft);
  const hurry = msLeft <= HURRY_MS;
  return (
    <div
      role="timer"
      aria-label={t("question.secondsLeft", { count: seconds })}
      className={cn("relative grid shrink-0 place-items-center rounded-full", small ? "size-11" : "size-14 sm:size-20", hurry ? "bg-danger-50" : "bg-card")}
    >
      <svg viewBox="0 0 64 64" className="absolute inset-0 size-full -rotate-90" aria-hidden="true">
        <circle cx="32" cy="32" r={RADIUS} strokeWidth="6" className={cn("fill-none", hurry ? "stroke-danger-300" : "stroke-primary-100")} />
        <circle
          cx="32"
          cy="32"
          r={RADIUS}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={AROUND}
          strokeDashoffset={AROUND * (1 - fractionLeft(msLeft, totalMs))}
          className={cn("fill-none transition-all duration-200 ease-linear", hurry ? "stroke-danger-600" : "stroke-primary-500")}
        />
      </svg>
      <span
        key={hurry ? seconds : "calm"}
        aria-hidden="true"
        className={cn(
          "relative font-bold tabular-nums",
          small ? "text-subtitle" : "text-h3 sm:text-h1",
          hurry ? "text-danger-700 motion-safe:animate-in motion-safe:zoom-in-125 motion-safe:duration-300" : "text-foreground",
        )}
      >
        {seconds}
      </span>
    </div>
  );
};
