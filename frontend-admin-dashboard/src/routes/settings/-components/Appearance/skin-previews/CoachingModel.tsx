import {
    ArrowRight,
    Bell,
    BookOpen,
    CalendarCheck,
    CaretDown,
    CaretRight,
    Exam,
    SidebarSimple,
    VideoCamera,
} from '@phosphor-icons/react';
import { ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { Avatar, Bar, BottomTabs, Screen } from './parts';
import { COACH_TONES, bg, edge, fg, merge } from './palette';
import type { SkinModelProps } from './types';

const TILE_ICONS = [BookOpen, VideoCamera, Exam, CalendarCheck];
const ROWS = [
    { width: 'w-32', percent: 60 },
    { width: 'w-24', percent: 25 },
    { width: 'w-28', percent: 0 },
];

/**
 * Coaching: a dark band with the learner's course opens the home, then a row of
 * coloured icons, the next class, and the courses as outlined rows with a
 * two-letter tile. White page, one hairline, no shadows; a tab bar on a phone.
 */
export function CoachingModel({ screen, brand, copy }: SkinModelProps) {
    if (screen === 'home') return <CoachingHome brand={brand} copy={copy} />;
    // The lesson and the result are the shared layout on a white page. The
    // home-only fields are placeholders (as in DefaultModel).
    const look: ClassicLook = {
        hero: { className: '' },
        card: { className: '' },
        button: bg(brand.solid),
        avatar: false,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    return <ClassicResult brand={brand} copy={copy} look={look} />;
}

function CoachingHome({ brand, copy }: Pick<SkinModelProps, 'brand' | 'copy'>) {
    const row = 'flex items-center gap-3 rounded-xl border border-neutral-200 bg-white p-3';
    return (
        <Screen>
            <span
                className="flex flex-col gap-3 px-4 pb-5 pt-2 text-white"
                style={bg(brand.coachHeader)}
            >
                <span className="flex h-10 items-center gap-3">
                    <SidebarSimple size={20} />
                    <span className="flex-1" />
                    <Bell size={20} />
                    <Avatar
                        letter={copy.name.charAt(0)}
                        style={merge(bg(brand.coachSoft), fg(brand.coachInk))}
                    />
                </span>
                <span className="truncate text-base">{copy.greetingName}</span>
                <span className="flex items-center gap-3">
                    <Bar className="h-5 w-56 bg-white" />
                    <CaretDown size={16} weight="fill" />
                </span>
                <span className="block h-1.5 w-full rounded-full bg-white/20">
                    <span className="block h-full w-1/2 rounded-full" style={bg(brand.tint300)} />
                </span>
                <span className="mt-1 flex h-11 items-center justify-center gap-2 rounded-lg bg-white text-base font-semibold text-neutral-900">
                    {copy.continueLabel}
                    <ArrowRight size={16} className="rtl:-scale-x-100" />
                </span>
            </span>
            <span className="flex flex-col gap-4 px-4 pt-5">
                <span className="grid grid-cols-4 gap-2">
                    {TILE_ICONS.map((Icon, i) => {
                        const tone = COACH_TONES[i]!;
                        return (
                            <span key={i} className="flex flex-col items-center gap-2">
                                <span
                                    className="flex size-14 items-center justify-center rounded-2xl"
                                    style={merge(bg(tone.soft), fg(tone.ink))}
                                >
                                    <Icon size={30} weight="duotone" />
                                </span>
                                <Bar className="h-2 w-12 bg-neutral-500" />
                            </span>
                        );
                    })}
                </span>
                <Bar className="mt-1 h-4 w-40 bg-neutral-800" />
                <span className={row}>
                    <span
                        className="flex size-12 shrink-0 items-center justify-center rounded-xl"
                        style={merge(bg(COACH_TONES[0].soft), fg(COACH_TONES[0].ink))}
                    >
                        <VideoCamera size={24} weight="duotone" />
                    </span>
                    <span className="flex flex-1 flex-col gap-2">
                        <Bar className="h-3 w-20 bg-neutral-800" />
                        <Bar className="h-2.5 w-44 bg-neutral-400" />
                    </span>
                    <CaretRight size={16} className="text-neutral-500 rtl:-scale-x-100" />
                </span>
                <span
                    className="flex h-11 items-center justify-center rounded-lg border"
                    style={edge(brand.coachInk)}
                >
                    <Bar className="h-3 w-28" style={bg(brand.coachInk)} />
                </span>
                {ROWS.map(({ width, percent }, i) => (
                    <span key={i} className={row}>
                        <span
                            className="flex size-12 shrink-0 items-center justify-center rounded-lg"
                            style={bg(brand.coachSoft)}
                        >
                            <Bar className="h-3.5 w-5" style={bg(brand.coachInk)} />
                        </span>
                        <span className="flex-1">
                            <Bar className={`h-3.5 bg-neutral-800 ${width}`} />
                        </span>
                        <span className="flex w-14 flex-col items-end gap-1 text-xs font-semibold text-neutral-800">
                            {percent}%
                            <span className="block h-1 w-full rounded-full bg-neutral-200">
                                <span
                                    className="block h-full rounded-full"
                                    style={merge(bg(brand.coachInk), { width: `${percent}%` })}
                                />
                            </span>
                        </span>
                        <CaretRight size={16} className="text-neutral-500 rtl:-scale-x-100" />
                    </span>
                ))}
            </span>
            <BottomTabs active={0} activeBg="transparent" activeInk={brand.coachInk} />
        </Screen>
    );
}
