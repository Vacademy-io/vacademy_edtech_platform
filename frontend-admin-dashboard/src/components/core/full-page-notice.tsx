import type { ReactNode } from 'react';
import { Strokes } from '../design-system/empty-state';

interface FullPageNoticeProps {
    title: string;
    children: ReactNode;
    tone?: 'neutral' | 'warning' | 'danger';
    /** One filled button first, then the others. */
    actions: ReactNode;
    /** A quieter way out, under the buttons. */
    foot?: ReactNode;
}

/** A page that has one thing to say: an error, no connection, a wrong address. */
export function FullPageNotice({
    title,
    children,
    tone = 'neutral',
    actions,
    foot,
}: FullPageNoticeProps) {
    return (
        <div className="flex h-screen w-full flex-col items-center overflow-y-auto bg-card px-4 py-12 text-center">
            <div className="my-auto flex w-full max-w-md flex-col items-center gap-5">
                <Strokes tone={tone} />
                <div className="flex flex-col gap-2">
                    <h1 className="text-h2-semibold text-neutral-900">{title}</h1>
                    <div className="text-pretty text-body text-neutral-600">{children}</div>
                </div>
                <div className="flex w-full flex-col flex-wrap justify-center gap-2 sm:flex-row">
                    {actions}
                </div>
                {foot}
            </div>
        </div>
    );
}

/** What went wrong, for the developer who caused it. Never shown to a customer. */
export function DevErrorDetails({ error }: { error?: unknown }) {
    if (!error || process.env.NODE_ENV !== 'development') return null;
    return (
        <pre className="max-h-48 w-full overflow-auto whitespace-pre-wrap break-all rounded-lg border border-neutral-200 bg-neutral-50 p-3 text-start font-mono text-caption text-neutral-700">
            {String(error)}
        </pre>
    );
}
