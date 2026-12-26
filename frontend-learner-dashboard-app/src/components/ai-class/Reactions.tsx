import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";

import type { ReactionBurst } from "@/lib/ai-class/class-state";
import { CLASS_REACTIONS, type ClassReaction } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";
import "@/styles/ai-class.css";

import { useNumbers } from "./use-numbers";

/** One reaction a second at most: the row rests that long after a tap. */
const REST_MS = 1_000;

/** The six reactions, one tap each. */
export const ReactionButtons: React.FC<{ onReact(emoji: ClassReaction): void; className?: string }> = ({ onReact, className }) => {
  const { t } = useTranslation("aiClass");
  const [sent, setSent] = useState<ClassReaction | null>(null);
  useEffect(() => {
    if (!sent) return;
    const timer = window.setTimeout(() => setSent(null), REST_MS);
    return () => window.clearTimeout(timer);
  }, [sent]);
  return (
    <div role="group" aria-label={t("reactions.title")} className={cn("flex items-center gap-1", className)}>
      {CLASS_REACTIONS.map((emoji) => (
        <button
          key={emoji}
          type="button"
          aria-label={t(`reactions.${emoji}`)}
          title={t(`reactions.${emoji}`)}
          aria-disabled={sent !== null}
          onClick={() => {
            if (sent) return;
            setSent(emoji);
            onReact(emoji);
          }}
          className={cn(
            "grid size-11 place-items-center rounded-full text-h2 transition duration-fast",
            "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500",
            sent === null && "hover:bg-muted motion-safe:hover:scale-110 active:scale-95",
            sent !== null && sent !== emoji && "opacity-40",
            sent === emoji && "bg-primary-100 motion-safe:scale-110",
          )}
        >
          <span aria-hidden="true">{emoji}</span>
        </button>
      ))}
    </div>
  );
};

/** Where the floating ones rise, spread so that a burst does not pile up. */
const LANES = ["end-4", "end-16", "end-8", "end-24", "end-12", "end-20"];
const MOST_PER_EMOJI = 4;

/** The room's reactions of the last moments, drifting up; a still count for those who prefer no motion. */
export const FloatingReactions: React.FC<{ bursts: ReactionBurst[] }> = ({ bursts }) => {
  const { number } = useNumbers();
  const last = bursts.at(-1);
  return (
    <div aria-hidden="true" className="pointer-events-none absolute inset-0 z-20 overflow-hidden">
      {bursts.map((burst) => (
        <div key={burst.id} className="contents">
          {Object.entries(burst.counts).flatMap(([emoji, count], e) =>
            Array.from({ length: Math.min(MOST_PER_EMOJI, count) }, (_, i) => (
              <span
                key={`${emoji}-${i}`}
                className={cn("ai-class-float absolute bottom-2 text-h1", LANES[(burst.id * 5 + e * 2 + i) % LANES.length])}
              >
                {emoji}
              </span>
            )),
          )}
        </div>
      ))}
      {last && (
        <p className="absolute bottom-2 end-2 hidden gap-2 rounded-full bg-card px-3 py-1 text-body shadow-sm motion-reduce:flex">
          {Object.entries(last.counts).map(([emoji, count]) => (
            <span key={emoji}>
              {emoji} {number(count)}
            </span>
          ))}
        </p>
      )}
    </div>
  );
};
