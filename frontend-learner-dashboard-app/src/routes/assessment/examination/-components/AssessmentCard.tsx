import { Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { MyButton } from "@/components/design-system/button";
import { useNavigate } from "@tanstack/react-router";
import { assessmentTypes, Assessment } from "@/types/assessment";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from "@/components/ui/dialog";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogHeader,
  AlertDialogFooter,
  AlertDialogTitle,
  AlertDialogDescription,
} from "@/components/ui/alert-dialog";
import { useEffect, useState } from "react";
import { restartAssessment } from "../-utils.ts/useFetchRestartAssessment";
import {
  storeAssessmentInfo,
  fetchPreviewData,
} from "../-utils.ts/useFetchAssessment";
import { formatDuration } from "@/constants/helper";
import {
  formatCountdown,
  formatDate,
  formatDateTime,
} from "@/lib/format-date";
import { toast } from "sonner";
import {
  CheckCircle,
  Timer,
  WarningCircle,
  HourglassMedium,
  XCircle,
} from "@phosphor-icons/react";
import {
  canShowLatestAttemptReport,
  hasSubmittedManualTest,
  isResultHeld,
  surveyCardState,
} from "../-utils/survey-card-state";
import { summarizeAttempts } from "../-utils/attempt-limit";
import { hasNoExpiry, toUtcDate } from "@/utils/assessment-window";
import { cn } from "@/lib/utils";
import { VIVID_CARD } from "@/components/design-system/play/tones";
import { useTranslation } from "react-i18next";
import { openStudentReport } from "@/services/student-report-routing";

/** Re-render on an interval so countdown chips stay current. */
function useNow(enabled: boolean, intervalMs = 30_000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return;
    const id = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(id);
  }, [enabled, intervalMs]);
  return now;
}

const PLAY_MODE_KEYS: Record<string, string> = {
  EXAM: "card.playMode.exam",
  MOCK: "card.playMode.mock",
  PRACTICE: "card.playMode.practice",
  SURVEY: "card.playMode.survey",
  MANUAL_UPLOAD_EXAM: "card.playMode.offlineExam",
};

interface AssessmentProps {
  assessmentInfo: Assessment;
  assessmentType: assessmentTypes;
  assessment_types: string;
}

const ONE_DAY_MS = 24 * 60 * 60 * 1000;

