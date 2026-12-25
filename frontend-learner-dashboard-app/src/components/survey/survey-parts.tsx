import { Check } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";

/** A white form card. `accent` adds the coloured top strip; `header` a title bar. */
export function FormCard({
  children,
  accent,
  header,
  invalid,
  className,
}: {
  children: React.ReactNode;
  accent?: boolean;
  header?: string;
  /** Draws the card with a danger border, for an unanswered required question. */
  invalid?: boolean;
  className?: string;
}) {
  return (
    <section
      data-dflt-card=""
      className={cn(
        "overflow-hidden rounded-lg border bg-white",
        invalid ? "border-danger-500" : "border-neutral-200",
        className,
      )}
    >
      {accent && <div className="h-2.5 bg-primary-500" />}
      {header && (
        <div className="bg-primary-500 px-5 py-3 md:px-6">
          <h2 className="text-title font-semibold text-white">{header}</h2>
        </div>
      )}
      <div className="p-5 md:p-6">{children}</div>
    </section>
  );
}

/** Radio / checkbox mark: a ring with a dot (radio) or a box with a tick. */
export function Mark({ selected, square }: { selected: boolean; square?: boolean }) {
  return (
    <span
      aria-hidden="true"
      className={cn(
        "grid size-5 flex-none place-items-center border-2 transition-colors",
        square ? "rounded-md" : "rounded-full",
        selected
          ? square
            ? "border-primary-500 bg-primary-500 text-white"
            : "border-primary-500"
          : "border-neutral-400 bg-white",
      )}
    >
      {selected && square && <Check size={12} weight="bold" />}
      {selected && !square && <span className="size-2.5 rounded-full bg-primary-500" />}
    </span>
  );
}
