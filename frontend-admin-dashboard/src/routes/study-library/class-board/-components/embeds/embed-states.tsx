import type { Icon } from '@phosphor-icons/react';
import { Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';

/** A placed item while its content is on the way. */
export function EmbedLoading() {
    const { t } = useTranslation('classBoard');
    return (
        <div
            className="flex size-full items-center justify-center bg-neutral-900 text-neutral-400"
            role="status"
            aria-label={t('embed.loading')}
        >
            <Spinner size={28} className="animate-spin" />
        </div>
    );
}

/** A placed item whose content could not be shown. */
export function EmbedFailed({ message, title }: { message: string; title?: string }) {
    return (
        <div className="flex size-full flex-col items-center justify-center gap-2 bg-neutral-900 p-4 text-center text-neutral-300">
            <WarningCircle size={32} className="text-danger-500" />
            <p className="text-body">{message}</p>
            {title ? <p className="max-w-full truncate text-caption">{title}</p> : null}
        </div>
    );
}

/**
 * A tidy card: what the item is and its title. Used for slides the board has
 * no player for, and for items of a kind this build does not know.
 */
export function EmbedCard({
    icon: IconComponent,
    label,
    title,
    hint,
}: {
    icon: Icon;
    label: string;
    title: string;
    hint?: string;
}) {
    return (
        <div className="flex size-full items-center gap-4 overflow-hidden rounded-lg border border-neutral-300 bg-neutral-50 p-4">
            <span className="flex size-14 shrink-0 items-center justify-center rounded-lg bg-primary-100 text-primary-500">
                <IconComponent size={32} aria-hidden />
            </span>
            <span className="flex min-w-0 flex-1 flex-col gap-1">
                <span className="text-caption font-semibold uppercase text-neutral-500">
                    {label}
                </span>
                <span className="line-clamp-2 break-words text-subtitle font-semibold text-neutral-700">
                    {title || label}
                </span>
                {hint ? <span className="text-caption text-neutral-500">{hint}</span> : null}
            </span>
        </div>
    );
}
