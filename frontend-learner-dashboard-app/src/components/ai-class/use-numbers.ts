import { useMemo } from "react";
import { useTranslation } from "react-i18next";

/** Numbers and dates the way the learner's language writes them. */
export function useNumbers() {
  const { i18n } = useTranslation();
  const { language } = i18n;
  return useMemo(() => {
    const plain = new Intl.NumberFormat(language);
    const when = new Intl.DateTimeFormat(language, {
      weekday: "long", day: "numeric", month: "long", hour: "numeric", minute: "2-digit",
    });
    return {
      number: (n: number) => plain.format(n),
      dateTime: (ms: number) => when.format(new Date(ms)),
    };
  }, [language]);
}
