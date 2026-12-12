/**
 * The words that usually go with each kind of institute. Only a suggestion for terms the institute
 * has not renamed itself; it is reviewed and saved on the Naming settings screen, never from here.
 */
import type { NamingSettingsType } from '@/routes/settings/-constants/terms';
import type { AdmissionKind } from './admission-setup';

export interface SuggestedWord {
    key: string;
    singular: string;
    plural: string;
}

export const SUGGESTED_WORDS: Record<AdmissionKind, SuggestedWord[]> = {
    SCHOOL: [
        { key: 'Course', singular: 'Class', plural: 'Classes' },
        { key: 'Session', singular: 'Academic year', plural: 'Academic years' },
        { key: 'Batch', singular: 'Section', plural: 'Sections' },
        { key: 'Learner', singular: 'Student', plural: 'Students' },
    ],
    UNIVERSITY: [
        { key: 'Course', singular: 'Programme', plural: 'Programmes' },
        { key: 'Session', singular: 'Academic year', plural: 'Academic years' },
        { key: 'Learner', singular: 'Student', plural: 'Students' },
    ],
    COACHING: [{ key: 'Learner', singular: 'Student', plural: 'Students' }],
};

/**
 * What the suggestion would change: only terms still on the system's own word. A term the institute
 * already renamed is theirs and is left alone.
 */
export function suggestedWordChanges(
    kind: AdmissionKind,
    settings: NamingSettingsType[]
): Array<SuggestedWord & { from: string }> {
    return SUGGESTED_WORDS[kind].flatMap((word) => {
        const current = settings.find((item) => item.key === word.key);
        if (!current) return [];
        // Saved terms come from older caches too, where a value can be missing altogether.
        const system = String(current.systemValue ?? '').trim();
        const custom = String(current.customValue ?? '').trim();
        if (!system) return [];
        const untouched = !custom || custom.toLowerCase() === system.toLowerCase();
        return untouched && system.toLowerCase() !== word.singular.toLowerCase()
            ? [{ ...word, from: system }]
            : [];
    });
}

/** The term list with the suggestion filled in, and whether anything changed. */
export function withSuggestedWords(
    kind: AdmissionKind,
    settings: NamingSettingsType[]
): { settings: NamingSettingsType[]; changed: boolean } {
    const changes = new Map(suggestedWordChanges(kind, settings).map((word) => [word.key, word]));
    return {
        changed: changes.size > 0,
        settings: settings.map((item) => {
            const word = changes.get(item.key);
            return word
                ? { ...item, customValue: word.singular, customPluralValue: word.plural }
                : item;
        }),
    };
}

const HANDOVER_KEY = 'admission-setup:suggested-words';

/** Leaves the kind for the Naming screen to pick up once, on its next opening in this tab. */
export function rememberSuggestedWords(kind: AdmissionKind): void {
    try {
        window.sessionStorage.setItem(HANDOVER_KEY, kind);
    } catch {
        /* Storage blocked: the Naming screen simply opens without the suggestion. */
    }
}

export function takeSuggestedWords(): AdmissionKind | null {
    try {
        const kind = window.sessionStorage.getItem(HANDOVER_KEY);
        window.sessionStorage.removeItem(HANDOVER_KEY);
        return kind === 'SCHOOL' || kind === 'UNIVERSITY' || kind === 'COACHING' ? kind : null;
    } catch {
        return null;
    }
}
