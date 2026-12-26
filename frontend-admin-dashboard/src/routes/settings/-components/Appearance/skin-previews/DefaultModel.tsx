import { BookOpen, Brain, CalendarBlank, CaretRight, Play } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { Bar, Screen, TopBar } from './parts';
import { DEFAULT_LOOK, bg, fg, inkOnBrand, lift, merge } from './palette';
import type { SkinModelProps } from './types';

/**
 * Default: one soft page for the top bar and the content, with white cards
 * that float on it (no drawn edge, a soft shadow). Home opens with a greeting
 * band in a wash of the institute's colour: a filled letter tile, the name in
 * ink, the date and the day's review inside it. One solid brand button; no
 * tab bar on a phone.
 */
export function DefaultModel({ screen, brand, copy }: SkinModelProps) {
    if (screen === 'home') return <DefaultHome brand={brand} copy={copy} />;
    // The lesson and the result come from the shared layout, which reads only
    // the page colour and the flat top bar. The home-only fields are
    // placeholders (as in PlayModel): Default's home is DefaultHome below.
    const look: ClassicLook = {
        canvas: DEFAULT_LOOK.canvas,
        hero: { className: '' },
        card: { className: '' },
        button: bg(brand.solid),
        avatar: false,
        flatBar: true,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    return <ClassicResult brand={brand} copy={copy} look={look} />;
}

function DefaultHome({ brand, copy }: Pick<SkinModelProps, 'brand' | 'copy'>) {
    const letter = copy.name.charAt(0);
    const card = 'rounded-2xl bg-white';
    return (
        <Screen style={bg(DEFAULT_LOOK.canvas)}>
            <TopBar brand={brand} letter={letter} flat />
            <span className="flex flex-col gap-4 px-4 pt-1">
                {/* The greeting band. */}
                <span
                    className="flex flex-col gap-4 rounded-2xl p-5"
                    style={merge(lift(), {
                        backgroundImage: `linear-gradient(to bottom right, ${brand.tint100}, ${brand.tint50} 45%, white)`,
                    })}
                >
                    <span className="flex items-center gap-3">
                        <span
                            className="flex size-14 shrink-0 items-center justify-center rounded-2xl text-xl font-semibold shadow-sm"
                            style={merge(bg(brand.solid), fg(inkOnBrand(brand.solid)))}
                        >
                            {letter}
                        </span>
                        <span className="flex min-w-0 flex-col gap-2">
                            <span className="truncate text-2xl font-bold text-neutral-900">
                                {copy.greetingName}
                            </span>
                            <Bar className="h-2.5 w-40 bg-neutral-400" />
                        </span>
                    </span>
                    <span
                        className="flex h-9 w-fit items-center gap-2 rounded-full bg-white px-3.5 shadow-sm"
                        style={fg(brand.solid)}
                    >
                        <CalendarBlank size={16} weight="duotone" />
                        <Bar className="h-2.5 w-32 bg-neutral-800" />
                    </span>
                    <span
                        className="flex h-11 items-center gap-3 rounded-xl bg-white px-4 shadow-sm"
                        style={fg(brand.solid)}
                    >
                        <Brain size={18} weight="duotone" />
                        <Bar className="h-2.5 w-44 bg-neutral-800" />
                        <span className="flex-1" />
                        <CaretRight size={14} className="text-neutral-400 rtl:-scale-x-100" />
                    </span>
                </span>

                {/* Continue learning: the one solid button on the page. */}
                <span className={cn('flex flex-col gap-3 p-4', card)} style={lift()}>
                    <span className="flex items-center gap-3">
                        <span className="flex flex-1 flex-col gap-1.5">
                            <Bar className="h-4 w-32 bg-neutral-800" />
                            <Bar className="h-2.5 w-24 bg-neutral-300" />
                        </span>
                        <span
                            className="flex h-9 items-center gap-1.5 rounded-lg px-3 text-sm font-semibold"
                            style={merge(bg(brand.solid), fg(inkOnBrand(brand.solid)))}
                        >
                            <Play size={12} weight="fill" />
                            {copy.continueLabel}
                        </span>
                    </span>
                    <span className="flex flex-col gap-1 border-t border-neutral-100 pt-2">
                        {[0, 1].map((i) => (
                            <span key={i} className="flex items-center gap-3 py-1 ps-1">
                                <span
                                    className={cn(
                                        'flex size-6 shrink-0 items-center justify-center rounded-md text-xs font-bold',
                                        i > 0 && 'bg-neutral-100 text-neutral-500'
                                    )}
                                    style={
                                        i === 0
                                            ? merge(bg(brand.tint50), fg(brand.solid))
                                            : undefined
                                    }
                                >
                                    {i + 1}
                                </span>
                                <span className="flex flex-1 flex-col gap-1.5">
                                    <Bar
                                        className={cn(
                                            'h-3 bg-neutral-700',
                                            i === 0 ? 'w-52' : 'w-40'
                                        )}
                                    />
                                    <Bar className="h-2 w-36 bg-neutral-300" />
                                </span>
                                <CaretRight
                                    size={14}
                                    className="text-neutral-400 rtl:-scale-x-100"
                                />
                            </span>
                        ))}
                    </span>
                </span>

                {/* Courses: a cover, the name, progress in the brand colour, a tinted button. */}
                <span className="flex flex-col gap-3">
                    <span className="flex items-center justify-between px-1">
                        <Bar className="h-3.5 w-24 bg-neutral-800" />
                        <Bar className="h-2.5 w-16 bg-neutral-400" />
                    </span>
                    {[0, 1].map((i) => (
                        <span key={i} className={cn('flex gap-3 p-3', card)} style={lift()}>
                            <span
                                className="flex aspect-video w-28 shrink-0 items-center justify-center self-start rounded-xl"
                                style={
                                    i === 0
                                        ? merge(bg(brand.solid), fg(inkOnBrand(brand.solid)))
                                        : merge(bg(brand.tint100), fg(brand.solid))
                                }
                            >
                                <BookOpen size={26} weight="bold" />
                            </span>
                            <span className="flex min-w-0 flex-1 flex-col gap-2.5">
                                <Bar
                                    className={cn(
                                        'h-3.5 bg-neutral-800',
                                        i === 0 ? 'w-40' : 'w-28'
                                    )}
                                />
                                <span className="flex items-center gap-2">
                                    <span className="flex h-1.5 flex-1 overflow-hidden rounded-full bg-neutral-100">
                                        <span
                                            className={cn(
                                                'rounded-full',
                                                i === 0 ? 'w-1/2' : 'w-1/6'
                                            )}
                                            style={bg(brand.solid)}
                                        />
                                    </span>
                                    <Bar className="h-2.5 w-6 bg-neutral-700" />
                                </span>
                                <span
                                    className="flex h-8 items-center justify-center gap-1.5 rounded-lg"
                                    style={merge(bg(brand.tint50), fg(brand.solid))}
                                >
                                    <Play size={12} weight="fill" />
                                    <Bar className="h-2.5 w-16 bg-neutral-800" />
                                </span>
                            </span>
                        </span>
                    ))}
                </span>
            </span>
        </Screen>
    );
}
