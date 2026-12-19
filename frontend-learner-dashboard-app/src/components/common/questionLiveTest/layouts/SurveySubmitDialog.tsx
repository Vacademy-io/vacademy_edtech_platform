import { useState } from "react";
import { useTranslation } from "react-i18next";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { useAssessmentStore } from "@/stores/assessment-store";
import type { SubmitDialogProps } from "../engine/live-test-engine";

/** "Submit survey?" — plain wording, no question-status table like an exam's. */
export function SurveySubmitDialog({ open, onOpenChange, onConfirm }: SubmitDialogProps) {
  const { t } = useTranslation("questionTest");
  const [busy, setBusy] = useState(false);
  const sections = useAssessmentStore((s) => s.assessment?.section_dtos ?? []);
  const answers = useAssessmentStore((s) => s.answers);

  const all = sections.flatMap((s) => s.question_preview_dto_list ?? []);
  const answered = all.filter((q) =>
    (answers[q.question_id] ?? []).some((a) => a.trim().length > 0),
  ).length;
  const skipped = all.length - answered;

  const confirm = async () => {
    setBusy(true);
    try {
      await onConfirm();
      onOpenChange(false);
    } catch (error) {
      console.error("Survey submit error:", error);
      setBusy(false);
    }
  };

  return (
    <AlertDialog open={open}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{t("survey.confirmTitle")}</AlertDialogTitle>
          <AlertDialogDescription>
            {skipped > 0
              ? t("survey.confirmSkipped", { count: skipped })
              : t("survey.confirmAll")}
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel disabled={busy} onClick={() => onOpenChange(false)}>
            {t("survey.keepEditing")}
          </AlertDialogCancel>
          <AlertDialogAction disabled={busy} onClick={confirm}>
            {busy ? t("survey.submitting") : t("survey.submit")}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
