/**
 * Side-by-side quiz translation on the learner's quiz screen: the original on
 * one side and the course's quiz translation on the other (stacked on a phone),
 * plus the button that shows or hides it.
 */
import { Translate } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { translationDir } from "./quiz-translation";

interface ToggleProps {
  label: string;
  visible: boolean;
  onToggle: () => void;
}

export function QuizTranslationToggle({ label, visible, onToggle }: ToggleProps) {
  const { t } = useTranslation("libraryCommonB");
  return (
    <button
      type="button"
      onClick={onToggle}
      aria-pressed={visible}
      className="inline-flex items-center gap-1.5 rounded-md border border-primary-200 bg-white px-2.5 py-1 text-xs font-medium text-primary-500 hover:bg-primary-50 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
    >
      <Translate size={14} weight="bold" aria-hidden="true" />
      {visible
        ? t("quizViewer.translation.hide", { language: label })
        : t("quizViewer.translation.show", { language: label })}
    </button>
  );
}

interface SideBySideProps {
  /** The original, already rendered (math and all). */
  originalHtml: string;
  /** The translation, already rendered; null shows the original alone. */
  translationHtml: string | null;
  locale: string | null;
  label: string | null;
  originalClassName?: string;
}

/** Original and translation in two columns from tablet width up, one under the other on a phone. */
export function QuizSideBySide({
  originalHtml,
  translationHtml,
  locale,
  label,
  originalClassName = "",
}: SideBySideProps) {
  if (!translationHtml) {
    return (
      <div className={`rich-text-content ${originalClassName}`} dangerouslySetInnerHTML={{ __html: originalHtml }} />
    );
  }
  return (
    <div className="grid grid-cols-1 gap-3 md:grid-cols-2" data-testid="quiz-side-by-side">
      <div className={`rich-text-content min-w-0 ${originalClassName}`} dangerouslySetInnerHTML={{ __html: originalHtml }} />
      <div
        className="min-w-0 rounded-md border border-primary-100 bg-primary-50 p-3"
        lang={locale ?? undefined}
        dir={translationDir(locale)}
        data-testid="quiz-translation"
      >
        {label && <p className="mb-1 text-xs font-semibold uppercase tracking-wide text-primary-500">{label}</p>}
        <div
          className="rich-text-content text-sm leading-relaxed text-gray-700"
          dangerouslySetInnerHTML={{ __html: translationHtml }}
        />
      </div>
    </div>
  );
}

/** The translation of one option, under its original text. Every HTML here is already cleaned by the caller. */
export function QuizOptionTranslation({ html, locale }: { html: string | null; locale: string | null }) {
  if (!html) return null;
  return (
    <div
      className="rich-text-content mt-1 text-xs leading-snug text-gray-500"
      lang={locale ?? undefined}
      dir={translationDir(locale)}
      data-testid="quiz-option-translation"
      dangerouslySetInnerHTML={{ __html: html }}
    />
  );
}
