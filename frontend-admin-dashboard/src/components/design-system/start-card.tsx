import type { ReactNode } from 'react';
import { CaretRight, type Icon } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

interface StartCardProps {
    icon?: Icon;
    title: ReactNode;
    /** One plain sentence: what you get. */
    description?: ReactNode;
    onClick: () => void;
    className?: string;
}

/**
 * One of several things to start or places to go. The whole card is the button. For picking a
 * value in a form use `ChoiceCard`; for a single link use `CardLink`.
 */
export const StartCard = ({
    icon: CardIcon,
    title,
    description,
    onClick,
    className,
}: StartCardProps) => (
    <button
        type="button"
        onClick={onClick}
        className={cn(
            'flex size-full items-start gap-3 rounded-xl border border-neutral-200 bg-white p-4 text-start transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
            className
        )}
    >
        {CardIcon && (
            <CardIcon size={20} aria-hidden className="mt-0.5 shrink-0 text-neutral-500" />
        )}
        <span className="min-w-0 flex-1">
            <span className="block text-title text-neutral-900">{title}</span>
            {description && (
                <span className="block text-pretty text-body text-neutral-600">{description}</span>
            )}
        </span>
        <CaretRight
            size={16}
            aria-hidden
            className="mt-1 shrink-0 text-neutral-400 rtl:rotate-180"
        />
    </button>
);
