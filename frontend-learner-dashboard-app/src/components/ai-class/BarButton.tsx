import { cn } from "@/lib/utils";

interface BarButtonProps {
  icon: React.ReactNode;
  label: string;
  /** What the tap does, when the label alone says something else (a place in the queue). */
  hint?: string;
  badge?: string | null;
  active?: boolean;
  onClick(): void;
}

/** An action of the phone's bottom bar: icon over a short word. */
export const BarButton: React.FC<BarButtonProps> = ({ icon, label, hint, badge, active, onClick }) => (
  <button
    type="button"
    aria-label={hint && hint !== label ? `${hint}. ${label}` : undefined}
    aria-pressed={active}
    onClick={onClick}
    className={cn(
      "relative flex min-h-14 min-w-0 flex-1 flex-col items-center justify-center gap-0.5 rounded-xl px-1 transition duration-fast active:scale-95",
      "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500",
      active ? "bg-primary-50 text-foreground" : "text-muted-foreground",
    )}
  >
    <span className={cn("relative", active && "text-primary-500")}>
      {icon}
      {badge && (
        <span className="absolute -end-3 -top-1 grid h-4 min-w-4 place-items-center rounded-full bg-primary-500 px-1 text-3xs font-bold text-primary-foreground">
          {badge}
        </span>
      )}
    </span>
    <span className="w-full truncate text-center text-2xs font-semibold">{label}</span>
  </button>
);
