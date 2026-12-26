import React, { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import PhoneInput from "react-phone-input-2";
import "react-phone-input-2/lib/bootstrap.css";
import { usePreferredPhoneCountries } from "@/hooks/use-preferred-phone-countries";
import { isSpamSubmission } from "../../-utils/website-lead";

/**
 * The number from text put into the phone box in one go (autofill, paste).
 * The box ignores such text unless it starts with the country code it shows,
 * so "98765 43210" would be lost. Null when it is ordinary typing.
 */
export const wholePhoneNumber = (raw: string, dial: string): string | null => {
  const text = raw.trim();
  const digits = text.replace(/\D/g, "");
  if (digits.length < 8) return null;
  if (text.startsWith("+")) return dial && digits.startsWith(dial) ? null : digits;
  const local = digits.replace(/^0+/, "");
  return local.length > 10 ? local : dial + local;
};

/** Name and phone, asked once before the next free lesson. */
export const FreeLessonDetailsForm: React.FC<{
  lessonTitle: string;
  onSubmit: (details: { fullName: string; mobileNumber: string }) => Promise<void>;
}> = ({ lessonTitle, onSubmit }) => {
  const { t } = useTranslation("coursePlayerB");
  const [fullName, setFullName] = useState("");
  const [phone, setPhone] = useState("");
  const [dial, setDial] = useState("");
  const [honeypot, setHoneypot] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const mountedAt = useRef(Date.now());
  const { defaultCountry, preferredCountries } = usePreferredPhoneCountries({ freeze: phone.length > 4 });

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy) return;
    if (fullName.trim().length < 2) return setError(t("freePreview.nameError", "Please enter your name."));
    if (phone.slice(dial.length).length < 6) return setError(t("freePreview.phoneError", "Please enter a valid phone number."));
    if (isSpamSubmission(honeypot, mountedAt.current)) return setError(t("freePreview.failed", "Something went wrong. Please try again."));
    setError("");
    setBusy(true);
    try {
      await onSubmit({ fullName: fullName.trim(), mobileNumber: `+${phone}` });
    } catch {
      setError(t("freePreview.failed", "Something went wrong. Please try again."));
      setBusy(false);
    }
  };

  return (
    <form onSubmit={submit} noValidate className="mx-auto flex w-full max-w-md flex-col gap-4 px-6 py-10">
      <div>
        <h3 className="text-xl font-bold text-catalogue-text-primary">{t("freePreview.formTitle", "Enjoying the free lessons?")}</h3>
        <p className="mt-1 text-sm text-catalogue-text-secondary">
          {t("freePreview.formText", { lesson: lessonTitle, defaultValue: "Tell us who you are to open “{{lesson}}” and the other free lessons." })}
        </p>
      </div>
      <label className="flex flex-col gap-1 text-sm font-medium text-catalogue-text-secondary">
        {t("freePreview.name", "Your name")}
        <input
          type="text"
          autoComplete="name"
          value={fullName}
          onChange={(e) => setFullName(e.target.value)}
          className="h-11 w-full rounded-lg border border-catalogue-border bg-catalogue-bg px-4 text-sm font-normal text-catalogue-text-primary focus:border-primary-500 focus:outline-none focus:ring-2 focus:ring-primary-500/20"
        />
      </label>
      <div
        className="flex flex-col gap-1"
        onInputCapture={(e) => {
          const whole = wholePhoneNumber((e.target as HTMLInputElement).value, dial);
          if (whole) setPhone(whole);
        }}
      >
        <span className="text-sm font-medium text-catalogue-text-secondary">{t("freePreview.phone", "Phone number")}</span>
        <PhoneInput
          country={defaultCountry}
          preferredCountries={preferredCountries}
          enableSearch
          countryCodeEditable={false}
          enableAreaCodes={false}
          value={phone}
          onMount={(_value, data) => setDial((data as { dialCode?: string })?.dialCode || "")}
          onChange={(value, data) => {
            setPhone((value || "").replace(/\D/g, ""));
            setDial((data as { dialCode?: string })?.dialCode || "");
          }}
          inputProps={{ autoComplete: "tel", "aria-label": t("freePreview.phone", "Phone number") }}
          containerClass="!w-full"
          inputClass="!w-full !h-11 !rounded-lg !border-catalogue-border !bg-catalogue-bg !text-catalogue-text-primary !text-sm"
        />
      </div>
      {/* Honeypot: hidden from people, filled by bots. */}
      <div className="sr-only" aria-hidden="true">
        <input type="text" name="company_website" tabIndex={-1} autoComplete="off" value={honeypot} onChange={(e) => setHoneypot(e.target.value)} />
      </div>
      {error && (
        <p role="alert" className="rounded-lg bg-danger-50 px-3 py-2 text-sm text-danger-600">
          {error}
        </p>
      )}
      <button
        type="submit"
        disabled={busy}
        aria-busy={busy || undefined}
        className="h-12 w-full rounded-lg bg-palette-primary font-semibold text-white transition hover:opacity-90 disabled:opacity-60"
      >
        {busy ? t("freePreview.opening", "Opening…") : t("freePreview.openLesson", "Open the lesson")}
      </button>
      <p className="text-center text-xs text-catalogue-text-muted">{t("freePreview.once", "We ask only once. Your number stays with the institute.")}</p>
    </form>
  );
};
