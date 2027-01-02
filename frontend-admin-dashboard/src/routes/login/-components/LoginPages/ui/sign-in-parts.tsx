import { useMemo, useState, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { CircleNotch } from '@phosphor-icons/react';
import { Initials } from '@/components/design-system/initials';
import { SearchField } from '@/components/design-system/search-field';
import { cn } from '@/lib/utils';

/** Between two ways in: "or continue with". */
export const OrLine = ({ children }: { children: ReactNode }) => (
    <div className="flex items-center gap-3 text-caption text-neutral-600">
        <span className="h-px flex-1 bg-neutral-200" />
        {children}
        <span className="h-px flex-1 bg-neutral-200" />
    </div>
);

/** The quiet choices under the main button: another way in, back, send again. */
export const OtherWays = ({ children }: { children: ReactNode }) => (
    <div className="flex flex-wrap items-center justify-center gap-x-5 gap-y-1">{children}</div>
);

export const quietLink =
    'rounded-sm py-1 text-body font-medium text-primary-600 underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed disabled:text-neutral-600 disabled:no-underline';

export const QuietLink = ({ className, ...props }: ButtonHTMLAttributes<HTMLButtonElement>) => (
    <button type="button" className={cn(quietLink, className)} {...props} />
);

/** What a button says while it works. */
export const Working = ({ children }: { children: ReactNode }) => (
    <>
        <CircleNotch aria-hidden className="size-4 animate-spin" />
        {children}
    </>
);

/** One digit of a code. Six of them share the width of the form. */
export const CodeBoxes = ({ children }: { children: ReactNode }) => (
    <div className="grid grid-cols-6 gap-2" dir="ltr">
        {children}
    </div>
);

export const codeBox = 'h-12 px-0 text-center text-h3 tabular-nums';

export interface Choice {
    id: string;
    name: string;
    /** A second line: the city, a short id. */
    detail?: string;
    logo?: string | null;
}

/** An institute's own logo, or its initials when there is none or it does not load. */
const ChoiceLogo = ({ name, logo }: { name: string; logo?: string | null }) => {
    const [broken, setBroken] = useState(false);
    if (!logo || broken) return <Initials name={name} className="rounded-md" />;
    return (
        <img
            src={logo}
            alt=""
            onError={() => setBroken(true)}
            className="size-9 shrink-0 rounded-md border border-neutral-200 bg-white object-contain p-0.5"
        />
    );
};

/** Long lists get a search field; short ones are read at a glance. */
const SEARCH_FROM = 8;

/** Pick one of the places somebody may open. All of them in view, not behind a menu. */
export function ChoiceList({
    label,
    choices,
    value,
    onChange,
    searchLabel,
    noMatch,
}: {
    label: string;
    choices: Choice[];
    value: string;
    onChange: (id: string) => void;
    searchLabel: string;
    noMatch: string;
}) {
    const [search, setSearch] = useState('');
    const shown = useMemo(() => {
        const wanted = search.trim().toLowerCase();
        if (!wanted) return choices;
        return choices.filter((choice) =>
            `${choice.name} ${choice.detail ?? ''}`.toLowerCase().includes(wanted)
        );
    }, [choices, search]);

    return (
        <div className="flex flex-col gap-3">
            {choices.length >= SEARCH_FROM && (
                <SearchField
                    fill
                    value={search}
                    placeholder={searchLabel}
                    aria-label={searchLabel}
                    onChange={(event) => setSearch(event.target.value)}
                    onClear={() => setSearch('')}
                />
            )}
            <div
                role="radiogroup"
                aria-label={label}
                className="flex max-h-96 flex-col divide-y divide-neutral-200 overflow-y-auto rounded-lg border border-neutral-200"
            >
                {shown.map((choice) => {
                    const picked = choice.id === value;
                    return (
                        <button
                            key={choice.id}
                            type="button"
                            role="radio"
                            aria-checked={picked}
                            onClick={() => onChange(choice.id)}
                            className={cn(
                                'relative flex w-full shrink-0 items-center gap-3 py-3 pe-4 ps-5 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring',
                                picked ? 'bg-neutral-50' : 'hover:bg-neutral-50'
                            )}
                        >
                            {picked && (
                                <span
                                    aria-hidden
                                    className="absolute inset-y-0 start-1.5 my-auto h-6 w-1 -skew-x-12 rounded-full bg-mark"
                                />
                            )}
                            <ChoiceLogo name={choice.name} logo={choice.logo} />
                            <span className="flex min-w-0 flex-1 flex-col">
                                <span
                                    className={cn(
                                        'break-words text-body text-neutral-900',
                                        picked ? 'font-semibold' : 'font-medium'
                                    )}
                                >
                                    {choice.name}
                                </span>
                                {choice.detail && (
                                    <span className="text-caption text-neutral-600">
                                        {choice.detail}
                                    </span>
                                )}
                            </span>
                        </button>
                    );
                })}
                {shown.length === 0 && (
                    <p className="px-4 py-6 text-center text-body text-neutral-600">{noMatch}</p>
                )}
            </div>
        </div>
    );
}
