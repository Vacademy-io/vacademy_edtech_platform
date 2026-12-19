/** Where an enquiry's own link leads: check the course, start, and go straight on to the application. */
import { useEffect, useState, type ReactNode } from "react";
import axios from "axios";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { CheckCircle, LinkBreak, SpinnerGap, Warning, XCircle } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { ModernCard } from "@/components/design-system/modern-card";
import { PUBLIC_INSTITUTE_BRANDING_URL } from "@/constants/urls";
import { hasLearnerSession } from "@/lib/auth/session-guard";
import { getCurrentUsername } from "@/lib/auth/sessionUtility";
import { formatDate } from "@/lib/formatters";
import { useTheme } from "@/providers/theme/theme-provider";
import { IntakeChoiceFields } from "@/routes/audience-response/-components/intake-choice-fields";
import { RefusedLinkSignIn } from "@/routes/study-library/live-class/$username/components/RefusedLinkSignIn";
import { getPublicUrlWithoutLogin } from "@/services/upload_file";
import {
  getApplyPage,
  keepSignedIn,
  startApplication,
  type ApplyPage as ApplyPageData,
  type Tokens,
} from "../-services/apply-service";

const isUnknownLink = (error: unknown) =>
  axios.isAxiosError(error) && error.response?.status === 404;

export function ApplyPage({ code }: { code: string }) {
  const { t } = useTranslation("liveClassGuest");
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const queryKey = ["apply-page", code];
  const { data, isLoading, error, refetch } = useQuery({
    queryKey,
    queryFn: () => getApplyPage(code),
    retry: (count, e) => !isUnknownLink(e) && count < 2,
  });

  const toApplication = () => navigate({ to: "/profile/onboarding" });
  const signIn = async (tokens: Tokens) => {
    await keepSignedIn(data!.institute_id, tokens);
    await toApplication();
  };

  const { mutate: start, isPending, isError: startFailed } = useMutation({
    mutationFn: async (programmeIds: string[]) => {
      const tokens = await startApplication(code, programmeIds);
      // The application exists from here on. If signing in fails, they still get in with a code.
      if (tokens) await signIn(tokens).catch((e) => console.error("[apply] sign-in", e));
    },
    // Also after a failure: the page may say something new, such as that it was started in another tab.
    onSettled: () => queryClient.invalidateQueries({ queryKey }),
  });

  return (
    <main className="flex min-h-screen w-full items-center justify-center bg-neutral-50 px-4 py-8">
      <div className="flex w-full max-w-md flex-col gap-section">
        {data && <InstituteHeader page={data} />}
        <ModernCard variant="outlined" padding="lg" rounded="lg" className="bg-white">
          {isLoading ? (
            <div role="status" className="flex items-center justify-center gap-2 py-8 text-body text-neutral-500">
              <SpinnerGap className="size-5 animate-spin" />
              {t("applyPage.loading")}
            </div>
          ) : !data ? (
            isUnknownLink(error) ? (
              <Message
                icon={<LinkBreak className="size-8 text-neutral-400" />}
                title={t("applyPage.invalidTitle")}
                text={t("applyPage.invalidText")}
              />
            ) : (
              <Message
                icon={<Warning className="size-8 text-danger-500" />}
                title={t("applyPage.loadFailed")}
              >
                <MyButton buttonType="secondary" scale="medium" onClick={() => refetch()}>
                  {t("applyPage.tryAgain")}
                </MyButton>
              </Message>
            )
          ) : data.state === "OPEN" ? (
            <StartForm page={data} busy={isPending} failed={startFailed} onStart={start} />
          ) : data.state === "APPLIED" ? (
            <Continue page={data} onContinue={toApplication} onSignedIn={signIn} />
          ) : (
            <Message
              icon={<XCircle className="size-8 text-neutral-400" />}
              title={t("applyPage.closedTitle")}
              text={t("applyPage.closedText", { institute: data.institute_name })}
            />
          )}
        </ModernCard>
      </div>
    </main>
  );
}

