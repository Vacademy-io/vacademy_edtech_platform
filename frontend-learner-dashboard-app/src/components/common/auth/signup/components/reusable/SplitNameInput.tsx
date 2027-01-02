import { useState } from "react";
import { useTranslation } from "react-i18next";
import { Input } from "@/components/ui/input";
import { composeFullName, splitFullName } from "@/lib/name-split";

interface SplitNameInputProps {
  /** The form's fullName value ("First Last"). */
  value: string;
  /** Receives "First Last" on every keystroke. */
  onChange: (fullName: string) => void;
  onBlur?: () => void;
  className?: string;
}

/**
 * First Name + Last Name in place of the single Full Name input, for
 * institutes with "Separate first and last name" on. The surrounding form
 * keeps one fullName value, so the rest of the signup flow is unchanged.
 * Both inputs are required (native validation blocks submit when one is empty).
 */
export function SplitNameInput({ value, onChange, onBlur, className }: SplitNameInputProps) {
  const { t } = useTranslation("auth");
  const [parts, setParts] = useState(() => splitFullName(value));

  const update = (part: "first" | "last", next: string) => {
    const updated = { ...parts, [part]: next };
    setParts(updated);
    onChange(composeFullName(updated.first, updated.last));
  };

  return (
    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
      <Input
        aria-label={t("emailInput.firstNameLabel")}
        value={parts.first}
        onChange={(e) => update("first", e.target.value)}
        onBlur={onBlur}
        placeholder={t("emailInput.enterFirstName")}
        required
        className={className}
      />
      <Input
        aria-label={t("emailInput.lastNameLabel")}
        value={parts.last}
        onChange={(e) => update("last", e.target.value)}
        onBlur={onBlur}
        placeholder={t("emailInput.enterLastName")}
        required
        className={className}
      />
    </div>
  );
}
