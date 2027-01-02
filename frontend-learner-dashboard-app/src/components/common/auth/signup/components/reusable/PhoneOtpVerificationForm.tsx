import { useState, useRef, useEffect } from "react";
import { useTranslation } from "react-i18next";
import i18n from "@/i18n";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  SpinnerGap,
  Phone,
  ArrowLeft,
  ArrowsClockwise,
  CheckCircle,
} from "@phosphor-icons/react";
import { motion } from "framer-motion";
import { toast } from "sonner";
import axios from "axios";
import { REQUEST_WHATSAPP_OTP, VERIFY_WHATSAPP_OTP } from "@/constants/urls";

interface PhoneOtpVerificationFormProps {
  /** Digits with the country code, exactly as the code was sent to. */
  phone: string;
  instituteId?: string;
  onVerified: (phone: string) => void;
  onBack?: () => void;
  className?: string;
}

const RESEND_SECONDS = 60;

/** The message the auth service put on a refused request, if any. */
export const apiErrorMessage = (error: unknown): string | undefined => {
  if (!axios.isAxiosError(error)) return undefined;
  const data = error.response?.data as
    | { ex?: string; message?: string; responseCode?: string }
    | undefined;
  return data?.ex || data?.message || data?.responseCode || undefined;
};

/** Sends the WhatsApp signup code. Same endpoint and body as phone login. */
export const requestSignupPhoneCode = (phone: string, instituteId?: string) =>
  axios.post(REQUEST_WHATSAPP_OTP, {
    phone_number: phone,
    institute_id: instituteId,
  });

/**
 * Checks the WhatsApp code that proves the learner owns the number they are
 * signing up with. Uses the generic check (no account lookup, no token): the
 * account is created afterwards by the normal register call.
 */