function InstituteHeader({ page }: { page: ApplyPageData }) {
  const { setPrimaryColor } = useTheme();
  const { data: branding } = useQuery({
    queryKey: ["apply-branding", page.institute_id],
    queryFn: async () => {
      const { data } = await axios.get(`${PUBLIC_INSTITUTE_BRANDING_URL}/${page.institute_id}`);
      const logo = data?.logo_file_id ? await getPublicUrlWithoutLogin(data.logo_file_id) : null;
      return { theme: data?.institute_theme_code as string | null, logo };
    },
    staleTime: Infinity,
    retry: 1,
  });
  const theme = branding?.theme;
  useEffect(() => {
    if (theme) setPrimaryColor(theme);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [theme]);

  return (
    <header className="flex flex-col items-center gap-2 text-center">
      {branding?.logo && (
        <img src={branding.logo} alt="" className="h-14 w-auto max-w-full object-contain" />
      )}
      <p className="text-subtitle font-semibold text-neutral-700">{page.institute_name}</p>
    </header>
  );
}

function StartForm({
  page,
  busy,
  failed,
  onStart,
}: {
  page: ApplyPageData;
  busy: boolean;
  failed: boolean;
  onStart: (programmeIds: string[]) => void;
}) {
  const { t } = useTranslation("liveClassGuest");
  // One course on offer needs no picking.
  const only = page.choices.programmes.length === 1 ? page.choices.programmes[0] : undefined;
  const [picked, setPicked] = useState<string[]>(only ? [only.id] : page.chosen);

  return (
    <form
      className="flex flex-col gap-stack"
      onSubmit={(event) => {
        event.preventDefault();
        if (!busy && picked.length) onStart(picked);
      }}
    >
      <div>
        <h1 className="text-h3 font-semibold text-neutral-700">
          {page.first_name
            ? t("applyPage.hello", { name: page.first_name })
            : t("applyPage.helloNoName")}
        </h1>
        <p className="mt-1 text-body text-neutral-600">
          {t("applyPage.open", { intake: page.choices.intake_name })}
        </p>
        {page.closes_on && (
          <p className="mt-1 text-body text-neutral-600">
            {t("applyPage.lastDate", { date: formatDate(`${page.closes_on}T00:00:00`) })}
          </p>
        )}
      </div>
      <IntakeChoiceFields
        choices={page.choices}
        picked={picked}
        onChange={setPicked}
        disabled={busy}
        mustChoose
      />
      <MyButton type="submit" buttonType="primary" scale="large" className="w-full" disable={busy || !picked.length}>
        {t(busy ? "applyPage.starting" : "applyPage.start")}
      </MyButton>
      {failed && (
        <p role="alert" className="text-body text-danger-600">
          {t("applyPage.startFailed")}
        </p>
      )}
      <p className="text-caption text-neutral-500">{t("applyPage.comeBack")}</p>
    </form>
  );
}

/** Signed in as the applicant: go on. Anyone else needs a code first, since a link can be forwarded. */
function Continue({
  page,
  onContinue,
  onSignedIn,
}: {
  page: ApplyPageData;
  onContinue: () => void;
  onSignedIn: (tokens: Tokens) => Promise<void>;
}) {
  const { t } = useTranslation("liveClassGuest");
  const { data: isMine, isLoading } = useQuery({
    queryKey: ["apply-is-mine", page.username],
    queryFn: async () => (await hasLearnerSession()) && (await getCurrentUsername()) === page.username,
    enabled: !!page.username,
    gcTime: 0,
  });
  if (isLoading) return null;
  return (
    <div className="flex flex-col gap-section">
      <Message
        icon={<CheckCircle className="size-8 text-success-600" weight="fill" />}
        title={t("applyPage.appliedTitle")}
        text={t("applyPage.appliedText")}
      >
        {isMine && (
          <MyButton buttonType="primary" scale="large" onClick={onContinue}>
            {t("applyPage.continue")}
          </MyButton>
        )}
      </Message>
      {!isMine && page.username && (
        <RefusedLinkSignIn username={page.username} instituteId={page.institute_id} onSignedIn={onSignedIn} />
      )}
    </div>
  );
}

function Message({
  icon,
  title,
  text,
  children,
}: {
  icon: ReactNode;
  title: string;
  text?: string;
  children?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center gap-stack py-4 text-center">
      {icon}
      <h1 className="text-subtitle font-semibold text-neutral-700">{title}</h1>
      {text && <p className="text-body text-neutral-600">{text}</p>}
      {children}
    </div>
  );
}
