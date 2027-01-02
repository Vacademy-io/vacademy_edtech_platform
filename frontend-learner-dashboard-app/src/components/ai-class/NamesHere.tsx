import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

/** Who is in the class, by name, where the class shows it. Never a picture. */
export const NamesHere: React.FC<{ controller: AiClassController; className?: string }> = ({ controller, className }) => {
  const { t } = useTranslation("aiClass");
  const { names } = controller.state;
  if (!controller.details?.showNames || names.length === 0) return null;
  return (
    <section className={cn("flex flex-col gap-2 rounded-2xl border border-border bg-card p-4 text-start shadow-sm", className)}>
      <h2 className="text-subtitle font-semibold text-foreground">{t("names.title")}</h2>
      <ul
        // Focusable, so the list can be scrolled from the keyboard.
        tabIndex={0}
        aria-label={t("names.title")}
        className="flex max-h-40 flex-wrap gap-2 overflow-y-auto"
      >
        {names.map((name, i) => (
          <li key={`${name}-${i}`} className="max-w-full truncate rounded-full bg-muted px-3 py-1 text-body text-foreground">
            {name}
          </li>
        ))}
      </ul>
    </section>
  );
};
