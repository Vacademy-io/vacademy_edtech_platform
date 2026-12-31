import { CircleNotch } from '@phosphor-icons/react';

export const GeneratingState = ({
    title,
    subtitle,
}: {
    title: string;
    subtitle?: string;
}) => (
    <div
        role="status"
        className="flex w-full flex-col items-center gap-3 rounded-xl border border-neutral-200 bg-card px-6 py-10 text-center"
    >
        <CircleNotch size={24} className="animate-spin text-primary-500" aria-hidden />
        <div className="flex flex-col gap-1">
            <p className="text-title text-neutral-900">{title}</p>
            {subtitle && <p className="text-body text-neutral-600">{subtitle}</p>}
        </div>
    </div>
);
