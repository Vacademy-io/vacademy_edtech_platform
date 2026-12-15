/** The messages a process sends to families: invitations to apply, and one or more per step. */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import type { OnboardingStepDTO } from './onboarding-service';
import {
    INVITE_PACE,
    readySet,
    type MessageLanguage,
    type MessageSetId,
    type ReadyMessage,
} from './message-sets';

export type Moment = 'INVITE' | 'STEP' | 'OFFER' | 'OFFER_EXPIRING' | 'ADMITTED';
export type Channel = 'WHATSAPP' | 'EMAIL';

export interface MessagePlan {
    language: string;
    time_zone: string | null;
    invite_on: boolean;
    invite_everybody: boolean;
    invite_after_days: number;
    invite_every_days: number;
    invite_stop_stages: string[];
    invite_then_staff: boolean;
}

export interface FamilyMessage {
    id: string | null;
    moment: Moment;
    step_id: string | null;
    after_days: number;
    on: boolean;
    by_whatsapp: boolean;
    by_email: boolean;
    subject: string;
    body: string;
    whatsapp_status?: string | null;
    older_wording_in_use?: boolean;
    sent?: number;
    failed?: number;
}

/** A message on screen. `key` tells new ones apart, which have no id yet. */
export interface DraftMessage extends FamilyMessage {
    key: string;
}

export interface MessageSettings {
    version: number;
    saved: boolean;
    plan: MessagePlan;
    messages: FamilyMessage[];
    whatsapp: string | null;
    open_enquiries: number;
}

export interface MessageDraft {
    plan: MessagePlan;
    messages: DraftMessage[];
}

export interface PersonMessages {
    paused: boolean;
    messages: { title: string | null; channel: string | null; status: string; at: string }[];
}

const url = (flowId: string, rest = '') =>
    `${BASE_URL}/admin-core-service/v1/admission-messages/${flowId}${rest}`;

export const messagesKey = (flowId: string) => ['admission-messages', flowId];
export const personMessagesKey = (flowId: string, userId: string) => [
    'admission-messages',
    flowId,
    'person',
    userId,
];

export const fetchMessages = async (flowId: string): Promise<MessageSettings> =>
    (await authenticatedAxiosInstance.get(url(flowId))).data;

export const saveMessages = async (
    flowId: string,
    version: number,
    draft: MessageDraft
): Promise<MessageSettings> =>
    (await authenticatedAxiosInstance.put(url(flowId), saveBody(version, draft))).data;

export const testMessage = async (
    flowId: string,
    messageId: string,
    channel: Channel
): Promise<{ channel: Channel; sent: boolean; sent_to: string | null; error: string | null }> =>
    (
        await authenticatedAxiosInstance.post(url(flowId, `/${messageId}/test`), null, {
            params: { channel },
        })
    ).data;

export const fetchPersonMessages = async (
    flowId: string,
    userId: string
): Promise<PersonMessages> =>
    (await authenticatedAxiosInstance.get(url(flowId, `/people/${userId}`))).data;

export const pausePersonMessages = (flowId: string, userId: string, paused: boolean) =>
    authenticatedAxiosInstance.put(url(flowId, `/people/${userId}/paused`), null, {
        params: { value: paused },
    });

export const BLANKS = [
    'name',
    'course',
    'intake',
    'institute',
    'last_date',
    'step',
    'link',
] as const;
export type Blank = (typeof BLANKS)[number];
export const MAX_BODY = 900;
export const MAX_SUBJECT = 150;

/** Steps the family does something in. The others are the staff's own work. */
export const FAMILY_STEP_TYPES: OnboardingStepDTO['step_type'][] = [
    'FORM',
    'PAYMENT',
    'DOCUMENTS',
    'EXAM',
    'INTERVIEW',
];
const ORDER: Moment[] = ['INVITE', 'STEP', 'OFFER', 'OFFER_EXPIRING', 'ADMITTED'];

const withKey = (message: FamilyMessage): DraftMessage => ({
    ...message,
    key: message.id ?? crypto.randomUUID(),
});

export const draftOf = (settings: MessageSettings): MessageDraft => ({
    plan: settings.plan,
    messages: settings.messages.map(withKey),
});

const made = (
    moment: Moment,
    ready: ReadyMessage | undefined,
    stepId: string | null = null
): DraftMessage =>
    withKey({
        id: null,
        moment,
        step_id: stepId,
        after_days: ready?.days ?? (moment === 'OFFER_EXPIRING' ? 2 : 0),
        on: !ready?.off,
        by_whatsapp: true,
        by_email: true,
        subject: ready?.subject ?? '',
        body: ready?.body ?? '',
    });

