import type { ReactNode } from 'react';
import { Check, WarningCircle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

export type StepState = 'done' | 'current' | 'error' | 'todo';

export interface StepItem {
    key: string;
    label: ReactNode;
    /** A few words more, only in the vertical list. */
    hint?: ReactNode;
    state: StepState;
    /** Leave out when the step cannot be opened from here. */
    onSelect?: () => void;
}

interface StepsProps {
    steps: readonly StepItem[];
    /** What the steps lead to, for screen readers. */
    label?: string;
    /** A list beside the form instead of a line above it. */
    vertical?: boolean;
    className?: string;
}

const STROKE: Record<StepState, string> = {
    done: 'bg-primary-300',
    current: 'bg-primary-500',
    error: 'bg-danger-500',
    todo: 'bg-neutral-200',
};

const LABEL: Record<StepState, string> = {
    done: 'text-neutral-700',
    current: 'font-semibold text-neutral-900',
    error: 'font-medium text-danger-700',
    todo: 'text-neutral-600',
};

/** The states of a plain wizard: everything before `current` is done, everything after is to come. */
export const stepStates = (count: number, current: number): StepState[] =>
    Array.from({ length: count }, (_, index) =>
        index < current ? 'done' : index === current ? 'current' : 'todo'
    );

/** The parts of a plain wizard from their names, for `<Steps steps={…}>`. */
export const wizardSteps = (labels: readonly string[], current: number): StepItem[] =>
    labels.map((label, index) => ({
        key: String(index),
        label,
        state: index < current ? 'done' : index === current ? 'current' : 'todo',
    }));

/**
 * Where someone is in a job with several parts. The menu's slanted stroke, once per part:
 * filled as far as they have come. One look for every wizard and every form with sections.
 */
export function Steps({ steps, label, vertical = false, className }: StepsProps) {
    return (
        <nav aria-label={label} className={className}>
            <ol className={cn('flex', vertical ? 'flex-col gap-0.5' : 'gap-1.5')}>
                {steps.map((step, index) => {
                    const mark =
                        step.state === 'done' ? (
                            <Check size={14} weight="bold" className="shrink-0 text-primary-600" />
                        ) : step.state === 'error' ? (
                            <WarningCircle size={16} className="shrink-0 text-danger-600" />
                        ) : (
                            <span className="shrink-0 tabular-nums">{index + 1}</span>
                        );
                    const content = vertical ? (
                        <>
                            <span
                                aria-hidden
                                className={cn(
                                    'w-1 shrink-0 -skew-x-12 self-stretch rounded-full',
                                    STROKE[step.state]
                                )}
                            />
                            <span className="flex min-w-0 flex-1 flex-col">
                                <span className={cn('text-body', LABEL[step.state])}>
                                    {step.label}
                                </span>
                                {step.hint && (
                                    <span className="text-caption text-neutral-600">
                                        {step.hint}
                                    </span>
                                )}
                            </span>
                            <span className="flex w-4 justify-center text-caption text-neutral-500">
                                {mark}
                            </span>
                        </>
                    ) : (
                        <>
                            <span
                                aria-hidden
                                className={cn(
                                    'h-1 w-full -skew-x-12 rounded-full transition-colors',
                                    STROKE[step.state]
                                )}
                            />
                            <span
                                className={cn(
                                    'flex w-full min-w-0 items-center gap-1.5 text-caption',
                                    LABEL[step.state]
                                )}
                            >
                                {mark}
                                {/* A phone has room for one name: the part they are in. */}
                                <span
                                    className={cn(
                                        'truncate',
                                        step.state !== 'current' && 'max-sm:sr-only'
                                    )}
                                >
                                    {step.label}
                                </span>
                            </span>
                        </>
                    );
                    const shape = vertical
                        ? 'flex w-full items-center gap-3 rounded-md px-2 py-2 text-start'
                        : 'flex w-full flex-col gap-1.5 rounded-sm text-start';
                    return (
                        <li
                            key={step.key}
                            aria-current={step.state === 'current' ? 'step' : undefined}
                            className={cn(!vertical && 'min-w-0 flex-1')}
                        >
                            {step.onSelect ? (
                                <button
                                    type="button"
                                    onClick={step.onSelect}
                                    className={cn(
                                        shape,
                                        'transition-colors hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                                        vertical && 'hover:bg-neutral-50'
                                    )}
                                >
                                    {content}
                                </button>
                            ) : (
                                <div className={shape}>{content}</div>
                            )}
                        </li>
                    );
                })}
            </ol>
        </nav>
    );
}
