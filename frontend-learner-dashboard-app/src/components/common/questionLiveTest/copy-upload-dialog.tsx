import { useTranslation } from "react-i18next";
import { CloudArrowUp, WarningCircle } from "@phosphor-icons/react";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Progress } from "@/components/ui/progress";
import { MyButton } from "@/components/design-system/button";

/**
 * Where the learner's answer-copy upload stands. The header button alone was
 * too easy to miss: learners could not tell a slow upload from a dead one, a
 * failed upload said nothing, and many uploaded the same copy again.
 */
export type CopyUploadState =
  | { kind: "idle" }
  | { kind: "uploading"; fileName: string; size: number; percent: number }
  | { kind: "failed"; fileName: string };

interface CopyUploadDialogProps {
  state: CopyUploadState;
  onRetry: () => void;
  onChooseAnother: () => void;
  onCancel: () => void;
}

const formatSize = (bytes: number) => {
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
};

export function CopyUploadDialog({
  state,
  onRetry,
  onChooseAnother,
  onCancel,
}: CopyUploadDialogProps) {
  const { t } = useTranslation("questionTest");
  const open = state.kind !== "idle";

  return (
    <AlertDialog
      open={open}
      onOpenChange={(next) => {
        // An upload in flight cannot be dismissed; a failed one closes as Cancel.
        if (!next && state.kind === "failed") onCancel();
      }}
    >
      <AlertDialogContent className="max-w-sm rounded-xl p-6">
        {state.kind === "uploading" && (
          <>
            <AlertDialogHeader className="items-center text-center sm:text-center">
              <span className="mb-1 flex size-12 items-center justify-center rounded-full bg-primary-50">
                <CloudArrowUp
                  size={26}
                  weight="duotone"
                  className="animate-pulse text-primary-500"
                />
              </span>
              <AlertDialogTitle className="text-subtitle font-semibold text-neutral-900">
                {t("navbar.pdf.uploadDialog.uploadingTitle")}
              </AlertDialogTitle>
              <AlertDialogDescription className="text-body text-neutral-600">
                {t("navbar.pdf.uploadDialog.uploadingHint")}
              </AlertDialogDescription>
            </AlertDialogHeader>
            <div className="space-y-2">
              <div className="flex items-baseline justify-between gap-3 text-caption">
                <span className="min-w-0 truncate text-neutral-700">
                  {state.fileName}
                </span>
                <span className="flex-none text-neutral-500">
                  {formatSize(state.size)}
                </span>
              </div>
              <Progress
                value={state.percent}
                aria-label={t("navbar.pdf.uploadDialog.uploadingTitle")}
              />
              <p
                className="text-center text-body font-semibold tabular-nums text-primary-500"
                role="status"
                aria-live="polite"
              >
                {state.percent >= 99
                  ? t("navbar.pdf.uploadDialog.finishing")
                  : `${state.percent}%`}
              </p>
            </div>
          </>
        )}

        {state.kind === "failed" && (
          <>
            <AlertDialogHeader className="items-center text-center sm:text-center">
              <span className="mb-1 flex size-12 items-center justify-center rounded-full bg-danger-50">
                <WarningCircle
                  size={26}
                  weight="duotone"
                  className="text-danger-600"
                />
              </span>
              <AlertDialogTitle className="text-subtitle font-semibold text-neutral-900">
                {t("navbar.pdf.uploadDialog.failedTitle")}
              </AlertDialogTitle>
              <AlertDialogDescription className="text-body text-neutral-600">
                {t("navbar.pdf.uploadDialog.failedDescription")}
              </AlertDialogDescription>
            </AlertDialogHeader>
            <p className="truncate text-center text-caption text-neutral-500">
              {state.fileName}
            </p>
            <AlertDialogFooter className="flex-col gap-2 sm:flex-col sm:space-x-0">
              <MyButton
                buttonType="primary"
                scale="medium"
                className="w-full"
                onClick={onRetry}
              >
                {t("navbar.pdf.uploadDialog.retry")}
              </MyButton>
              <MyButton
                buttonType="secondary"
                scale="medium"
                className="w-full"
                onClick={onChooseAnother}
              >
                {t("navbar.pdf.uploadDialog.chooseAnother")}
              </MyButton>
              <MyButton
                buttonType="text"
                scale="medium"
                className="w-full"
                onClick={onCancel}
              >
                {t("navbar.pdf.uploadDialog.cancel")}
              </MyButton>
            </AlertDialogFooter>
          </>
        )}
      </AlertDialogContent>
    </AlertDialog>
  );
}
