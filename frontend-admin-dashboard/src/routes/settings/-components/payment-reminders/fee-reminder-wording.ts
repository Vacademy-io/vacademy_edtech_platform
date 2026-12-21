/**
 * Fee reminder wording (FEE_REMINDER_SETTING.messages): which messages exist, how they group on
 * the screen, and what gets saved. Only wording that differs from the default is saved, so an
 * institute that never touches a message keeps getting the latest default.
 */

export const FEE_MESSAGE_KEYS = [
    'BEFORE_SINGLE',
    'BEFORE_MULTI',
    'DUE_SINGLE',
    'DUE_MULTI',
    'OVERDUE_SINGLE',
    'OVERDUE_MULTI',
    'POPUP_DUE',
    'POPUP_OVERDUE',
] as const;

export type FeeMessageKey = (typeof FEE_MESSAGE_KEYS)[number];

/** Screen groups: before / on / after the due date, then the dashboard pop-up. */
export const FEE_MESSAGE_GROUPS: Array<{ id: string; keys: [FeeMessageKey, FeeMessageKey] }> = [
    { id: 'before', keys: ['BEFORE_SINGLE', 'BEFORE_MULTI'] },
    { id: 'due', keys: ['DUE_SINGLE', 'DUE_MULTI'] },
    { id: 'overdue', keys: ['OVERDUE_SINGLE', 'OVERDUE_MULTI'] },
    { id: 'popup', keys: ['POPUP_DUE', 'POPUP_OVERDUE'] },
];

/** GET /v1/fee-reminders/messages. */
export interface FeeReminderMessagesResponse {
    defaults: Record<string, string>;
    current: Record<string, string>;
    whatsapp: Array<{ key: string; name: string; body: string; params: string[] }>;
    placeholders: string[];
}

/** Compares wording the way the backend would see it: same text once line endings and ends match. */
export const sameWording = (a: string | undefined, b: string | undefined): boolean =>
    (a ?? '').replace(/\r\n?/g, '\n').trim() === (b ?? '').replace(/\r\n?/g, '\n').trim();

/**
 * The `messages` object to save: each known message whose text is not empty and not the default;
 * a message missing from `wording` and keys this screen does not know are kept as they were.
 * `keys` are the messages the screen knows (fee reminders by default; absence follow-up passes its own).
 */
export function messagesToSave<K extends string = FeeMessageKey>(
    wording: Partial<Record<K, string>>,
    defaults: Record<string, string>,
    previous: Record<string, string> | undefined,
    keys: readonly K[] = FEE_MESSAGE_KEYS as unknown as readonly K[]
): Record<string, string> {
    const known = new Set<string>(keys);
    const out: Record<string, string> = {};
    for (const [key, text] of Object.entries(previous ?? {})) {
        if (!known.has(key.toUpperCase()) && typeof text === 'string') out[key] = text;
    }
    for (const key of keys) {
        const text = wording[key];
        if (text === undefined) {
            // Not shown (wording not loaded): leave what was saved alone.
            const saved = Object.entries(previous ?? {}).find(([k]) => k.toUpperCase() === key)?.[1];
            if (typeof saved === 'string' && saved.trim() !== '') out[key] = saved;
            continue;
        }
        if (text.trim() === '' || sameWording(text, defaults[key])) continue;
        out[key] = text.replace(/\r\n?/g, '\n');
    }
    return out;
}