export const AssessmentCard = ({
  assessmentInfo,
  assessmentType,
  assessment_types,
}: AssessmentProps) => {
  const { t } = useTranslation("assessment");
  const playModeLabel = (mode: string) =>
    t(PLAY_MODE_KEYS[mode] ?? "", { defaultValue: mode });
  const navigate = useNavigate();
  const [showPopup, setShowPopup] = useState(false);
  const [showRestartDialog, setShowRestartDialog] = useState(false);
  const [openingReport, setOpeningReport] = useState(false);
  const [showSurveyConfirmDialog, setShowSurveyConfirmDialog] = useState(false);
  const [isRestarting, setIsRestarting] = useState(false);
  const [showReattemptConfirm, setShowReattemptConfirm] = useState(false);

  // Helper to safely close dialogs
  const handleClosePopup = () => setShowPopup(false);
  const handleCloseRestartDialog = () => setShowRestartDialog(false);
  const handleCloseSurveyConfirmDialog = () =>
    setShowSurveyConfirmDialog(false);

  const handleSurveyConfirm = async () => {
    try {
      // fetchPreviewData surfaces its own error toast and resolves to undefined
      // on failure (it never throws), so only navigate when the preview loaded —
      // otherwise we'd drop the user into an empty LearnerLiveTest screen.
      const response = await fetchPreviewData(
        assessmentInfo.assessment_id,
        assessmentInfo.batch_id || assessmentInfo.package_session_id,
      );
      if (response) {
        navigate({
          to: `/assessment/examination/${assessmentInfo.assessment_id}/LearnerLiveTest`,
        });
      }
    } catch (error) {
      console.error("Error fetching survey data:", error);
      toast.error(t("card.toast.surveyStartFailed"));
    }
    setShowSurveyConfirmDialog(false);
  };

  const handleAction = async (reattemptConfirmed = false) => {
    // If attempting to resume. A PREVIEW attempt was never actually started
    // (start was never called), so the backend's restart endpoint rejects it —
    // only a LIVE attempt is resumable.
    if (assessmentInfo?.recent_attempt_status === "LIVE") {
      setShowRestartDialog(true);
      return;
    }

    // Check attempts logic
    const isEndedOrNull =
      assessmentInfo.recent_attempt_status === "ENDED" ||
      assessmentInfo.recent_attempt_status === null;

    if (isEndedOrNull) {
      const maxAttempts =
        assessmentInfo.user_attempts !== null && assessmentInfo.user_attempts !== 0
          ? assessmentInfo.user_attempts
          : (assessmentInfo.assessment_attempts ?? 1);
      const usedAttempts = assessmentInfo.created_attempts ?? 0;

      if (maxAttempts > usedAttempts) {
        // The paper is already with the teacher: ask before a fresh attempt,
        // which would need everything answered and uploaded all over again.
        if (
          !reattemptConfirmed &&
          hasSubmittedManualTest(assessmentInfo, usedAttempts)
        ) {
          setShowReattemptConfirm(true);
          return;
        }
        // Await the write so InstructionID_and_AboutID is persisted before the
        // InstructionPage mounts and reads it — otherwise the first load reads
        // a null key and crashes (works only after a refresh).
        await storeAssessmentInfo(assessmentInfo);

        if (assessmentInfo.play_mode === "SURVEY") {
          setShowSurveyConfirmDialog(true);
        } else {
          navigate({
            to: `/assessment/examination/${assessmentInfo.assessment_id}`,
          });
        }
      } else {
        // Attempts exhausted, do nothing (button should be disabled anyway)
        return;
      }
    } else {
      // Normal start. Await the write (see note above) so the InstructionPage
      // never reads InstructionID_and_AboutID before it has been persisted.
      await storeAssessmentInfo(assessmentInfo);
      if (assessmentInfo.play_mode === "SURVEY") {
        setShowSurveyConfirmDialog(true);
      } else {
        navigate({
          to: `/assessment/examination/${assessmentInfo.assessment_id}`,
        });
      }
    }
  };

  const handleRestartAssessment = async () => {
    setIsRestarting(true);
    try {
      await storeAssessmentInfo(assessmentInfo);
      const isRestarted = await restartAssessment(
        assessmentInfo.assessment_id,
        assessmentInfo.last_attempt_id ?? "",
      );

      if (isRestarted) {
        navigate({
          to: `/assessment/examination/${assessmentInfo.assessment_id}/LearnerLiveTest`,
          replace: true,
        });
      } else {
        toast.error(t("card.toast.resumeFailed"));
      }
    } catch (error) {
      console.error("Error in handleRestartAssessment:", error);
      toast.error(t("card.toast.resumeError"));
    } finally {
      setIsRestarting(false);
      setShowRestartDialog(false);
    }
  };

  const isResume = assessmentInfo?.recent_attempt_status === "LIVE";

  const attemptsExhausted = (() => {
    if (isResume) return false;
    const isEndedOrNull =
      assessmentInfo.recent_attempt_status === "ENDED" ||
      assessmentInfo.recent_attempt_status === null;
    if (!isEndedOrNull) return false;
    const maxAttempts =
      assessmentInfo.user_attempts !== null && assessmentInfo.user_attempts !== 0
        ? assessmentInfo.user_attempts
        : (assessmentInfo.assessment_attempts ?? 1);
    const usedAttempts = assessmentInfo.created_attempts ?? 0;
    return maxAttempts <= usedAttempts;
  })();

  // Determine button label
  const getButtonLabel = () => {
    if (isResume) return t("card.button.resume");
    if (attemptsExhausted) return t("card.button.ended");
    if (
      hasSubmittedManualTest(assessmentInfo, assessmentInfo.created_attempts ?? 0)
    ) {
      return t("card.button.attemptAgain");
    }
    if (assessmentInfo.play_mode === "SURVEY") return t("card.button.startSurvey");
    if (["PRACTICE", "MOCK"].includes(assessmentInfo.play_mode)) return t("card.button.start");
    return t("card.button.joinNow");
  };

  const buttonLabel = getButtonLabel();
  const isButtonDisabled = () => attemptsExhausted;

  const isPractice = assessmentInfo.play_mode === "PRACTICE";
  const isMock = assessmentInfo.play_mode === "MOCK";
  const isLive = assessmentType === assessmentTypes.LIVE;
  const isUpcoming = assessmentType === assessmentTypes.UPCOMING;
  const isPast = assessmentType === assessmentTypes.PAST;
  // Loud "live" treatment only for scheduled modes; practice and mocks stay quiet.
  const isLoudLive = isLive && !isPractice && !isMock;

  const startDate = toUtcDate(assessmentInfo.bound_start_time);
  const endDate = toUtcDate(assessmentInfo.bound_end_time);
  const noExpiry = hasNoExpiry(endDate);

  const now = useNow((isLoudLive && !noExpiry) || isUpcoming);
  const msToClose = endDate ? endDate.getTime() - now : null;
  const msToStart = startDate ? startDate.getTime() - now : null;
  const showCloseCountdown =
    isLoudLive && !noExpiry && msToClose !== null && msToClose > 0;
  const showStartCountdown =
    isUpcoming && msToStart !== null && msToStart > 0 && msToStart < ONE_DAY_MS;

  const usedAttempts = assessmentInfo.created_attempts ?? 0;
  // Show the SAME max the exhaustion gate uses (per-user `user_attempts` when
  // set, else the assessment default). Previously this line always showed
  // `assessment_attempts`, so a card could read "Attempt 2 of 5" while the
  // button was disabled to "ENDED" because the real per-user limit was 2.
  const maxAttempts =
    assessmentInfo.user_attempts !== null && assessmentInfo.user_attempts !== 0
      ? assessmentInfo.user_attempts
      : (assessmentInfo.assessment_attempts ?? 0);

  // A teacher-checked test the learner has already sent in: say so on the
  // card, so a learner who is unsure does not start over just to upload again.
  const manualSubmitted =
    isLive && hasSubmittedManualTest(assessmentInfo, usedAttempts);
  const beingChecked = manualSubmitted && isResultHeld(assessmentInfo);
  const reattemptSummary = summarizeAttempts(usedAttempts, maxAttempts);
  const reattemptDescription =
    reattemptSummary?.kind === "used"
      ? t("card.dialog.reattemptSubmitted.descriptionCounted", {
          next: reattemptSummary.used + 1,
          max: reattemptSummary.max,
        })
      : t("card.dialog.reattemptSubmitted.description");

  const showPlayModeChip = assessment_types === "ASSESSMENT";
  // A survey is filled once, like a form: no "attempts used" or "not attempted".
  const isSurvey = assessmentInfo.play_mode === "SURVEY";

  // One quiet metadata line per card instead of a grid of colored info tiles.
  const metaParts: string[] = [];
  if (isUpcoming && startDate) {
    metaParts.push(t("card.meta.starts", { date: formatDateTime(startDate) }));
  }
  if (isLoudLive && !noExpiry && endDate) {
    metaParts.push(t("card.meta.closes", { date: formatDateTime(endDate) }));
  }
  if (isMock) {
    metaParts.push(
      noExpiry || !endDate
        ? t("card.meta.noExpiry")
        : t("card.meta.validTill", { date: formatDateTime(endDate) }),
    );
  }
  if (assessmentInfo.duration && assessmentInfo.play_mode !== "SURVEY") {
    metaParts.push(formatDuration(assessmentInfo.duration * 60));
  }
  if (isLive && !isSurvey) {
    const attempts = summarizeAttempts(usedAttempts, maxAttempts);
    if (attempts?.kind === "unlimited") {
      metaParts.push(t("card.meta.unlimitedAttempts"));
    } else if (attempts?.kind === "unused") {
      metaParts.push(t("card.meta.attemptsAllowed", { count: attempts.max }));
    } else if (attempts?.kind === "used") {
      metaParts.push(
        t("card.meta.attemptsUsed", { used: attempts.used, max: attempts.max }),
      );
    }
  }

  const { canShowReport, resultsPending, surveySubmitted } = surveyCardState(
    assessmentInfo,
    isPast,
    usedAttempts
  );
  // Past assessments the learner never actually sat (no LIVE/ENDED attempt) now
  // reach this list too. There is no report to link, so label the row instead of
  // leaving it bare.
  const notAttempted = isPast && usedAttempts === 0;
  const isManualEvaluation =
    (assessmentInfo.evaluation_type || "").toUpperCase() === "MANUAL";
  // A live test that can be taken again keeps its start button; a finished
  // attempt's report sits next to it.
  const showLatestReport =
    isLive && canShowLatestAttemptReport(assessmentInfo, usedAttempts);

  const handleShowReport = async (e: { stopPropagation: () => void }) => {
    e.stopPropagation();
    // One report: the AI report once it exists, otherwise the normal one.
    setOpeningReport(true);
    try {
      await openStudentReport(navigate as never, {
        assessmentId: assessmentInfo.assessment_id,
        assessmentName: assessmentInfo.name ?? "",
        attemptId: assessmentInfo.last_attempt_id ?? "",
        evaluationType: isManualEvaluation ? "MANUAL" : undefined,
      });
    } finally {
      setOpeningReport(false);
    }
  };

  return (
    <>
      <Card
        data-tone={isLoudLive ? "coral" : "grape"}
        className={cn(
          "w-full overflow-hidden transition-shadow duration-200",
          // Play: the shared card (white comes from Card itself; naming it
          // here would hand the live card's red edge to the hairline rule).
          "[.ui-play_&]:rounded-play-card [.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:shadow-play-card",
          isLoudLive
            ? cn(
                "border-danger-200 shadow-sm hover:shadow-md",
                // Default look: every card floats without a drawn edge, a live
                // test included; its "Live now" pill is what says it is live.
                "dflt:border-transparent",
                "[.ui-play_&]:border-play-danger",
                "[.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300",
              )
            : "hover:shadow-sm",
          isPast && "shadow-none",
          // Play proper: a test that is open or coming up is a tinted card
          // (coral while it is live, grape otherwise); a past one stays white.
          !isPast && cn(VIVID_CARD, "vivid:hover:shadow-play-lip-tone"),
        )}
      >
        {/* ---------- PAST: collapsed row ---------- */}
        {isPast ? (
          <div className="flex flex-col gap-stack px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-5">
            <div className="min-w-0">
              <p className="line-clamp-1 text-body font-semibold text-foreground [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink">
                {assessmentInfo.name}
              </p>
              <p className="mt-0.5 text-caption text-muted-foreground">
                {showPlayModeChip && `${playModeLabel(assessmentInfo.play_mode)} · `}
                {endDate && !noExpiry
                  ? t("card.meta.endedOn", { date: formatDate(endDate) })
                  : t("card.button.ended")}
              </p>
            </div>

            <div className="flex shrink-0 flex-col gap-2 sm:flex-row sm:items-center">
              {canShowReport && (
                <MyButton
                  buttonType="secondary"
                  scale="medium"
                  className="min-h-11 w-full sm:min-h-9 sm:w-auto"
                  disable={openingReport}
                  onClick={handleShowReport}
                >
                  {t("card.button.showReport")}
                </MyButton>
              )}
              {resultsPending && (
                <span className="inline-flex w-fit items-center gap-1.5 rounded-full border border-warning-200 bg-warning-50 px-2.5 py-1 text-caption font-medium text-warning-700">
                  <HourglassMedium size={14} aria-hidden="true" />
                  {t("card.meta.resultsPending")}
                </span>
              )}
              {surveySubmitted && (
                <span className="inline-flex w-fit items-center gap-1.5 rounded-full border border-success-200 bg-success-50 px-2.5 py-1 text-caption font-medium text-success-700">
                  <CheckCircle size={14} aria-hidden="true" />
                  {t("card.meta.surveySubmitted")}
                </span>
              )}
              {notAttempted && (
                <span className="inline-flex w-fit items-center gap-1.5 rounded-full border border-border bg-muted px-2.5 py-1 text-caption font-medium text-muted-foreground">
                  <XCircle size={14} aria-hidden="true" />
                  {isSurvey
                    ? t("card.meta.surveyNotSubmitted")
                    : t("card.meta.notAttempted")}
                </span>
              )}
            </div>
          </div>
        ) : (
          /* ---------- LIVE / UPCOMING / PRACTICE / MOCK ---------- */
          <div className="flex flex-col gap-stack p-4 sm:p-5 corp:sm:flex-row dflt:sm:flex-row corp:sm:flex-wrap dflt:sm:flex-wrap corp:sm:items-center dflt:sm:items-center corp:sm:gap-x-6 dflt:sm:gap-x-6 corp:sm:gap-y-2.5 dflt:sm:gap-y-2.5">
            {(isLoudLive || showStartCountdown || showPlayModeChip) && (
            <div className="flex flex-wrap items-center gap-2 corp:sm:w-full dflt:sm:w-full">
              {isLoudLive && (
                <span className="inline-flex items-center gap-1.5 rounded-full border border-danger-200 bg-danger-50 px-2.5 py-0.5 text-caption font-semibold text-danger-600 [.ui-play_&]:border-transparent [.ui-play_&]:bg-play-danger [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide [.ui-play_&]:text-white">
                  <span className="relative flex size-2" aria-hidden="true">
                    <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-danger-400 opacity-75 [.ui-play_&]:bg-white/70" />
                    <span className="relative inline-flex size-2 rounded-full bg-danger-500 [.ui-play_&]:bg-white" />
                  </span>
                  {t("card.meta.liveNow")}
                </span>
              )}
              {showCloseCountdown && msToClose !== null && (
                <span className="inline-flex items-center gap-1 rounded-full bg-danger-50 px-2.5 py-0.5 text-caption font-medium tabular-nums text-danger-600 vivid:bg-white vivid:font-bold vivid:text-play-tone-ink">
                  <Timer size={14} aria-hidden="true" />
                  {t("card.meta.closesIn", { time: formatCountdown(msToClose) })}
                </span>
              )}
              {showStartCountdown && msToStart !== null && (
                <span className="inline-flex items-center gap-1 rounded-full bg-primary-50 px-2.5 py-0.5 text-caption font-medium tabular-nums text-primary-500 [.ui-play_&]:bg-play-gold-soft [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink vivid:bg-white vivid:text-play-tone-ink">
                  <Timer size={14} aria-hidden="true" />
                  {t("card.meta.startsIn", { time: formatCountdown(msToStart) })}
                </span>
              )}
              {showPlayModeChip && !isLoudLive && (
                <span
                  className={cn(
                    "inline-flex items-center rounded-full border border-border bg-muted px-2.5 py-0.5 text-caption font-medium text-muted-foreground",
                    "[.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink",
                    isPractice &&
                      "[.ui-play_&]:border-transparent [.ui-play_&]:bg-play-gold-soft",
                    "vivid:border-play-tone-line vivid:bg-white vivid:text-play-tone-ink",
                  )}
                >
                  {playModeLabel(assessmentInfo.play_mode)}
                </span>
              )}
              {showPlayModeChip && isLoudLive && (
                <span
                  className={cn(
                    "ms-auto inline-flex items-center rounded-full border border-border bg-muted px-2.5 py-0.5 text-caption font-medium text-muted-foreground",
                    "[.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink",
                    "vivid:border-play-tone-line vivid:text-play-tone-ink",
                  )}
                >
                  {playModeLabel(assessmentInfo.play_mode)}
                </span>
              )}
            </div>
            )}

            <div className="min-w-0 corp:sm:flex-1 dflt:sm:flex-1">
              <h3
                className={cn(
                  "line-clamp-2 font-semibold leading-snug text-foreground corp:text-base [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink",
                  isLoudLive ? "text-title" : "text-subtitle",
                )}
              >
                {assessmentInfo.name}
              </h3>
              {metaParts.length > 0 && (
                <p className="mt-1 text-caption text-muted-foreground">
                  {metaParts.join(" · ")}
                </p>
              )}
              {manualSubmitted && (
                <span className="mt-2 inline-flex w-fit items-center gap-1.5 rounded-full border border-success-200 bg-success-50 px-2.5 py-1 text-caption font-medium text-success-700">
                  <CheckCircle size={14} weight="fill" aria-hidden="true" />
                  {beingChecked
                    ? t("card.meta.submittedBeingChecked")
                    : t("card.meta.submitted")}
                </span>
              )}
            </div>

            {isLive && (
              <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:self-end corp:sm:self-center dflt:sm:self-center">
              {showLatestReport && (
                <MyButton
                  buttonType="secondary"
                  scale="medium"
                  className="min-h-11 w-full sm:w-auto corp:sm:min-h-9 dflt:sm:min-h-9"
                  disable={openingReport}
                  onClick={handleShowReport}
                >
                  {t("card.button.showReport")}
                </MyButton>
              )}
              <MyButton
                buttonType={isLoudLive ? "primary" : "secondary"}
                scale="medium"
                disable={isButtonDisabled()}
                className={cn(
                  "min-h-11 w-full font-semibold sm:w-auto sm:self-end corp:font-medium corp:sm:min-h-9 dflt:sm:min-h-9 corp:sm:self-center dflt:sm:self-center",
                  // Play mode: the live Join CTA SHOUTS — press grammar on danger.
                  isLoudLive &&
                    !attemptsExhausted &&
                    cn(
                      "[.ui-play_&]:min-h-12 [.ui-play_&]:rounded-play-btn [.ui-play_&]:border-0",
                      "[.ui-play_&]:bg-play-danger [.ui-play_&]:hover:bg-play-danger",
                      "[.ui-play_&]:text-body [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide [.ui-play_&]:text-white",
                      "[.ui-play_&]:shadow-play-2d-danger [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:shadow-none",
                    ),
                )}
                onClick={(e) => {
                  e.stopPropagation();
                  handleAction();
                }}
              >
                {buttonLabel}
              </MyButton>
              </div>
            )}
          </div>
        )}
      </Card>

      {/* Pop-up for Upcoming Tests */}
      <Dialog open={showPopup} onOpenChange={handleClosePopup}>
        <DialogContent className="max-w-sm rounded-lg p-6">
          <DialogHeader className="space-y-2">
            <div className="flex items-center gap-2">
              <div className="rounded-full bg-warning-50 p-2">
                <WarningCircle className="size-5 text-warning-600" />
              </div>
              <DialogTitle className="text-lg font-semibold">
                {t("card.dialog.unavailable.title")}
              </DialogTitle>
            </div>
            <DialogDescription className="pt-1 text-muted-foreground">
              {t("card.dialog.unavailable.description")}
            </DialogDescription>
          </DialogHeader>
        </DialogContent>
      </Dialog>

      {/* Resume Confirmation Dialog */}
      <AlertDialog
        open={showRestartDialog}
        onOpenChange={handleCloseRestartDialog}
      >
        <AlertDialogContent className="max-w-sm rounded-lg p-6">
          <AlertDialogHeader>
            <AlertDialogTitle className="text-xl">
              {t("card.dialog.resume.title")}
            </AlertDialogTitle>
            <AlertDialogDescription className="text-muted-foreground">
              {t("card.dialog.resume.description")}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter className="mt-4 gap-3 sm:gap-2">
            <Button variant="ghost" onClick={handleCloseRestartDialog}>
              {t("card.common.cancel")}
            </Button>
            <Button onClick={handleRestartAssessment} disabled={isRestarting}>
              {isRestarting ? t("card.dialog.resume.resuming") : t("card.button.resume")}
            </Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      {/* New attempt on a teacher-checked test already submitted */}
      <AlertDialog
        open={showReattemptConfirm}
        onOpenChange={setShowReattemptConfirm}
      >
        <AlertDialogContent className="max-w-sm rounded-lg p-6">
          <AlertDialogHeader>
            <AlertDialogTitle className="text-title">
              {t("card.dialog.reattemptSubmitted.title")}
            </AlertDialogTitle>
            <AlertDialogDescription className="text-muted-foreground">
              {reattemptDescription}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter className="mt-4 gap-3 sm:gap-2">
            <Button
              variant="ghost"
              onClick={() => setShowReattemptConfirm(false)}
            >
              {t("card.dialog.reattemptSubmitted.keep")}
            </Button>
            <Button
              onClick={() => {
                setShowReattemptConfirm(false);
                void handleAction(true);
              }}
            >
              {t("card.dialog.reattemptSubmitted.start")}
            </Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      {/* Survey Confirmation Dialog */}
      <AlertDialog
        open={showSurveyConfirmDialog}
        onOpenChange={handleCloseSurveyConfirmDialog}
      >
        <AlertDialogContent className="max-w-sm rounded-lg p-6">
          <AlertDialogHeader>
            <AlertDialogTitle className="text-xl">
              {t("card.dialog.survey.title")}
            </AlertDialogTitle>
            <AlertDialogDescription className="text-muted-foreground">
              {t("card.dialog.survey.description")}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter className="mt-4 gap-3 sm:gap-2">
            <Button variant="ghost" onClick={handleCloseSurveyConfirmDialog}>
              {t("card.common.cancel")}
            </Button>
            <Button onClick={handleSurveyConfirm}>{t("card.dialog.survey.title")}</Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
};