/** The whole ready-made set for the steps this process has. Nothing is saved or sent by this. */
export function startFrom(
    set: MessageSetId,
    language: MessageLanguage,
    steps: OnboardingStepDTO[],
    plan: MessagePlan
): MessageDraft {
    const ready = readySet(set, language);
    const pace = INVITE_PACE[set];
    const offers = steps.some((step) => step.step_type === 'SELECTION');
    return {
        plan: {
            ...plan,
            language,
            time_zone: Intl.DateTimeFormat().resolvedOptions().timeZone,
            invite_on: true,
            invite_after_days: pace.after,
            invite_every_days: pace.every,
            invite_then_staff: true,
        },
        messages: [
            ...ready.invites.map((m) => made('INVITE', m)),
            ...steps.flatMap((step) =>
                (ready.steps[step.step_type] ?? []).map((m) => made('STEP', m, step.id))
            ),
            ...(offers
                ? [made('OFFER', ready.offer), made('OFFER_EXPIRING', ready.offerExpiring)]
                : []),
            made('ADMITTED', ready.admitted),
        ],
    };
}

/** A further message, worded like the ready-made one for the same moment when there is one. */
export function anotherMessage(
    moment: Moment,
    step: OnboardingStepDTO | undefined,
    set: MessageSetId,
    language: string
): DraftMessage {
    const ready = readySet(set, language === 'hi' ? 'hi' : 'en');
    const text =
        moment === 'INVITE'
            ? ready.invites.at(-1)
            : moment === 'STEP'
              ? step && ready.steps[step.step_type]?.[0]
              : moment === 'OFFER'
                ? ready.offer
                : moment === 'OFFER_EXPIRING'
                  ? ready.offerExpiring
                  : ready.admitted;
    return { ...made(moment, text, step?.id ?? null), on: true };
}

/** In the order a family gets them, without those of a step that is gone. */
export function inOrder(messages: DraftMessage[], steps: OnboardingStepDTO[]): DraftMessage[] {
    const place = new Map(steps.map((step, index) => [step.id, index]));
    return messages
        .filter((m) => m.moment !== 'STEP' || place.has(m.step_id ?? ''))
        .map((m, index) => ({ m, index }))
        .sort(
            (a, b) =>
                ORDER.indexOf(a.m.moment) - ORDER.indexOf(b.m.moment) ||
                (place.get(a.m.step_id ?? '') ?? 0) - (place.get(b.m.step_id ?? '') ?? 0) ||
                (a.m.moment === 'INVITE' ? 0 : a.m.after_days - b.m.after_days) ||
                a.index - b.index
        )
        .map(({ m }) => m);
}

/** The day after the enquiry each invitation goes. One that is off is skipped, so the next moves up. */
export function inviteDays(messages: DraftMessage[], plan: MessagePlan): Map<string, number> {
    const days = new Map<string, number>();
    let day = plan.invite_after_days;
    for (const m of messages) {
        if (m.moment !== 'INVITE' || !m.on) continue;
        days.set(m.key, day);
        day += plan.invite_every_days;
    }
    return days;
}

export const saveBody = (version: number, draft: MessageDraft) => ({
    version,
    plan: draft.plan,
    messages: draft.messages.map((m) => ({
        id: m.id,
        moment: m.moment,
        step_id: m.step_id,
        after_days: m.after_days,
        on: m.on,
        by_whatsapp: m.by_whatsapp,
        by_email: m.by_email,
        subject: m.subject,
        body: m.body,
    })),
});

export const isChanged = (a: MessageDraft, b: MessageDraft) =>
    JSON.stringify(saveBody(0, a)) !== JSON.stringify(saveBody(0, b));

export type Problem =
    | 'subject'
    | 'body'
    | 'subjectLong'
    | 'bodyLong'
    | 'unknown'
    | 'link'
    | 'whatsapp'
    | 'channel';

const BLANK = /\{\{\s*([a-z_]+)\s*\}\}/g;

/** What the server would refuse, so that staff see it while they type. */
export function problemOf(m: FamilyMessage): Problem | null {
    const body = m.body.trim();
    if (!m.subject.trim()) return 'subject';
    if (m.subject.length > MAX_SUBJECT) return 'subjectLong';
    if (!body) return 'body';
    if (m.body.length > MAX_BODY) return 'bodyLong';
    const used = [...`${m.subject} ${body}`.matchAll(BLANK)].map((match) => match[1]);
    if (used.some((name) => !BLANKS.includes(name as Blank))) return 'unknown';
    if (m.moment === 'INVITE' && !/\{\{\s*link\s*\}\}/.test(body)) return 'link';
    if (m.by_whatsapp && (body.startsWith('{{') || body.endsWith('}}') || /\}\}\s*\{\{/.test(body)))
        return 'whatsapp';
    if (!m.by_whatsapp && !m.by_email) return 'channel';
    return null;
}

export const fill = (text: string, values: Record<Blank, string>) =>
    text.replace(BLANK, (all, name: string) => values[name as Blank] ?? all);
