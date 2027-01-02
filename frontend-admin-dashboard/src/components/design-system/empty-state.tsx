import type { ReactNode } from 'react';
import { WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';

type EmptyTone = 'neutral' | 'warning' | 'danger';

const LIT: Record<EmptyTone, string> = {
    neutral: 'bg-primary-300',
    warning: 'bg-warning-400',
    danger: 'bg-danger-400',
};

/** The house mark for "nothing here": the menu's slanted stroke, three times, one of them lit. */
export const Strokes = ({ tone }: { tone: EmptyTone }) => (
    <span aria-hidden className="flex h-10 items-end gap-1.5">
        <span className="h-5 w-2 -skew-x-12 rounded-full bg-neutral-200" />
        <span className={cn('h-10 w-2 -skew-x-12 rounded-full', LIT[tone])} />
        <span className="h-7 w-2 -skew-x-12 rounded-full bg-neutral-200" />
    </span>
);

interface EmptyStateProps {
    /** What is missing, in plain words: "No leads yet". */
    title: ReactNode;
    /** What to do about it. */
    description?: ReactNode;
    /** The one button that fixes it. */
    action?: ReactNode;
    /** Inside a card or a table, where the page is not empty: words only, and less height. */
    compact?: boolean;
    /** Something is wrong, and the whole area says so. For one block among others: ErrorState. */
    tone?: EmptyTone;
    className?: string;
    children?: ReactNode;
}

/** Nothing to show: says so, and says what to do next. */
export function EmptyState({
    title,
    description,
    action,
    compact = false,
    tone = 'neutral',
    className,
    children,
}: EmptyStateProps) {
    return (
        <div
            role={tone === 'danger' ? 'alert' : undefined}
            className={cn(
                'flex w-full flex-col items-center justify-center px-6 text-center',
                compact ? 'gap-3 py-6' : 'gap-4 py-16',
                className
            )}
        >
            {(!compact || tone !== 'neutral') && <Strokes tone={tone} />}
            <div className="flex max-w-md flex-col gap-1">
                <p
                    className={cn(
                        'text-neutral-900',
                        compact ? 'text-body font-semibold' : 'text-title'
                    )}
                >
                    {title}
                </p>
                {description && (
                    <p className="text-pretty text-body text-neutral-600">{description}</p>
                )}
            </div>
            {action && (
                <div className="flex flex-wrap items-center justify-center gap-2">{action}</div>
            )}
            {children}
        </div>
    );
}

/** Something did not load: says what, and offers to try again. */
export function ErrorState({
    title,
    message,
    onRetry,
    retrying = false,
    className,
}: {
    title?: ReactNode;
    message?: ReactNode;
    onRetry?: () => void;
    retrying?: boolean;
    className?: string;
}) {
    const { t } = useTranslation('designSystem');
    return (
        <div
            role="alert"
            className={cn(
                'flex flex-wrap items-center gap-x-4 gap-y-3 rounded-xl border border-danger-200 bg-danger-50 px-4 py-3',
                className
            )}
        >
            <div className="flex min-w-0 flex-1 items-start gap-2.5">
                <WarningCircle size={20} className="mt-px shrink-0 text-danger-600" aria-hidden />
                <div className="min-w-0">
                    <p className="text-body font-semibold text-neutral-900">
                        {title ?? t('error.title')}
                    </p>
                    {message && <p className="break-words text-body text-neutral-700">{message}</p>}
                </div>
            </div>
            {onRetry && (
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    onClick={onRetry}
                    disable={retrying}
                >
                    {t('error.retry')}
                </MyButton>
            )}
        </div>
    );
}
