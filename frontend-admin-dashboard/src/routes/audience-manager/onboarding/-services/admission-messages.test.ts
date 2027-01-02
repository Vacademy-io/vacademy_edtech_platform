import { describe, expect, it } from 'vitest';
import {
    anotherMessage,
    draftOf,
    fill,
    inOrder,
    inviteDays,
    isChanged,
    problemOf,
    startFrom,
    type MessagePlan,
} from './admission-messages';
import { MESSAGE_LANGUAGES, MESSAGE_SETS } from './message-sets';
import type { OnboardingStepDTO } from './onboarding-service';

const step = (id: string, step_type: string) => ({ id, step_type }) as OnboardingStepDTO;
const STEPS = [
    step('form', 'FORM'),
    step('fee', 'PAYMENT'),
    step('docs', 'DOCUMENTS'),
    step('test', 'EXAM'),
    step('meet', 'INTERVIEW'),
    step('offer', 'SELECTION'),
    step('enrol', 'ENROL'),
];
const PLAN: MessagePlan = {
    language: 'en',
    time_zone: null,
    invite_on: false,
    invite_everybody: false,
    invite_after_days: 2,
    invite_every_days: 4,
    invite_stop_stages: [],
    invite_then_staff: false,
};

describe('ready-made messages', () => {
    it('can all be saved as they are, in every language', () => {
        for (const set of MESSAGE_SETS)
            for (const language of MESSAGE_LANGUAGES) {
                const { messages } = startFrom(set, language, STEPS, PLAN);
                expect(messages.length).toBeGreaterThan(12);
                for (const m of messages)
                    expect([m.subject, problemOf(m)]).toEqual([m.subject, null]);
            }
    });

    it('are only about the steps the process has', () => {
        const { messages } = startFrom('college', 'en', [step('form', 'FORM')], PLAN);
        expect(new Set(messages.map((m) => m.moment))).toEqual(
            new Set(['INVITE', 'STEP', 'ADMITTED'])
        );
        expect(messages.filter((m) => m.step_id).every((m) => m.step_id === 'form')).toBe(true);
    });
});

describe('the list', () => {
    it('says the day of each invitation and moves up when one is off', () => {
        const draft = startFrom('college', 'en', STEPS, PLAN);
        expect([...inviteDays(draft.messages, draft.plan).values()]).toEqual([2, 6, 10, 14]);
        draft.messages[1]!.on = false;
        expect([...inviteDays(draft.messages, draft.plan).values()]).toEqual([2, 6, 10]);
    });

    it('follows the steps and leaves out those of a removed step', () => {
        const { messages } = startFrom('school', 'en', STEPS, PLAN);
        messages.push(anotherMessage('STEP', STEPS[1], 'school', 'en'));
        const listed = inOrder(messages, [STEPS[2]!, STEPS[1]!]);
        expect(
            listed.filter((m) => m.moment === 'STEP').map((m) => `${m.step_id}${m.after_days}`)
        ).toEqual(['docs0', 'docs3', 'fee0', 'fee0', 'fee3']);
    });

    it('knows when something was changed', () => {
        const settings = {
            version: 1,
            saved: true,
            plan: PLAN,
            messages: [],
            whatsapp: null,
            open_enquiries: 0,
        };
        const draft = draftOf(settings);
        expect(isChanged(draft, draftOf(settings))).toBe(false);
        expect(isChanged({ ...draft, plan: { ...PLAN, invite_on: true } }, draft)).toBe(true);
    });
});

describe('a message', () => {
    const invite = anotherMessage('INVITE', undefined, 'school', 'en');
    it('says what is wrong with it', () => {
        expect(problemOf({ ...invite, body: 'Please apply.' })).toBe('link');
        expect(problemOf({ ...invite, body: 'Apply: {{link}}' })).toBe('whatsapp');
        expect(problemOf({ ...invite, body: 'Apply: {{link}}', by_whatsapp: false })).toBeNull();
        expect(problemOf({ ...invite, subject: 'For {{child}}' })).toBe('unknown');
        expect(problemOf({ ...invite, by_email: false, by_whatsapp: false })).toBe('channel');
    });
    it('is filled in for the preview', () => {
        expect(fill('Hi {{ name }}, {{other}}', { name: 'Asha' } as never)).toBe(
            'Hi Asha, {{other}}'
        );
    });
});
