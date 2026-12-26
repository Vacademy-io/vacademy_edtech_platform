import { ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { bg, playLook } from './palette';
import { PlayFamilyHome, PlayFamilyTabs } from './PlayFamilyHome';
import type { SkinModelProps } from './types';

/**
 * Cleaner Play: Play's shape, kept calm. The hero is washed with the
 * institute's lightest tint and the mascot waves from it; the CONTINUE button
 * is the institute's colour on a deep lip; every card is white on a cool
 * hairline and lip, with colour only in small places (an icon square, the
 * flame); the active tab is tinted with the institute's colour. A finished
 * quiz ends quietly, with no banner.
 */
export function CleanerPlayModel({ screen, brand, copy }: SkinModelProps) {
    const play = playLook(brand);
    const look: ClassicLook = {
        hero: { className: '' },
        card: { className: '' },
        button: bg(play.fill),
        avatar: true,
        raisedTools: true,
        tabs: <PlayFamilyTabs look={play} vivid={false} active={1} />,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    if (screen === 'result') return <ClassicResult brand={brand} copy={copy} look={look} />;
    return <PlayFamilyHome brand={brand} look={play} copy={copy} vivid={false} />;
}
