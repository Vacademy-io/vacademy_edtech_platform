import { createPortal } from "react-dom";
import { useTranslation } from "react-i18next";
import { ArrowsOut } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";

/**
 * Covers a proctored test while it is out of fullscreen, so the questions
 * cannot be read beside another window. Sits under the warning dialog (z-50),
 * whose "Return to Test" also goes back to fullscreen.
 */
export const FullscreenRequiredOverlay = ({
  onReturn,
}: {
  /** Must call requestFullscreen directly: browsers allow it only from a click. */
  onReturn: () => void;
}) => {
  const { t } = useTranslation("proctoring");

  return createPortal(
    <div
      role="alertdialog"
      aria-modal="true"
      aria-labelledby="fullscreen-required-title"
      aria-describedby="fullscreen-required-body"
      className="fixed inset-0 z-40 flex items-center justify-center bg-neutral-900/95 p-4"
    >
      <div className="flex w-full max-w-md flex-col items-center gap-4 rounded-xl bg-white p-6 text-center shadow-lg">
        <div className="flex size-12 items-center justify-center rounded-full bg-primary-50 text-primary-500">
          <ArrowsOut size={24} weight="bold" />
        </div>
        <h2
          id="fullscreen-required-title"
          className="text-h3 font-semibold text-neutral-700"
        >
          {t("fullscreen.title")}
        </h2>
        <p id="fullscreen-required-body" className="text-body text-neutral-500">
          {t("fullscreen.body")}
        </p>
        <MyButton
          type="button"
          buttonType="primary"
          scale="large"
          onClick={onReturn}
          autoFocus
        >
          {t("fullscreen.action")}
        </MyButton>
      </div>
    </div>,
    document.body,
  );
};
