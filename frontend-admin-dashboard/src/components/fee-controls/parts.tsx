/**
 * Small pieces the fee control screens share: money and date text, the loading-failed and
 * nothing-here blocks, a figure tile, and the toast that says why the server refused.
 */
import { useCallback, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { formatCurrency, formatDate, formatDateTime } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { feeRefusal, localDay, serverInstant, serverMessage } from '@/services/fee-controls';
import { fallbackCurrency } from '@/utils/institute-currency';

export const FEE_CONTROLS_NS = 'feeControls';

/** An amount in the given currency, or the institute's own when none is given. */
export function money(amount: number | null | undefined, currency?: string | null): string {
    const value = typeof amount === 'number' && Number.isFinite(amount) ? amount : 0;
    return formatCurrency(value, (currency || fallbackCurrency()).toUpperCase());
}

/** A YYYY-MM-DD date as the same calendar day in the reader's language. */
export function dayText(iso: string | null | undefined): string {
    const day = localDay(iso);
    return day ? formatDate(day) : '';
}

/** The calendar day of a server date-time (UTC, no zone), in the reader's own zone. */
export function instantDayText(value: string | null | undefined): string {
    const instant = serverInstant(value);
    return instant ? formatDate(instant) : '';
}

/** A server date-time (UTC, no zone) in the reader's own time. */
export function whenText(value: string | null | undefined): string {
    const instant = serverInstant(value);
    return instant ? formatDateTime(instant) : '';
}

const MODE_INITIALISMS = new Set(['upi', 'neft', 'rtgs', 'imps', 'emi', 'pos', 'dd', 'ach']);

/** A payment mode code as people read it: BANK_TRANSFER → Bank transfer, UPI → UPI. */
export function modeText(mode: string | null | undefined, notSet: string): string {
    const code = (mode ?? '').trim();
    if (!code || code.toUpperCase() === 'NOT_SET') return notSet;
    // Initialisms are written as they are said: UPI, not Upi.
    const words = code
        .replace(/_/g, ' ')
        .toLowerCase()
        .split(' ')
        .map((word) => (MODE_INITIALISMS.has(word) ? word.toUpperCase() : word))
        .join(' ');
    return words.charAt(0).toUpperCase() + words.slice(1);
}

/**
 * Says why the server refused, in a toast: a short heading for a rule this app knows (books
 * locked, day closed, date limit, approval needed) with the server's own sentence under it,
 * or just the server's sentence, or the given fallback when the server said nothing.
 */
export function useFeeRefusalToast() {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    return useCallback(
        (error: unknown, fallback: string) => {
            const refusal = feeRefusal(error);
            if (!refusal) {
                toast.error(fallback);
                return;
            }
            if (!refusal.kind) {
                toast.error(refusal.message);
                return;
            }
            const hint = t(`refusal.hint.${refusal.kind}`, { defaultValue: '' });
            toast.error(t(`refusal.title.${refusal.kind}`), {
                description: hint ? `${refusal.message} ${hint}` : refusal.message,
                duration: 8000,
            });
        },
        [t]
    );
}

/** The server's sentence for an inline error, or the fallback. */
export const refusalText = (error: unknown, fallback: string): string =>
    serverMessage(error) ?? fallback;

export function LoadFailed({
    message,
    retryLabel,
    onRetry,
}: {
    message: string;
    retryLabel: string;
    onRetry: () => void;
}) {
    return (
        <Alert variant="destructive" role="alert">
            <AlertDescription className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <span>{message}</span>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className="shrink-0"
                    onClick={onRetry}
                >
                    {retryLabel}
                </MyButton>
            </AlertDescription>
        </Alert>
    );
}

export function NothingHere({
    title,
    body,
    children,
}: {
    title: string;
    body?: string;
    children?: ReactNode;
}) {
    return (
        <div className="flex flex-col items-center gap-3 rounded-lg border border-dashed border-neutral-300 p-6 text-center sm:p-8">
            <p className="text-subtitle font-semibold text-neutral-800">{title}</p>
            {body && <p className="max-w-xl text-body text-neutral-600">{body}</p>}
            {children}
        </div>
    );
}

/** One labelled figure. `tone` colours the value only; the label stays neutral. */
export function Figure({
    label,
    value,
    hint,
    tone = 'neutral',
}: {
    label: string;
    value: string;
    hint?: string;
    tone?: 'neutral' | 'success' | 'danger' | 'warning';
}) {
    return (
        <div className="flex min-w-0 flex-col gap-1 rounded-lg border border-neutral-200 bg-white p-4">
            <span className="text-caption text-neutral-600">{label}</span>
            <span
                className={cn(
                    'truncate text-h3 font-semibold tabular-nums',
                    tone === 'neutral' && 'text-neutral-800',
                    tone === 'success' && 'text-success-600',
                    tone === 'danger' && 'text-danger-600',
                    tone === 'warning' && 'text-warning-600'
                )}
            >
                {value}
            </span>
            {hint && <span className="text-caption text-neutral-500">{hint}</span>}
        </div>
    );
}
