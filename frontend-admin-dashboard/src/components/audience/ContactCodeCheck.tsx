import { useEffect, useState, type ReactNode } from 'react';
import { CheckCircle, PaperPlaneTilt } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { cn } from '@/lib/utils';
import {
    checkContactCode,
    sendContactCode,
    type VerificationChannel,
    type VerificationEntry,
} from '@/services/audience-contact-verification-api';

const RESEND_SECONDS = 30;

interface ContactCodeCheckProps {
    instituteId: string;
    audienceId: string;
    channel: VerificationChannel;
    entry: VerificationEntry;
    /** The Email / Phone input itself. "Send code" sits on the same line. */
    field: ReactNode;
    /** The email / phone currently typed in the field. */
    value: string;
    /** The lead's full name, for {{fullName}} in the email. */
    name?: string;
    /** The value that has been verified, if any. Editing the field un-verifies it. */
    verifiedValue: string | null;
    onVerified: (value: string) => void;
    disabled?: boolean;
}

/**
 * An Email or Phone input with its one-time-code step: [ input ][ Send code ], then the
 * code row under it. Used by the front desk's Add lead screen; the copy talks to the
 * staff member, who reads the code off the lead.
 */
export const ContactCodeCheck = ({
    instituteId,
    audienceId,
    channel,
    entry,
    field,
    value,
    name,
    verifiedValue,
    onVerified,
    disabled,
}: ContactCodeCheckProps) => {
    const trimmed = value.trim();
    const isVerified = !!trimmed && verifiedValue === trimmed;
    const [sentTo, setSentTo] = useState<string | null>(null);
    const [code, setCode] = useState('');
    const [busy, setBusy] = useState<'send' | 'check' | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [info, setInfo] = useState<string | null>(null);
    const [cooldown, setCooldown] = useState(0);
    const codeSent = !!sentTo && sentTo === trimmed;

    // A code sent to an older value no longer applies.
    useEffect(() => {
        if (sentTo && sentTo !== trimmed) {
            setSentTo(null);
            setCode('');
            setError(null);
            setInfo(null);
        }
    }, [trimmed, sentTo]);

    useEffect(() => {
        if (cooldown <= 0) return;
        const timer = setTimeout(() => setCooldown((c) => c - 1), 1000);
        return () => clearTimeout(timer);
    }, [cooldown]);

    const send = async () => {
        setBusy('send');
        setError(null);
        try {
            const result = await sendContactCode({
                instituteId,
                audienceId,
                channel,
                entry,
                value: trimmed,
                name: name?.trim() || undefined,
            });
            setSentTo(trimmed);
            setCode('');
            setCooldown(RESEND_SECONDS);
            setInfo(
                channel === 'EMAIL'
                    ? `Code sent to ${trimmed}. Ask the lead to read it out.`
                    : `Code sent on WhatsApp${result.sentFrom === 'VACADEMY' ? ' (from Vacademy)' : ''} to ${trimmed}. Ask the lead to read it out.`
            );
        } catch (e) {
            setError(e instanceof Error ? e.message : "Couldn't send the code.");
        } finally {
            setBusy(null);
        }
    };

    const check = async () => {
        setBusy('check');
        setError(null);
        try {
            const result = await checkContactCode({
                instituteId,
                audienceId,
                channel,
                value: trimmed,
                otp: code.trim(),
            });
            if (result.verified) {
                onVerified(trimmed);
                setInfo(null);
            } else {
                setError(result.message || 'That code is not right. Please check and try again.');
            }
        } catch (e) {
            setError(e instanceof Error ? e.message : "Couldn't check the code.");
        } finally {
            setBusy(null);
        }
    };

    return (
        <div className="flex flex-col gap-2">
            <div className="flex items-end gap-2">
                <div className="min-w-0 flex-1">{field}</div>
                {isVerified ? (
                    <span
                        className="flex h-10 shrink-0 items-center gap-1.5 rounded-md bg-success-50 px-3 text-caption font-medium text-success-700"
                        role="status"
                    >
                        <CheckCircle size={16} weight="fill" /> Verified
                    </span>
                ) : (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        className="h-10 shrink-0 sm:min-w-0"
                        disable={
                            disabled || busy !== null || !trimmed || (codeSent && cooldown > 0)
                        }
                        onClick={send}
                    >
                        <PaperPlaneTilt size={16} />
                        {busy === 'send'
                            ? 'Sending…'
                            : codeSent
                              ? cooldown > 0
                                  ? `Resend in ${cooldown}s`
                                  : 'Resend'
                              : 'Send code'}
                    </MyButton>
                )}
            </div>

            {codeSent && !isVerified && (
                <div className="flex flex-wrap items-center gap-2">
                    <MyInput
                        inputType="text"
                        inputPlaceholder="6-digit code"
                        input={code}
                        onChangeFunction={(e) =>
                            setCode(e.target.value.replace(/\D/g, '').slice(0, 6))
                        }
                        size="large"
                        className="w-36"
                    />
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        className="h-10 sm:min-w-0"
                        disable={disabled || busy !== null || code.trim().length < 6}
                        onClick={check}
                    >
                        {busy === 'check' ? 'Checking…' : 'Verify'}
                    </MyButton>
                </div>
            )}

            {(error || (info && !isVerified)) && (
                <span
                    className={cn('text-caption', error ? 'text-danger-600' : 'text-neutral-600')}
                >
                    {error || info}
                </span>
            )}
        </div>
    );
};

export default ContactCodeCheck;
