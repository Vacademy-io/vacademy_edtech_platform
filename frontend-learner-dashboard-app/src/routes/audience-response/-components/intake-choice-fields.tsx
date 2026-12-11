/** "Which class are you interested in?" One dropdown per choice; the next appears once one is picked. */
import { useTranslation } from "react-i18next";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { changeChoice, programmeName, type IntakeChoices } from "../-utils/intake-choices";

const NOT_SURE = "__not_sure__";

export function IntakeChoiceFields({
  choices,
  picked,
  onChange,
  disabled,
}: {
  choices: IntakeChoices;
  picked: string[];
  onChange: (next: string[]) => void;
  disabled?: boolean;
}) {
  const { t } = useTranslation("liveClassGuest");
  const max = Math.min(choices.max_choices, choices.programmes.length);
  const shown = Math.min(picked.length + 1, max);

  return (
    <div className="mt-stack grid gap-stack">
      {Array.from({ length: shown }, (_, at) => {
        const id = `intake-choice-${at}`;
        const earlier = picked.slice(0, at);
        return (
          <div key={id} className="flex flex-col gap-1.5">
            <label htmlFor={id} className="text-body font-semibold text-foreground">
              {at === 0
                ? t("audienceResponse.form.intake.label", { intake: choices.intake_name })
                : t("audienceResponse.form.intake.nextLabel", { number: at + 1 })}
            </label>
            <Select
              value={picked[at] ?? NOT_SURE}
              onValueChange={(v) => onChange(changeChoice(picked, at, v === NOT_SURE ? "" : v))}
              disabled={disabled}
            >
              <SelectTrigger id={id} className="h-10">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value={NOT_SURE}>
                  {at === 0
                    ? t("audienceResponse.form.intake.notSure")
                    : t("audienceResponse.form.intake.noOther")}
                </SelectItem>
                {choices.programmes
                  .filter((p) => !earlier.includes(p.id))
                  .map((p) => (
                    <SelectItem key={p.id} value={p.id}>
                      {programmeName(p)}
                    </SelectItem>
                  ))}
              </SelectContent>
            </Select>
          </div>
        );
      })}
    </div>
  );
}
