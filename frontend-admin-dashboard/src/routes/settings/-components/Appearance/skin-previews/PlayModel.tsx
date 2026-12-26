import { ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { Bar, Mascot } from './parts';
import { PLAY, bg, lip, merge, playLook } from './palette';
import { PlayFamilyHome, PlayFamilyTabs } from './PlayFamilyHome';
import type { SkinModelProps } from './types';

/**
 * Play: game-like and colourful. The hero is filled with the institute's
 * colour and the mascot waves from it; a gold CONTINUE button stands on it on
 * a deep lip; every card is tinted in the hue of what it is about (sky for
 * courses, grape for tests, coral for live classes, sun for reviews) and
 * stands on a lip of that hue; the active tab is filled with the institute's
 * colour and the other tabs keep their own hues. A finished quiz is cheered
 * with a green banner.
 */
export function PlayModel({ screen, brand, copy }: SkinModelProps) {
    const play = playLook(brand);
    const look: ClassicLook = {
        hero: { className: '' },
        card: { className: '' },
        button: bg(play.fill),
        avatar: true,
        raisedTools: true,
        tabs: <PlayFamilyTabs look={play} vivid active={1} />,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    if (screen === 'result') {
        return (
            <ClassicResult
                brand={brand}
                copy={copy}
                look={look}
                celebration={
                    <span
                        className="absolute inset-x-4 top-4 z-10 flex items-center gap-3 rounded-2xl px-4 py-3 text-white"
                        style={merge(bg(PLAY.success), lip(PLAY.successDeep))}
                    >
                        <Mascot className="h-14 w-9" />
                        <span className="flex flex-col gap-1.5">
                            <Bar className="h-4 w-44 bg-neutral-800" />
                            <Bar className="h-2.5 w-52 bg-neutral-700" />
                        </span>
                    </span>
                }
            />
        );
    }
    return <PlayFamilyHome brand={brand} look={play} copy={copy} vivid />;
}
