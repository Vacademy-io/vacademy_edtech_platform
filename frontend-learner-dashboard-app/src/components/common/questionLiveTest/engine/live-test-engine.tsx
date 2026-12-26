import { useMemo, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogAction,
} from "@/components/ui/alert-dialog";
import { SubmitModal } from "@/components/modals/submit-modal";
import { TimesUpModal } from "@/components/modals/times-up-modal";
import { FullscreenRequiredOverlay } from "@/components/common/proctoring/FullscreenRequiredOverlay";
import { useAssessmentStore } from "@/stores/assessment-store";
import { useAttemptContext } from "./attempt-storage";
import { useAttemptAutosave } from "./use-attempt-autosave";
import { useExamClock } from "./use-exam-clock";
import { useManualPaperDefaultScreen } from "./use-manual-paper-default-screen";
import { useMarkOpenQuestionVisited } from "./use-mark-open-question-visited";
import { useLiveTestController } from "./use-live-test-controller";
import { useQuestionNavigation } from "./use-question-navigation";
import {
  LiveTestEngineContext,
  type LiveTestEngineValue,
} from "./live-test-engine-context";

/**
 * The exam engine: resume and autosave, every clock, submit and auto-submit,
 * proctoring and the exit guards, and the modals they open. Mounted once
 * around the exam layout, which only draws and reads this through
 * `useLiveTestEngine()`.
 */
export interface SubmitDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onConfirm: () => Promise<void> | void;
}

export function LiveTestEngine({
  children,
  renderSubmitDialog,
}: {
  children: ReactNode;
  /**
   * The layout's own submit confirmation (the console's Exam Summary). The
   * default layout uses the standard submit dialog. Either way the engine
   * owns the submit itself.
   */
  renderSubmitDialog?: (props: SubmitDialogProps) => ReactNode;
}) {
  const { t } = useTranslation("questionTest");
  const attempt = useAttemptContext();
  // Order matters: the clock's interval must be registered before the
  // autosave intervals, as it was when the clock lived in the navbar (a child
  // effect, so it ran first). When both fire in the same second, the saves
  // must read the already-decremented time, or a LIVE save with 1 s left goes
  // out alongside the time-up submit.
  useExamClock({ playMode: attempt.playMode });
  const retrySave = useAttemptAutosave({ playMode: attempt.playMode });
  const controller = useLiveTestController({
    playMode: attempt.playMode,
    evaluationType: attempt.evaluationType,
    instituteId: attempt.instituteId,
    assessmentName: attempt.assessmentName,
    resultType: attempt.resultType,
  });
  const navigation = useQuestionNavigation({ playMode: attempt.playMode });
  const hasAssessment = useAssessmentStore((s) => Boolean(s.assessment));
  useManualPaperDefaultScreen(attempt.evaluationType);
  useMarkOpenQuestionVisited();
  const tabSwitchCount = useAssessmentStore((s) => s.tabSwitchCount);

  const { setShowSubmitModal } = controller;
  const value = useMemo<LiveTestEngineValue>(
    () => ({
      ...attempt,
      openSubmitModal: () => setShowSubmitModal(true),
      retrySave,
      navigation,
    }),
    [attempt, setShowSubmitModal, retrySave, navigation],
  );

  return (
    <LiveTestEngineContext.Provider value={value}>
      {children}

      {/* The modals wait for the assessment, as they did inside the header. */}
      {hasAssessment && (
        <>
          {renderSubmitDialog ? (
            renderSubmitDialog({
              open: controller.showSubmitModal,
              onOpenChange: controller.setShowSubmitModal,
              onConfirm: controller.handleSubmit,
            })
          ) : (
            <SubmitModal
              open={controller.showSubmitModal}
              onOpenChange={controller.setShowSubmitModal}
              onConfirm={controller.handleSubmit}
            />
          )}

          {controller.needsFullscreen ? (
            <FullscreenRequiredOverlay onReturn={controller.enterFullscreen} />
          ) : null}

          <TimesUpModal
            open={controller.showTimesUpModal}
            onOpenChange={controller.setShowTimesUpModal}
            onFinish={controller.handleSubmit}
          />

          {attempt.evaluationType !== "MANUAL" ? (
            <AlertDialog
              open={controller.showWarningModal}
              onOpenChange={controller.setShowWarningModal}
            >
              <AlertDialogContent>
                <AlertDialogDescription>
                  {t("common.tabSwitchWarning", { count: tabSwitchCount })}
                </AlertDialogDescription>
                <AlertDialogAction onClick={controller.returnToTest}>
                  {t("common.returnToTest")}
                </AlertDialogAction>
              </AlertDialogContent>
            </AlertDialog>
          ) : null}

          {/* Back pressed during a live test. Deliberately offers no way out
              except returning to the test or the normal Submit flow: an
              accidental back press must not end the attempt or drop the
              learner on the dashboard. */}
          <AlertDialog
            open={controller.showExitWarningModal}
            onOpenChange={controller.setShowExitWarningModal}
          >
            <AlertDialogContent>
              <AlertDialogDescription>
                {t("navbar.exitWarning.description")}
              </AlertDialogDescription>
              <AlertDialogAction
                onClick={() => controller.setShowExitWarningModal(false)}
              >
                {t("common.returnToTest")}
              </AlertDialogAction>
            </AlertDialogContent>
          </AlertDialog>
        </>
      )}
    </LiveTestEngineContext.Provider>
  );
}
