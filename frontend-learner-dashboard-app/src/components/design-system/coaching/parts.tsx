import type { ReactNode } from "react";
import { cn } from "@/lib/utils";

/**
 * The pieces every Coaching list is made of: an outlined row, the square tile
 * with two letters, the code chip, the small meter at the end of a row.
 */

/** An outlined row. Its whole face is one button (COACH_ROW_BUTTON), so other
 *  controls on it are siblings and carry `relative` to sit above. */
export const COACH_ROW =
  "relative flex min-h-16 w-full items-center gap-3 rounded-xl border border-border bg-card p-3 text-start transition-colors hover:border-coach-ink sm:px-4";
export const COACH_ROW_BUTTON =
  "absolute inset-0 rounded-xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed";

export function CoachMonogram({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <span
      aria-hidden
      className={cn(
        "flex size-12 shrink-0 items-center justify-center overflow-hidden rounded-lg bg-coach-soft text-subtitle font-semibold text-coach-ink",
        className,
      )}
    >
      {children}
    </span>
  );
}

/** "CH - 01" on a chapter card. */
export function CoachCode({ children }: { children: ReactNode }) {
  return (
    <span className="inline-flex max-w-full items-center self-start truncate rounded bg-coach-soft px-1.5 py-0.5 text-xs font-semibold tabular-nums text-coach-ink">
      {children}
    </span>
  );
}

/** The percent over a short bar. */
export function CoachMeter({ percent, className }: { percent: number; className?: string }) {
  const value = Math.min(100, Math.max(0, Math.round(percent)));
  return (
    <span aria-hidden className={cn("flex w-14 shrink-0 flex-col items-end gap-1", className)}>
      <span className="text-caption font-medium tabular-nums text-foreground">{value}%</span>
      <span className="block h-1 w-full overflow-hidden rounded-full bg-neutral-200">
        <span
          className={cn("block h-full rounded-full", value >= 100 ? "bg-success-500" : "bg-coach-ink")}
          style={{ width: `${value}%` }} // design-lint-ignore: progress percentage
        />
      </span>
    </span>
  );
}
