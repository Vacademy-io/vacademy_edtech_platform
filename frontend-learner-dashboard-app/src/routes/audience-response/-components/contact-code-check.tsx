import { useEffect, useRef, useState } from "react";
import { CheckCircle, PaperPlaneTilt, SpinnerGap } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { Input } from "@/components/ui/input";
import { cn } from "@/lib/utils";
import {
  checkContactCode,
  sendContactCode,
  type ContactChannel,
} from "../-services/contact-verification-service";

const RESEND_SECONDS = 30;

interface ContactCodeCheckProps {
  instituteId: string;
  audienceId: string;
  channel: ContactChannel;
  /** What the lead typed in the Email / Phone field. */
  value: string;
  /** The value already verified. Editing the field un-verifies it. */
  verifiedValue: string | null;
  onVerified: (value: string) => void;
  disabled?: boolean;
}

const isSendable = (channel: ContactChannel, value: string) =>
  channel === "EMAIL"
    ? /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)
    : value.replace(/\D/g, "").length >= 8;

/**
 * "Send code → enter code → Verified" under the Email or Phone field of the
 * public lead form, when the list asks for it.
 */
export const ContactCodeCheck = ({
  instituteId,
  audienceId,
  channel,
  value,
  verifiedValue,
  onVerified,
  disabled,
}: ContactCodeCheckProps) => {
  const trimmed = value.trim();
  const isVerified = !!trimmed && verifiedValue === trimmed;
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState<"send" | "check" | null>(null);
  const [error, setError] = useState("");
  const [cooldown, setCooldown] = useState(0);
  const codeRef = useRef<HTMLInputElement>(null);

  const where = channel === "EMAIL" ? "email" : "WhatsApp";
  const what = channel === "EMAIL" ? "email address" : "phone number";

  // A code sent to an older value no longer applies.
  useEffect(() => {
    if (sentTo && sentTo !== trimmed) {
      setSentTo(null);
      setCode("");
      setError("");
    }
  }, [trimmed, sentTo]);

  useEffect(() => {
    if (cooldown <= 0) return;
    const timer = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(timer);
  }, [cooldown]);

  const send = async () => {
    setBusy("send");
    setError("");
    try {
      await sendContactCode({ instituteId, audienceId, channel, value: trimmed });
      setSentTo(trimmed);
      setCode("");
      setCooldown(RESEND_SECONDS);
      setTimeout(() => codeRef.current?.focus(), 0);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Couldn't send the code.");
    } finally {
      setBusy(null);
    }
  };

  const check = async () => {
    setBusy("check");
    setError("");
    try {
      const result = await checkContactCode({
        instituteId,
        audienceId,
        channel,
        value: trimmed,
        otp: code.trim(),
      });
      if (result.verified) onVerified(trimmed);
      else setError(result.message || "That code is not right. Please check and try again.");
    } catch (e) {
      setError(e instanceof Error ? e.message : "Couldn't check the code.");
    } finally {
      setBusy(null);
    }
  };

  if (isVerified) {
    return (
      <p className="flex items-center gap-1.5 text-caption font-medium text-success-700">
        <CheckCircle className="size-4" weight="fill" aria-hidden="true" />
        {channel === "EMAIL" ? "Email verified" : "Phone number verified"}
      </p>
    );
  }

  const spinner = <SpinnerGap className="size-4 animate-spin" aria-hidden="true" />;

  if (sentTo !== trimmed || !sentTo) {
    return (
      <div className="flex flex-wrap items-center gap-2">
        <MyButton
          type="button"
          buttonType="secondary"
          scale="medium"
          disable={disabled || busy !== null || !isSendable(channel, trimmed)}
          onClick={send}
        >
          <span className="flex items-center gap-1.5">
            {busy === "send" ? spinner : <PaperPlaneTilt className="size-4" aria-hidden="true" />}
            Send code on {where}
          </span>
        </MyButton>
        <span className="text-caption text-muted-foreground">
          {isSendable(channel, trimmed)
            ? `We'll send a code to confirm this ${what}.`
            : `Enter your ${what} to get a code.`}
        </span>
        {error && <span className="w-full text-caption text-danger-600">{error}</span>}
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-3">
      <p className="text-caption text-neutral-600">
        Code sent on {where} to <span className="font-semibold">{trimmed}</span>.
      </p>
      <div className="flex flex-wrap items-center gap-2">
        <Input
          ref={codeRef}
          value={code}
          onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))}
          onKeyDown={(e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              if (code.trim().length === 6 && busy === null) void check();
            }
          }}
          inputMode="numeric"
          autoComplete="one-time-code"
          placeholder="6-digit code"
          aria-label={`Code sent on ${where}`}
          className="w-36 bg-white"
        />
        <MyButton
          type="button"
          buttonType="primary"
          scale="medium"
          disable={disabled || busy !== null || code.trim().length < 6}
          onClick={check}
        >
          <span className="flex items-center gap-1.5">
            {busy === "check" && spinner}
            Verify
          </span>
        </MyButton>
        <MyButton
          type="button"
          buttonType="text"
          scale="medium"
          disable={disabled || busy !== null || cooldown > 0}
          onClick={send}
        >
          {cooldown > 0 ? `Resend in ${cooldown}s` : "Resend code"}
        </MyButton>
      </div>
      {error && <span className={cn("text-caption text-danger-600")}>{error}</span>}
    </div>
  );
};

export default ContactCodeCheck;
