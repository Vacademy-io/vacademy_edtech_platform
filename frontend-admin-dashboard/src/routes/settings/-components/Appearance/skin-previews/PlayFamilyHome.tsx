import {
    ArrowRight,
    BookOpen,
    Brain,
    CaretRight,
    Fire,
    Play,
    Trophy,
    VideoCamera,
    type Icon,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { Bar, BottomTabs, Mascot, Screen, TopBar } from './parts';
import {
    PLAY,
    PLAY_TONES,
    bg,
    edge,
    fg,
    lip,
    merge,
    type BrandPalette,
    type PlayLook,
    type PlayTone,
} from './palette';
import type { ModelCopy } from './types';

/*
 * The home screen Play and Cleaner Play share. In the learner app the two are
 * one layout: Cleaner Play is the clean version (a hero washed with the
 * institute's colour, white cards on a cool hairline), and Play paints the
 * same screen in colour (the hero filled with the institute's colour, a gold
 * button standing on it, every card tinted in the hue of what it is about).
 * So one drawing takes `vivid`, as the learner app's own screens do.
 */

interface PlayFamilyTabsProps {
    look: PlayLook;
    vivid: boolean;
    /** 0 Home, 1 Learn. */
    active: 0 | 1;
}

/** The tab bar: Play fills the active tab and colours the rest, Cleaner Play tints it. */
export function PlayFamilyTabs({ look, vivid, active }: PlayFamilyTabsProps) {
    if (!vivid) return <BottomTabs active={active} activeBg={look.soft} activeInk={look.ink} />;
    return (
        <BottomTabs
            active={active}
            activeBg={look.fill}
            activeInk={look.fg}
            idleInks={[
                look.ink,
                PLAY_TONES.sky.ink,
                PLAY_TONES.grape.ink,
                PLAY_TONES.mint.ink,
            ]}
        />
    );
}

interface PlayFamilyHomeProps {
    brand: BrandPalette;
    look: PlayLook;
    copy: ModelCopy;
    /** Play proper: the colourful one. */
    vivid: boolean;
}

interface Tile {
    icon: Icon;
    count: string;
    /** The hue Play tints this card in. */
    tone: PlayTone;
    /** The soft square behind the icon on Cleaner Play's white card. */
    quiet: PlayTone;
}

const TILES: ReadonlyArray<Tile> = [
    { icon: BookOpen, count: '6', tone: PLAY_TONES.sky, quiet: PLAY_TONES.sky },
    { icon: Trophy, count: '2', tone: PLAY_TONES.grape, quiet: PLAY_TONES.sun },
];

export function PlayFamilyHome({ brand, look, copy, vivid }: PlayFamilyHomeProps) {
    /** A card: tinted in its hue on a coloured lip (Play), or white on a cool one. */
    const card = (tone: PlayTone) =>
        vivid
            ? merge(bg(tone.soft), edge(tone.line), lip(tone.lip, 3))
            : merge(edge(look.line), lip(look.lineDeep, 3));
    /** The square that holds a card's icon. */
    const iconSquare = (tone: PlayTone, quiet: PlayTone) =>
        vivid ? merge(fg(tone.ink), lip(tone.lip, 2)) : merge(bg(quiet.soft), fg(quiet.ink));
    const caret = (tone: PlayTone) => fg(vivid ? tone.ink : PLAY.muted);
    const chip = cn(
        'flex h-9 items-center gap-2 rounded-full bg-white px-3',
        vivid ? 'shadow-sm' : 'border'
    );
    const chipEdge = vivid ? undefined : edge(look.line);
    const sun = PLAY_TONES.sun;
    const coral = PLAY_TONES.coral;

    return (
        <Screen>
            <TopBar brand={brand} letter={copy.name.charAt(0)} raisedTools />
            <span className="flex flex-col gap-4 px-7 pt-6">
                <span
                    className="relative block overflow-hidden rounded-3xl border p-4"
                    style={
                        vivid
                            ? merge(bg(look.fill), edge(look.fill), lip(look.deep, 5))
                            : merge(bg(look.soft), edge(look.tint))
                    }
                >
                    <span
                        className={cn(
                            'absolute -start-12 -top-14 size-44 rounded-full',
                            vivid && 'bg-white/15'
                        )}
                        style={vivid ? undefined : bg(look.tint)}
                    />
                    <span className="relative flex items-center gap-3">
                        <Mascot className="h-24 w-16" />
                        <span
                            className="min-w-0 flex-1 text-2xl font-black leading-tight"
                            style={fg(vivid ? look.fg : PLAY.ink)}
                        >
                            {copy.greetingName}!
                        </span>
                    </span>
                    <span className="relative mt-3 flex items-center gap-2">
                        <span className={chip} style={chipEdge}>
                            <Fire size={16} weight="fill" style={fg(PLAY_TONES.tangerine.fill)} />
                            <Bar className="h-2.5 w-16 bg-neutral-700" />
                        </span>
                        <span className={chip} style={chipEdge}>
                            <span
                                className="size-5 rounded-full border-4"
                                style={edge(look.tint)}
                            />
                            <Bar className="h-2.5 w-14 bg-neutral-500" />
                        </span>
                    </span>
                    <span
                        className="relative mt-4 flex h-24 items-center gap-3 rounded-2xl px-4"
                        style={
                            vivid
                                ? merge(bg(look.pop), fg(look.popFg), lip(look.popDeep, 5))
                                : merge(bg(look.fill), fg(look.fg), lip(look.deep, 5))
                        }
                    >
                        <span
                            className="flex size-12 shrink-0 items-center justify-center rounded-full bg-white"
                            style={
                                vivid
                                    ? merge(bg(look.popChip), fg(look.popChipFg))
                                    : fg(look.ink)
                            }
                        >
                            <Play size={22} weight="fill" className="rtl:-scale-x-100" />
                        </span>
                        <span className="flex min-w-0 flex-1 flex-col gap-2">
                            <span className="truncate text-2xl font-black uppercase leading-none tracking-wide">
                                {copy.continueLabel}
                            </span>
                            <Bar
                                className="h-2.5 w-36 opacity-80"
                                style={bg(vivid ? look.popFg : look.fg)}
                            />
                        </span>
                        <ArrowRight size={18} weight="bold" className="rtl:-scale-x-100" />
                    </span>
                </span>
                <span
                    className="flex h-14 items-center gap-3 rounded-2xl border bg-white px-4"
                    style={card(sun)}
                >
                    <span
                        className="flex size-9 shrink-0 items-center justify-center rounded-full"
                        style={
                            vivid
                                ? merge(bg(sun.fill), fg(sun.fg))
                                : merge(bg(look.soft), fg(look.ink))
                        }
                    >
                        <Brain size={18} />
                    </span>
                    <Bar className="h-3.5 w-44 bg-neutral-800" />
                    <span className="flex-1" />
                    <CaretRight size={14} className="rtl:-scale-x-100" style={caret(sun)} />
                </span>
                <span className="grid grid-cols-2 gap-4">
                    {TILES.map(({ icon: TileIcon, count, tone, quiet }) => (
                        <span
                            key={count}
                            className="flex flex-col gap-2 rounded-2xl border bg-white p-3"
                            style={card(tone)}
                        >
                            <span className="flex items-center justify-between">
                                <span
                                    className="flex size-10 items-center justify-center rounded-xl bg-white"
                                    style={iconSquare(tone, quiet)}
                                >
                                    <TileIcon size={22} weight="duotone" />
                                </span>
                                <CaretRight
                                    size={14}
                                    className="rtl:-scale-x-100"
                                    style={caret(tone)}
                                />
                            </span>
                            <span
                                className="text-3xl font-black leading-none"
                                style={fg(PLAY.ink)}
                            >
                                {count}
                            </span>
                            <Bar
                                className={cn('h-2.5 w-20', !vivid && 'bg-neutral-400')}
                                style={vivid ? bg(tone.ink) : undefined}
                            />
                        </span>
                    ))}
                </span>
                <span
                    className="flex h-20 items-center gap-3 rounded-2xl border bg-white px-4"
                    style={card(coral)}
                >
                    <span
                        className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-white"
                        style={iconSquare(coral, coral)}
                    >
                        <VideoCamera size={22} weight="duotone" />
                    </span>
                    <span className="flex flex-1 flex-col gap-2">
                        <Bar className="h-3.5 w-28" style={bg(vivid ? coral.ink : look.ink)} />
                        <Bar
                            className={cn('h-2.5 w-36', vivid ? 'opacity-70' : 'bg-neutral-400')}
                            style={vivid ? bg(coral.ink) : undefined}
                        />
                    </span>
                    <CaretRight size={14} className="rtl:-scale-x-100" style={caret(coral)} />
                </span>
            </span>
            <PlayFamilyTabs look={look} vivid={vivid} active={0} />
        </Screen>
    );
}
