import { useRef, useState } from "react";
import axios from "axios";
import { useTranslation } from "react-i18next";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { LINK_OTP_LOGIN, LINK_OTP_REQUEST } from "@/constants/urls";
import { refusedLinkSignInHref } from "@/lib/auth/refused-link-sign-in";

interface RefusedLinkSignInProps {
  username: string;
  instituteId?: string;
  onSignedIn: (tokens: { accessToken: string; refreshToken: string }) => Promise<void>;
}

/**
 * Shown when a passwordless link no longer signs in by itself: a one-time code goes to the
 * learner the link names, and after it they go on to the page the link was for. Only a masked
 * address is shown, since anyone may have opened the link.
 */
export const RefusedLinkSignIn = ({ username, instituteId, onSignedIn }: RefusedLinkSignInProps) => {
  const { t } = useTranslation("study");
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  // A second tap can arrive before the disabled button is painted.
  const running = useRef(false);

  const run = async (work: () => Promise<void>, failure: string) => {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    setProblem(null);
    try {
      await work();
    } catch (error) {
      console.error("[link-otp]", axios.isAxiosError(error) ? error.response?.status : error);
      setProblem(failure);
    } finally {
      running.current = false;
      setBusy(false);
    }
  };

  const sendCode = () =>
    run(async () => {
      const response = await axios.post(LINK_OTP_REQUEST, { username, institute_id: instituteId });
      setCode("");
      setSentTo(String(response.data?.sent_to ?? ""));
    }, t("liveClass.linkSignIn.sendFailed"));

  const signIn = () =>
    run(async () => {
      let data;
      try {
        const response = await axios.post(LINK_OTP_LOGIN, {
          username,
          institute_id: instituteId,
          otp: code,
        });
        data = response.data;
      } catch (error) {
        setCode("");
        throw error;
      }
      if (!data?.accessToken) {
        // Signed in on too many devices: the normal sign-in page lets them choose one to sign out.
        setProblem(t("liveClass.linkSignIn.useOtherWay"));
        return;
      }
      await onSignedIn(data);
    }, t("liveClass.loginForm.toast.otpInvalid"));

  return (
    <div className="w-full max-w-md mx-auto space-y-6 text-center">
      <div className="space-y-2">
        <h2 className="text-2xl font-semibold text-gray-900">{t("liveClass.linkSignIn.title")}</h2>
        <p className="text-sm text-gray-600">
          {sentTo === null
            ? t("liveClass.linkSignIn.description")
            : t("liveClass.linkSignIn.codeSentTo", { address: sentTo })}
        </p>
      </div>

      {sentTo === null ? (
        <Button className="w-full h-11" onClick={sendCode} disabled={busy}>
          {t("liveClass.linkSignIn.sendCode")}
        </Button>
      ) : (
        <form
          className="space-y-4 text-start"
          onSubmit={(event) => {
            event.preventDefault();
            void signIn();
          }}
        >
          <div className="space-y-2">
            <Label htmlFor="link-otp">{t("liveClass.linkSignIn.codeLabel")}</Label>
            <Input
              id="link-otp"
              autoFocus
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={code}
              onChange={(event) => setCode(event.target.value.replace(/\D/g, "").slice(0, 6))}
              className="h-11"
            />
          </div>
          <Button type="submit" className="w-full h-11" disabled={busy || code.length !== 6}>
            {busy ? t("liveClass.loginForm.verifying") : t("liveClass.loginForm.verifyAndContinue")}
          </Button>
          <Button type="button" variant="ghost" className="w-full" onClick={sendCode} disabled={busy}>
            {t("liveClass.linkSignIn.resend")}
          </Button>
        </form>
      )}

      {problem && (
        <p role="alert" className="text-sm text-danger-600">
          {problem}
        </p>
      )}

      <Button asChild variant="link" className="w-full">
        <a href={refusedLinkSignInHref(username, window.location.pathname)}>
          {t("liveClass.linkSignIn.otherWay")}
        </a>
      </Button>
    </div>
  );
};
