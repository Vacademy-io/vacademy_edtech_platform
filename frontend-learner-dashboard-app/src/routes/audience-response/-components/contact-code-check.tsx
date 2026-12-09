import { useEffect, useRef, useState, type ReactNode } from "react";
import { CheckCircle, PaperPlaneTilt, SpinnerGap } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { Input } from "@/components/ui/input";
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
  /** The Email / Phone field itself. "Send code" sits on the same line, at its bottom edge. */
  field: ReactNode;
  /** What the lead typed in the Email / Phone field. */
  value: string;
  /** The lead's full name, for {{fullName}} in the email. */
  name?: string;
  /** The value already verified. Editing the field un-verifies it. */
  verifiedValue: string | null;
  onVerified: (value: string) => void;
  /** Shown under the field when the form was submitted without verifying. */
  blockedMessage?: string;
  disabled?: boolean;
}

const isSendable = (channel: ContactChannel, value: string) =>
  channel === "EMAIL"
    ? /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)
    : value.replace(/\D/g, "").length >= 8;

/**
 * An Email or Phone field of the public lead form with its one-time-code step,
 * when the list asks for one: [ field ][ Send code ], then the code row under it.
 */
export const ContactCodeCheck = ({
  instituteId,
  audienceId,
  channel,
  field,
  value,
  name,
  verifiedValue,
  onVerified,
  blockedMessage,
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
  const codeSent = !!sentTo && sentTo === trimmed;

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
      await sendContactCode({
        instituteId,
        audienceId,
        channel,
        value: trimmed,
        name: name?.trim() || undefined,
      });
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

  const spinner = <SpinnerGap className="size-4 animate-spin" aria-hidden="true" />;
  const message = error || (!isVerified ? blockedMessage : "");

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-end gap-2">
        <div className="min-w-0 flex-1">{field}</div>
        {isVerified ? (
          <span
            className="flex h-10 shrink-0 items-center gap-1.5 rounded-md bg-success-50 px-3 text-caption font-semibold text-success-700"
            role="status"
          >
            <CheckCircle className="size-4" weight="fill" aria-hidden="true" />
            Verified
          </span>
        ) : (
          <MyButton
            type="button"
            buttonType="secondary"
            scale="medium"
            className="h-10 min-w-0 shrink-0"
            disable={
              disabled ||
              busy !== null ||
              !isSendable(channel, trimmed) ||
              (codeSent && cooldown > 0)
            }
            onClick={send}
            aria-label={`${codeSent ? "Resend" : "Send"} code on ${where}`}
          >
            <span className="flex items-center gap-1.5">
              {busy === "send" ? spinner : <PaperPlaneTilt className="size-4" aria-hidden="true" />}
              {codeSent ? (cooldown > 0 ? `Resend in ${cooldown}s` : "Resend") : "Send code"}
            </span>
          </MyButton>
        )}
      </div>

      {codeSent && !isVerified && (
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
            className="h-10 w-36 bg-white"
          />
          <MyButton
            type="button"
            buttonType="primary"
            scale="medium"
            className="h-10 min-w-0"
            disable={disabled || busy !== null || code.trim().length < 6}
            onClick={check}
          >
            <span className="flex items-center gap-1.5">
              {busy === "check" && spinner}
              Verify
            </span>
          </MyButton>
          <span className="text-caption text-muted-foreground">
            Code sent on {where} to <span className="font-semibold">{trimmed}</span>
          </span>
        </div>
      )}

      {message && <span className="text-caption text-danger-600">{message}</span>}
    </div>
  );
};

export default ContactCodeCheck;
