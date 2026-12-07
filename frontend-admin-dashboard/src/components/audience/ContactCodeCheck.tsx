import { useEffect, useState } from 'react';
import { CheckCircle, PaperPlaneTilt, ShieldCheck } from '@phosphor-icons/react';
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
    /** The email / phone currently typed in the field. */
    value: string;
    /** The value that has been verified, if any. Editing the field un-verifies it. */
    verifiedValue: string | null;
    onVerified: (value: string) => void;
    disabled?: boolean;
}

/**
 * "Send code → type code → Verified" strip under an Email or Phone field. Used by the
 * front desk's Add lead screen; the copy talks to the staff member, who reads the
 * code off the lead.
 */
export const ContactCodeCheck = ({
    instituteId,
    audienceId,
    channel,
    entry,
    value,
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

    const what = channel === 'EMAIL' ? 'email' : 'WhatsApp number';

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

    if (isVerified) {
        return (
            <p className="flex items-center gap-1.5 text-caption font-medium text-success-700">
                <CheckCircle size={16} weight="fill" /> Verified
            </p>
        );
    }

    return (
        <div className="flex flex-col gap-2 rounded-md border border-neutral-200 bg-neutral-50 p-3">
            <span className="flex items-center gap-1.5 text-caption text-neutral-600">
                <ShieldCheck size={14} className="text-primary-500" />
                This list asks for a one-time code on this {what}.
            </span>
            {sentTo ? (
                <div className="flex flex-col gap-2 sm:flex-row sm:items-end">
                    <MyInput
                        inputType="text"
                        inputPlaceholder="6-digit code"
                        input={code}
                        onChangeFunction={(e) =>
                            setCode(e.target.value.replace(/\D/g, '').slice(0, 6))
                        }
                        size="medium"
                        className="w-full sm:w-40"
                    />
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={disabled || busy !== null || code.trim().length < 6}
                        onClick={check}
                    >
                        {busy === 'check' ? 'Checking…' : 'Verify'}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        disable={disabled || busy !== null || cooldown > 0}
                        onClick={send}
                    >
                        {cooldown > 0 ? `Resend in ${cooldown}s` : 'Resend code'}
                    </MyButton>
                </div>
            ) : (
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className="w-fit"
                    disable={disabled || busy !== null || !trimmed}
                    onClick={send}
                >
                    <PaperPlaneTilt size={16} /> {busy === 'send' ? 'Sending…' : 'Send code'}
                </MyButton>
            )}
            {(error || info) && (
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
