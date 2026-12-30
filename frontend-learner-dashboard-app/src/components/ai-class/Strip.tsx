import { VideoCamera } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { cn } from "@/lib/utils";

import { useFlat } from "./use-flat";

interface StripProps {
  icon: React.ReactNode;
  /** news = something came for this person; otherwise it is something to mind. */
  tone?: "mind" | "news";
  children: React.ReactNode;
  action?: React.ReactNode;
}

/** One line above the class. */
export const Strip: React.FC<StripProps> = ({ icon, tone = "mind", children, action }) => {
  const flat = useFlat();
  return (
    <div
      role="status"
      className={cn(
        "flex min-h-11 flex-wrap items-center justify-center gap-x-3 gap-y-1 border-b px-4 text-body font-semibold text-foreground motion-safe:animate-in motion-safe:fade-in-0 motion-safe:slide-in-from-top-2",
        flat ? "py-0.5" : "py-1.5",
        tone === "news" ? "border-primary-200 bg-primary-50" : "border-warning-200 bg-warning-50",
      )}
    >
      {/* In a narrow panel the words take more lines: the sign beside them keeps its size. */}
      <span className="flex min-w-0 items-center gap-2 [&>svg]:shrink-0">
        {icon}
        {children}
      </span>
      {action}
    </div>
  );
};

/** An assistant has this learner's camera open. `full`: drawn over a shared screen that fills the whole screen. */
export const SeenStrip: React.FC<{ full?: boolean }> = ({ full }) => {
  const { t } = useTranslation("aiClass");
  const icon = <VideoCamera size={18} weight="fill" className="text-warning-600" />;
  if (!full) return <Strip icon={icon}>{t("camera.seen")}</Strip>;
  return (
    <div className="pointer-events-none absolute inset-x-0 top-2 flex justify-center px-14">
      <p role="status" className="flex items-center gap-2 rounded-full border border-warning-200 bg-warning-50 px-4 py-2 text-body font-semibold text-foreground shadow-sm">
        {icon}
        {t("camera.seen")}
      </p>
    </div>
  );
};
