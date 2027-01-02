import type { ReactNode } from 'react';

/** The name of this step, a sentence about it, and the button that saves it. */
export const StepHeader = ({
    title,
    description,
    actions,
}: {
    title: ReactNode;
    description: ReactNode;
    actions: ReactNode;
}) => (
    <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between sm:gap-6">
        <div className="min-w-0">
            <h2 className="text-h3 text-neutral-900">{title}</h2>
            <p className="mt-0.5 max-w-prose text-pretty text-body text-neutral-600">
                {description}
            </p>
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>
    </div>
);
