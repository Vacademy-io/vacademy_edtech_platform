import type { ReactNode } from 'react';

/**
 * What a setting does, in points, beside or under its switch. Text only: it is there to be read
 * once, so it sits back on a quiet ground.
 */
export function Explainers({ children }: { children: ReactNode }) {
    return (
        <div className="grid gap-x-8 gap-y-5 rounded-lg bg-neutral-50 p-4 md:grid-cols-2">
            {children}
        </div>
    );
}

export function Explainer({ title, points }: { title: string; points: readonly string[] }) {
    return (
        <div>
            <h3 className="text-body font-semibold text-neutral-900">{title}</h3>
            <ul className="mt-1.5 list-disc space-y-1 ps-4 text-body text-neutral-700">
                {points.map((point) => (
                    <li key={point}>{point}</li>
                ))}
            </ul>
        </div>
    );
}
