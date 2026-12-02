import { ArrowCounterClockwise, CheckCircle, ChalkboardTeacher, WarningCircle } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { MyButton } from "@/components/design-system/button";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import type { TutorAiResult, TutorAiSession } from "@/services/tutor-api";

interface AiSessionResultPanelProps {
  ai: TutorAiSession;
  /** `loading` while the result of an attempt that ended early is fetched. */
  state: "loading" | "ready" | "error";
  result: TutorAiResult | null;
  /** Why the attempt stopped, when it was not the learner or the last question (time limit, idle). */
  reason?: string;
  /** Fetch the result again (shown with the error state). */
  onReload: () => void;
  /** Start a fresh attempt on the same slide; omitted when none remain. */
  onTryAgain?: () => void;
  onBack: () => void;
  backLabel: string;
}

/** Attempts still open after this one; null when the teacher set no limit. */
export const aiAttemptsLeft = (ai: TutorAiSession): number | null =>
  ai.max_attempts > 0 ? Math.max(0, ai.max_attempts - ai.attempt_no) : null;

/**
 * The end of an AI session attempt, in place of the lesson's "Slide complete" strip:
 * the score, whether it passed, how much was answered, and what the learner can do next.
 */
export const AiSessionResultPanel: React.FC<AiSessionResultPanelProps> = ({
  ai, state, result, reason, onReload, onTryAgain, onBack, backLabel,
}) => {
  const left = aiAttemptsLeft(ai);
  const scored = result?.scored ?? ai.scored;
  const passMark = result?.pass_mark ?? ai.pass_mark;
  const passed = result?.passed === true;

  return (
    <section
      aria-live="polite"
      className="flex h-full min-h-0 flex-col items-center justify-center overflow-y-auto rounded-2xl border border-border bg-card p-card-lg text-center"
    >
      <span className="flex size-12 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500">
        <ChalkboardTeacher size={24} weight="duotone" aria-hidden />
      </span>
      <p className="mt-3 text-caption font-medium uppercase tracking-wide text-muted-foreground">{ai.mode_label}</p>
      {reason && <p className="mt-1 text-body text-muted-foreground">{reason}</p>}

      {state === "loading" && (
        <div className="mt-4 flex flex-col items-center gap-3" aria-busy="true">
          <Skeleton className="h-10 w-24" />
          <Skeleton className="h-4 w-40" />
          <p className="text-body text-muted-foreground">Getting your result…</p>
        </div>
      )}

      {state === "error" && (
        <div className="mt-4 flex flex-col items-center gap-3" role="alert">
          <p className="flex items-center gap-1.5 text-body text-danger-700">
            <WarningCircle className="size-4 shrink-0" aria-hidden /> Your result could not be loaded.
          </p>
          <MyButton type="button" buttonType="secondary" scale="medium" onClick={onReload}>
            Try loading it again
          </MyButton>
        </div>
      )}

      {state === "ready" && (
        <div className="mt-4 flex flex-col items-center gap-2">
          {result ? (
            <>
              <p className="text-h1 font-bold tabular-nums text-foreground">{Math.round(result.score)}%</p>
              {!scored ? (
                <p className="text-subtitle font-semibold text-foreground">Practice complete</p>
              ) : (
                <Badge
                  variant="outline"
                  className={cn(
                    passed ? "border-success-200 bg-success-50 text-success-700" : "border-warning-200 bg-warning-50 text-warning-700",
                  )}
                >
                  {passed && <CheckCircle className="size-3.5" weight="fill" aria-hidden />}
                  {passed ? "Passed" : `Not passed yet${typeof passMark === "number" ? ` — pass mark ${passMark}%` : ""}`}
                </Badge>
              )}
              {result.steps > 0 && (
                <p className="text-body text-muted-foreground">
                  {result.answered} of {result.steps} questions answered
                </p>
              )}
            </>
          ) : (
            <p className="text-subtitle font-semibold text-foreground">This attempt has ended.</p>
          )}
          {left !== null && (
            <p className="text-caption text-muted-foreground">
              {left === 0 ? "No attempts left" : `${left} ${left === 1 ? "attempt" : "attempts"} left`}
            </p>
          )}
        </div>
      )}

      <div className="mt-5 flex flex-wrap justify-center gap-2">
        {onTryAgain && state !== "loading" && (
          <MyButton type="button" buttonType="primary" scale="medium" onClick={onTryAgain}>
            <span className="inline-flex items-center gap-1.5">
              <ArrowCounterClockwise className="size-4" aria-hidden /> Try again
            </span>
          </MyButton>
        )}
        <MyButton type="button" buttonType={onTryAgain ? "secondary" : "primary"} scale="medium" onClick={onBack}>
          {backLabel}
        </MyButton>
      </div>
    </section>
  );
};