export function PhoneOtpVerificationForm({
  phone,
  instituteId,
  onVerified,
  onBack,
  className = "",
}: PhoneOtpVerificationFormProps) {
  const { t } = useTranslation("auth");
  const [otpValues, setOtpValues] = useState<string[]>(Array(6).fill(""));
  const [isVerifying, setIsVerifying] = useState(false);
  const [timer, setTimer] = useState(RESEND_SECONDS);
  const otpInputRefs = useRef<(HTMLInputElement | null)[]>([]);
  // A code is good once; a double tap must not spend it twice.
  const verifying = useRef(false);

  useEffect(() => {
    if (timer <= 0) return;
    const id = setTimeout(() => setTimer((s) => s - 1), 1000);
    return () => clearTimeout(id);
  }, [timer]);

  useEffect(() => {
    otpInputRefs.current[0]?.focus();
  }, []);

  const handleOtpChange = (index: number, value: string) => {
    const digit = value.replace(/\D/g, "").slice(-1);
    const next = [...otpValues];
    next[index] = digit;
    setOtpValues(next);
    if (digit && index < 5) otpInputRefs.current[index + 1]?.focus();
  };

  const handleKeyDown = (
    index: number,
    e: React.KeyboardEvent<HTMLInputElement>
  ) => {
    if (e.key === "Backspace" && !otpValues[index] && index > 0) {
      otpInputRefs.current[index - 1]?.focus();
    }
    if (e.key === "Enter") {
      void handleVerify();
    }
  };

  const handlePaste = (e: React.ClipboardEvent<HTMLInputElement>) => {
    e.preventDefault();
    const pasted = e.clipboardData
      .getData("text/plain")
      .replace(/\D/g, "")
      .slice(0, 6);
    if (!pasted) return;
    const next = pasted.split("").concat(Array(6 - pasted.length).fill(""));
    setOtpValues(next);
    otpInputRefs.current[Math.min(pasted.length, 5)]?.focus();
  };

  const handleVerify = async () => {
    const code = otpValues.join("");
    if (code.length !== 6) {
      toast.error(i18n.t("auth:toasts.fillAllOtpFields"));
      return;
    }
    if (verifying.current) return;
    verifying.current = true;
    setIsVerifying(true);
    try {
      const response = await axios.post<boolean>(VERIFY_WHATSAPP_OTP, {
        phone_number: phone,
        otp: code,
      });
      if (response.data === true) {
        onVerified(phone);
        return;
      }
      toast.error(i18n.t("auth:toasts.invalidOtp"), {
        description: i18n.t("auth:toasts.checkOtpAndRetry"),
      });
      setOtpValues(Array(6).fill(""));
      otpInputRefs.current[0]?.focus();
    } catch (error) {
      // An expired code comes back as an error with a sentence for the learner.
      toast.error(apiErrorMessage(error) || i18n.t("auth:toasts.invalidOtp"), {
        description: i18n.t("auth:toasts.tryAgain"),
      });
    } finally {
      verifying.current = false;
      setIsVerifying(false);
    }
  };

  const handleResend = async () => {
    if (timer > 0) return;
    try {
      await requestSignupPhoneCode(phone, instituteId);
      toast.success(i18n.t("auth:toasts.otpSentWhatsapp"));
      setOtpValues(Array(6).fill(""));
      setTimer(RESEND_SECONDS);
    } catch (error) {
      toast.error(
        apiErrorMessage(error) || i18n.t("auth:toasts.failedToSendOtpRetry")
      );
    }
  };

  return (
    <motion.div
      initial={{ opacity: 0, scale: 0.95 }}
      animate={{ opacity: 1, scale: 1 }}
      className={`space-y-6 ${className}`}
    >
      <div className="text-center space-y-3">
        <div className="w-12 h-12 bg-gray-100 rounded-md mx-auto flex items-center justify-center">
          <Phone className="w-6 h-6 text-gray-700" />
        </div>
        <div className="space-y-1">
          <h3 className="text-lg font-semibold text-gray-900">
            {t("phoneLogin.checkWhatsapp")}
          </h3>
          <p className="text-sm text-gray-600">{t("common.sentSixDigitCode")}</p>
          <div className="inline-flex items-center gap-2 bg-gray-50 border border-gray-200 rounded-lg px-3 py-1">
            <CheckCircle className="w-3 h-3 text-gray-600" />
            <span className="text-sm font-medium text-gray-800" dir="ltr">
              +{phone}
            </span>
          </div>
        </div>
      </div>

      <div className="space-y-6">
        <div className="flex justify-center gap-2" dir="ltr">
          {Array.from({ length: 6 }).map((_, index) => (
            <Input
              key={index}
              ref={(el) => (otpInputRefs.current[index] = el)}
              type="text"
              inputMode="numeric"
              autoComplete={index === 0 ? "one-time-code" : "off"}
              maxLength={1}
              value={otpValues[index]}
              onChange={(e) => handleOtpChange(index, e.target.value)}
              onKeyDown={(e) => handleKeyDown(index, e)}
              onPaste={handlePaste}
              className="h-12 w-12 text-center text-lg font-semibold border border-gray-200 rounded-lg transition-all duration-200 focus:border-gray-400 focus:ring-2 focus:ring-gray-100 hover:border-gray-300 bg-white shadow-sm"
            />
          ))}
        </div>

        <div className="text-center">
          <span className="text-sm text-gray-600">
            {t("otpVerification.didntReceiveCode")}{" "}
          </span>
          <button
            type="button"
            onClick={handleResend}
            disabled={timer > 0}
            className="text-sm text-gray-600 hover:text-gray-800 disabled:text-gray-400 disabled:cursor-not-allowed transition-colors duration-200"
          >
            {timer > 0 ? (
              <span>{t("common.resendIn", { count: timer })}</span>
            ) : (
              <span className="inline-flex items-center gap-2">
                <ArrowsClockwise className="w-4 h-4" />
                {t("otpVerification.resendOtp")}
              </span>
            )}
          </button>
        </div>

        <Button
          type="button"
          onClick={handleVerify}
          disabled={isVerifying}
          className="w-full bg-gray-900 hover:bg-black text-white font-medium py-3 rounded-lg transition-all duration-200 shadow-sm hover:shadow-md disabled:opacity-50 disabled:cursor-not-allowed"
        >
          {isVerifying ? (
            <>
              <SpinnerGap className="w-4 h-4 me-2 animate-spin" />
              {t("common.verifying")}
            </>
          ) : (
            t("otpVerification.verifyOtp")
          )}
        </Button>
      </div>

      {onBack && (
        <button
          type="button"
          onClick={onBack}
          className="w-full flex items-center justify-center gap-2 text-sm text-gray-600 hover:text-gray-800 transition-colors duration-200"
        >
          <ArrowLeft className="w-4 h-4" />
          {t("phoneLogin.backToPhone")}
        </button>
      )}
    </motion.div>
  );
}
