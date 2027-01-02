import { HandPalm } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { BarButton } from "./BarButton";
import { useNumbers } from "./use-numbers";

/** Whether this learner's hand is up, and their place in the queue in words (null = it is down). */
export function useHand({ state: { hand } }: Pick<AiClassController, "state">): { up: boolean; place: string | null } {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const up = hand.asking ?? hand.up;
  const place = !up
    ? null
    : hand.asking
      ? t("hand.raising")
      : hand.position === 1
        ? t("hand.next")
        : hand.position
          ? t("hand.place", { position: number(hand.position) })
          : t("hand.up");
  return { up, place };
}

/** Ask to speak, and see the place in the queue. */
export const HandButton: React.FC<{ controller: AiClassController; compact?: boolean }> = ({ controller, compact }) => {
  const { t } = useTranslation("aiClass");
  const { up, place } = useHand(controller);
  const toggle = () => controller.setHand(!up);
  if (compact) {
    return (
      <BarButton
        icon={<HandPalm size={24} weight={up ? "fill" : "regular"} />}
        label={place ?? t("hand.short")}
        hint={t(up ? "hand.lower" : "hand.raise")}
        active={up}
        onClick={toggle}
      />
    );
  }
  return (
    <div className="flex items-center gap-3">
      {place && (
        <p role="status" className="text-body font-semibold text-foreground">
          {place}
        </p>
      )}
      <MyButton
        type="button"
        buttonType="secondary"
        aria-pressed={up}
        onClick={toggle}
        className={cn("h-11 min-w-36 gap-2", up && "border-primary-500 bg-primary-50")}
      >
        <HandPalm size={20} weight={up ? "fill" : "regular"} className={up ? "text-primary-500" : undefined} />
        {t(up ? "hand.lower" : "hand.raise")}
      </MyButton>
    </div>
  );
};
