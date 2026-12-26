import { useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { Capacitor } from "@capacitor/core";
import {
  CheckCircle,
  Circle,
  FileText,
  Files,
  Hourglass,
  SpinnerGap,
  UploadSimple,
  WarningCircle,
} from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import {
  getOnboardingApiErrorMessage,
  getOnboardingDocuments,
  handInDocument,
  openDocumentFile,
  submitStepInstance,
  uploadProblem,
  type OnboardingDocumentsDTO,
  type OnboardingPaperDTO,
  type OnboardingStepInstanceDTO,
} from "../-services/onboarding-services";
import { ONBOARDING_INSTANCES_QUERY_KEY } from "../-services/query-keys";
import { StepCard } from "./step-card";

const ACCEPT = "image/jpeg,image/png,image/webp,application/pdf";

/** Papers to hand in, each with where it stands. */
export const OnboardingDocumentsStep = ({
  stepInstance,
  onSubmitted,
}: {
  stepInstance: OnboardingStepInstanceDTO;
  onSubmitted: (updated: OnboardingStepInstanceDTO) => void;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const queryClient = useQueryClient();
  const queryKey = ["ONBOARDING_DOCUMENTS", stepInstance.id];
  const { data, isLoading, isError } = useQuery({
    queryKey,
    queryFn: () => getOnboardingDocuments(stepInstance.id),
  });

  const finish = useMutation({
    mutationFn: () => submitStepInstance(stepInstance.id, {}),
    onSuccess: (updated) => {
      queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
      onSubmitted(updated);
    },
    onError: (error) =>
      toast.error(getOnboardingApiErrorMessage(error, t("onboardingDocuments.failed"))),
  });

  const allIn = data?.documents.every(
    (d) => !d.required || (d.hand_in && d.hand_in.status !== "SENT_BACK")
  );

  return (
    <StepCard
      icon={Files}
      title={stepInstance.step_name}
      subtitle={data?.instructions || t("onboardingDocuments.subtitle")}
    >
      {isLoading ? (
        <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
      ) : isError || !data ? (
        <p className="text-sm text-neutral-600">
          {/* A role that may not see these papers is refused; that is not a fault. */}
          {t(
            stepInstance.learner_can_act === false
              ? "onboarding.handledByAdminHint"
              : "onboardingDocuments.loadError"
          )}
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          {data.documents.map((paper) => (
            <Paper
              key={paper.key}
              stepInstanceId={stepInstance.id}
              paper={paper}
              canUpload={data.can_upload}
              reviewed={data.review_required}
              onUpdated={(updated) => {
                queryClient.setQueryData(queryKey, updated);
                queryClient.invalidateQueries({
                  queryKey: [ONBOARDING_INSTANCES_QUERY_KEY],
                });
              }}
            />
          ))}
          {data.ready && data.can_upload ? (
            <MyButton
              type="button"
              buttonType="primary"
              scale="large"
              className="mt-2 w-full"
              disable={finish.isPending}
              onClick={() => finish.mutate()}
            >
              {t("onboardingDocuments.done")}
            </MyButton>
          ) : (
            allIn &&
            data.review_required && (
              <p className="flex items-center gap-2 text-sm text-neutral-600">
                <Hourglass className="size-5 shrink-0 text-warning-600" weight="fill" />
                {t("onboardingDocuments.waitingReview")}
              </p>
            )
          )}
        </div>
      )}
    </StepCard>
  );
};

const Paper = ({
  stepInstanceId,
  paper,
  canUpload,
  reviewed,
  onUpdated,
}: {
  stepInstanceId: string;
  paper: OnboardingPaperDTO;
  canUpload: boolean;
  reviewed: boolean;
  onUpdated: (updated: OnboardingDocumentsDTO) => void;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const input = useRef<HTMLInputElement>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const handIn = paper.hand_in;

  const upload = useMutation({
    mutationFn: (files: File[]) => handInDocument(stepInstanceId, paper.key, files),
    onSuccess: onUpdated,
    onError: (error) =>
      setProblem(getOnboardingApiErrorMessage(error, t("onboardingDocuments.failed"))),
  });

  const open = async (index: number) => {
    try {
      const url = URL.createObjectURL(
        await openDocumentFile(stepInstanceId, handIn!.id, index)
      );
      const link = document.createElement("a");
      link.href = url;
      link.target = "_blank";
      link.rel = "noopener";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch (error) {
      setProblem(getOnboardingApiErrorMessage(error, t("onboardingDocuments.failed")));
    }
  };

  const sentBack = handIn?.status === "SENT_BACK";
  const statusKey = !handIn
    ? null
    : handIn.status === "IN_REVIEW" && !reviewed
      ? "RECEIVED"
      : handIn.status;

  return (
    <div className="flex flex-col gap-2 rounded-xl border border-neutral-200 p-3.5">
      <div className="flex items-start gap-3">
        {!handIn ? (
          <Circle className="mt-0.5 size-5 shrink-0 text-neutral-300" />
        ) : sentBack ? (
          <WarningCircle className="mt-0.5 size-5 shrink-0 text-danger-600" weight="fill" />
        ) : (
          <CheckCircle
            className={`mt-0.5 size-5 shrink-0 ${
              handIn.status === "APPROVED" || !reviewed
                ? "text-success-600"
                : "text-warning-600"
            }`}
            weight="fill"
          />
        )}
        <div className="min-w-0 flex-1">
          <p className="text-sm font-medium text-neutral-800">{paper.name}</p>
          <p className="text-xs text-neutral-500">
            {statusKey
              ? t(`onboardingDocuments.status.${statusKey}`)
              : t(
                  paper.required
                    ? "onboardingDocuments.required"
                    : "onboardingDocuments.optional"
                )}
          </p>
          {paper.description && !handIn && (
            <p className="mt-1 text-xs text-neutral-500">{paper.description}</p>
          )}
          {sentBack && handIn?.review_note && (
            <p className="mt-1 text-sm text-danger-600">{handIn.review_note}</p>
          )}
        </div>
        {canUpload && handIn?.status !== "APPROVED" && (
          <MyButton
            type="button"
            buttonType={!handIn || sentBack ? "primary" : "text"}
            scale="small"
            disable={upload.isPending}
            onClick={() => input.current?.click()}
          >
            {upload.isPending ? (
              <SpinnerGap className="size-4 animate-spin" />
            ) : (
              <UploadSimple className="size-4" />
            )}{" "}
            {t(handIn ? "onboardingDocuments.replace" : "onboardingDocuments.upload")}
          </MyButton>
        )}
        <input
          ref={input}
          type="file"
          hidden
          multiple
          accept={ACCEPT}
          aria-label={paper.name}
          onChange={(e) => {
            const files = Array.from(e.target.files ?? []);
            e.target.value = "";
            if (files.length === 0) return;
            const wrong = uploadProblem(files);
            setProblem(wrong ? t(`onboardingDocuments.problems.${wrong}`) : null);
            if (!wrong) upload.mutate(files);
          }}
        />
      </div>
      {problem && <p className="text-sm text-danger-600">{problem}</p>}
      {handIn && (
        <div className="flex flex-wrap gap-2 ps-8">
          {handIn.files.map((file, index) => (
            <button
              key={index}
              type="button"
              // The phone apps have no tab to open a file in.
              disabled={Capacitor.isNativePlatform()}
              onClick={() => open(index)}
              className="flex max-w-full items-center gap-1.5 rounded-md bg-neutral-50 px-2.5 py-1.5 text-xs text-neutral-700 enabled:hover:bg-neutral-100"
            >
              <FileText className="size-4 shrink-0" />
              <span className="truncate">{file.name}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
};
