import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import {
  CalendarCheck,
  CheckCircle,
  MapPin,
  SpinnerGap,
  User,
  VideoCamera,
} from "@phosphor-icons/react";
import { formatInTimeZone } from "date-fns-tz";
import { toast } from "sonner";
import { MyButton } from "@/components/design-system/button";
import { formatDateTime } from "@/lib/formatters";
import SlotPicker from "@/routes/booking-response/-components/slot-picker";
import { getBrowserTimezone } from "@/routes/booking-response/-services/booking-services";
import {
  bookInterview,
  getInterviewSlots,
  getOnboardingApiErrorMessage,
  getOnboardingInterview,
  type OnboardingInterviewDTO,
  type OnboardingStepInstanceDTO,
} from "../-services/onboarding-services";
import { ONBOARDING_INSTANCES_QUERY_KEY } from "../-services/query-keys";
import { StepCard } from "./step-card";

/** An interview on the way through: pick a time where the institute offers some, then turn up. */
export const OnboardingInterviewStep = ({
  stepInstance,
}: {
  stepInstance: OnboardingStepInstanceDTO;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const queryClient = useQueryClient();
  const [picking, setPicking] = useState(false);
  const queryKey = ["ONBOARDING_INTERVIEW", stepInstance.id];

  const { data: interview, isLoading, isError } = useQuery({
    queryKey,
    queryFn: () => getOnboardingInterview(stepInstance.id),
    staleTime: 0,
  });

  const decided = interview?.state === "DECIDED";
  useEffect(() => {
    if (decided) queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
  }, [decided, queryClient]);

  const canPick = Boolean(interview?.can_pick_time && interview.can_edit);
  const showPicker = canPick && (interview?.state === "TO_BOOK" || picking);

  return (
    <StepCard
      icon={CalendarCheck}
      title={stepInstance.step_name}
      subtitle={interview?.instructions}
    >
      {isLoading ? (
        <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
      ) : isError || !interview ? (
        <p className="text-sm text-danger-600">{t("onboardingInterview.loadError")}</p>
      ) : decided ? (
        <p className="flex items-center gap-2 text-sm text-success-700">
          <CheckCircle className="size-5" weight="fill" />
          {t("onboardingInterview.done")}
        </p>
      ) : (
        <div className="flex flex-col gap-4">
          {interview.state === "SCHEDULED" && <InterviewTime interview={interview} />}
          {interview.state === "AWAITING_DECISION" && (
            <p className="text-sm text-neutral-600">{t("onboardingInterview.waiting")}</p>
          )}
          {interview.state === "TO_BOOK" && !canPick && (
            <p className="text-sm text-neutral-600">{t("onboardingInterview.staffSetTime")}</p>
          )}
          {showPicker ? (
            <PickTime
              stepInstanceId={stepInstance.id}
              interview={interview}
              onBooked={(updated) => {
                queryClient.setQueryData(queryKey, updated);
                queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
                setPicking(false);
              }}
              onCancel={interview.state === "SCHEDULED" ? () => setPicking(false) : undefined}
            />
          ) : (
            interview.state === "SCHEDULED" &&
            canPick && (
              <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                onClick={() => setPicking(true)}
              >
                {t("onboardingInterview.changeTime")}
              </MyButton>
            )
          )}
        </div>
      )}
    </StepCard>
  );
};

const offset = (timezone: string) => formatInTimeZone(new Date(), timezone, "xxx");

const InterviewTime = ({ interview }: { interview: OnboardingInterviewDTO }) => {
  const { t } = useTranslation("userProfileExtra");
  return (
    <div className="flex flex-col gap-2 text-sm text-neutral-600">
      {interview.starts_at && (
        <p className="text-lg font-semibold text-neutral-800">
          {formatDateTime(interview.starts_at)}
        </p>
      )}
      {interview.awaiting_approval && (
        <p className="text-warning-700">{t("onboardingInterview.awaitingApproval")}</p>
      )}
      {interview.host_name && (
        <p className="flex items-center gap-2">
          <User className="size-4 shrink-0 text-neutral-400" />
          {interview.host_name}
        </p>
      )}
      {interview.place && (
        <p className="flex items-center gap-2">
          <MapPin className="size-4 shrink-0 text-neutral-400" />
          {interview.place}
        </p>
      )}
      {interview.link && (
        <a
          href={interview.link}
          target="_blank"
          rel="noopener noreferrer"
          className="flex items-center gap-2 font-medium text-primary-500 hover:underline"
        >
          <VideoCamera className="size-4 shrink-0" />
          {t("onboardingInterview.join")}
        </a>
      )}
    </div>
  );
};

const PickTime = ({
  stepInstanceId,
  interview,
  onBooked,
  onCancel,
}: {
  stepInstanceId: string;
  interview: OnboardingInterviewDTO;
  onBooked: (updated: OnboardingInterviewDTO) => void;
  onCancel?: () => void;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const queryClient = useQueryClient();
  const [browserTimezone] = useState(getBrowserTimezone);
  const [tz, setTz] = useState(browserTimezone);
  const [weekOffset, setWeekOffset] = useState(0);
  const [dayKey, setDayKey] = useState<string | null>(null);
  const [slot, setSlot] = useState<string | null>(null);

  // Browsers still call India Asia/Calcutta: offer the institute's zone only if clocks differ.
  const pageTimezone =
    interview.timezone && offset(interview.timezone) !== offset(browserTimezone)
      ? interview.timezone
      : browserTimezone;

  const book = useMutation({
    mutationFn: (startTime: string) =>
      bookInterview(stepInstanceId, { start_time: startTime, timezone: tz }),
    onSuccess: onBooked,
    onError: (error) => {
      toast.error(getOnboardingApiErrorMessage(error, t("onboardingInterview.bookError")));
      // Most likely somebody else took that time.
      setSlot(null);
      queryClient.invalidateQueries({ queryKey: ["ONBOARDING_INTERVIEW_SLOTS", stepInstanceId] });
      queryClient.invalidateQueries({ queryKey: ["ONBOARDING_INTERVIEW", stepInstanceId] });
    },
  });

  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-neutral-600">
        {t("onboardingInterview.pickTime")}
        {interview.duration_minutes
          ? ` · ${t("onboardingInterview.minutes", { minutes: interview.duration_minutes })}`
          : ""}
      </p>
      <SlotPicker
        slotsQuery={(range) => ({
          queryKey: ["ONBOARDING_INTERVIEW_SLOTS", stepInstanceId, range.from, range.to, range.tz],
          queryFn: () => getInterviewSlots(stepInstanceId, range),
          staleTime: 30 * 1000,
        })}
        pageTimezone={pageTimezone}
        bookingHorizonDays={interview.booking_horizon_days ?? 30}
        browserTimezone={browserTimezone}
        tz={tz}
        onTzChange={setTz}
        weekOffset={weekOffset}
        onWeekOffsetChange={setWeekOffset}
        selectedDayKey={dayKey}
        onSelectedDayKeyChange={setDayKey}
        selectedSlot={slot}
        onSelect={(picked) => setSlot(picked)}
      />
      <div className="flex gap-2">
        {onCancel && (
          <MyButton
            type="button"
            buttonType="secondary"
            scale="large"
            className="flex-1"
            onClick={onCancel}
          >
            {t("onboardingInterview.keepTime")}
          </MyButton>
        )}
        <MyButton
          type="button"
          buttonType="primary"
          scale="large"
          className="flex-1"
          disable={!slot || book.isPending}
          onClick={() => slot && book.mutate(slot)}
        >
          {t("onboardingInterview.book")}
        </MyButton>
      </div>
    </div>
  );
};
