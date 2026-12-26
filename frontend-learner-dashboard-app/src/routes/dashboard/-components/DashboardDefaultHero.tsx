import type { ReactNode } from "react";
import { CalendarBlank } from "@phosphor-icons/react";

interface DashboardDefaultHeroProps {
    /** The learner's initials, drawn on the tile beside the greeting. */
    initials: string;
    /** "Good morning, Naman" (or its loading placeholder). */
    greeting: ReactNode;
    /** One line under the greeting, e.g. "3 of 7 live sessions this week". */
    fact?: ReactNode;
    /** Today's date, already formatted for the learner's language. */
    dateText: string;
    /** Rows that belong with the greeting (today's review, notebook review). */
    children?: ReactNode;
}

/**
 * The home page's opening band in the default look (no skin picked): the
 * greeting on a soft wash of the institute's colour, with the day's review
 * rows inside it. Every label is in ink, so a pale brand colour only ever
 * tints the background. Other skins keep their own greeting row or hero.
 */
export function DashboardDefaultHero({
    initials,
    greeting,
    fact,
    dateText,
    children,
}: DashboardDefaultHeroProps) {
    return (
        <section
            // data-dflt-card: the band takes the default look's card corner and lift
            // (styles/default-theme.css), so it sits with the cards under it.
            data-dflt-card=""
            className="relative isolate overflow-hidden bg-gradient-to-br from-primary-100 via-primary-50 to-card px-5 py-6 sm:px-8 sm:py-8"
        >
            {/* Decoration only: two soft blooms and a pair of rings. */}
            <span
                aria-hidden
                className="pointer-events-none absolute -end-16 -top-28 -z-10 size-80 rounded-full bg-primary-200 opacity-60 blur-3xl"
            />
            <span
                aria-hidden
                className="pointer-events-none absolute -bottom-36 end-48 -z-10 size-64 rounded-full bg-primary-300 opacity-25 blur-3xl"
            />
            <span
                aria-hidden
                className="pointer-events-none absolute -end-24 top-1/2 -z-10 hidden size-96 -translate-y-1/2 rounded-full border border-primary-200 opacity-60 sm:block"
            />
            <span
                aria-hidden
                className="pointer-events-none absolute -end-8 top-1/2 -z-10 hidden size-64 -translate-y-1/2 rounded-full border border-primary-200 opacity-60 sm:block"
            />

            {/* The date drops under the greeting whenever the band is too narrow
                for both (a phone, or a tablet with the menu open): the greeting
                asks for two thirds of the row before it will share it. */}
            <div className="flex flex-wrap items-center gap-x-6 gap-y-4">
                <div className="flex min-w-0 flex-1 basis-2/3 items-center gap-4">
                    {/* Filled with the institute's colour; the letter takes the
                        theme's own readable ink for it (dark on a pale brand). */}
                    <span
                        aria-hidden
                        className="flex size-14 shrink-0 items-center justify-center rounded-2xl bg-primary text-h3 font-semibold text-primary-foreground shadow-sm sm:size-16"
                    >
                        {initials}
                    </span>
                    <div className="min-w-0">
                        {/* break-words: one long name wraps inside the band on a
                            narrow phone (the band clips what overflows it). */}
                        <h1 className="break-words text-h2 tracking-tight text-foreground sm:text-h1">
                            {greeting}
                        </h1>
                        {/* Softened ink, not the muted grey: grey is too faint
                            on the tinted wash for small text. */}
                        {fact ? (
                            <p className="mt-1 text-sm text-foreground/80">{fact}</p>
                        ) : null}
                    </div>
                </div>
                <p className="inline-flex shrink-0 items-center gap-2 rounded-full bg-card px-3.5 py-1.5 text-sm font-medium text-foreground shadow-xs ring-1 ring-primary-100">
                    <CalendarBlank
                        size={16}
                        weight="duotone"
                        className="shrink-0 text-primary-500"
                        aria-hidden
                    />
                    {dateText}
                </p>
            </div>

            {children ? (
                <div className="mt-5 flex flex-col gap-2 empty:hidden">{children}</div>
            ) : null}
        </section>
    );
}
