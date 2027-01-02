import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import {
    isRemindLaterActive,
    REMIND_LATER_MS,
    REMIND_LATER_PREFIX,
    remindLater,
    secondStepNotice,
} from './second-step-notice';
import { readSecondStepStatus } from './second-step-settings';

const NOW = new Date('2026-12-24T10:00:00Z');
const START = '2026-12-31T18:30:00Z';

const decide = (over: Record<string, unknown> = {}, now = NOW) =>
    secondStepNotice(
        readSecondStepStatus({
            mode: 'LOG',
            applies: true,
            totp_enabled: false,
            methods: ['EMAIL', 'WHATSAPP'],
            email_hint: 'jo***@e***.com',
            phone_hint: '******42',
            enforce_from: START,
            email_confirmed: false,
            phone_confirmed: false,
            ...over,
        }),
        now
    );

describe('secondStepNotice', () => {
    it('announces the day before the step starts', () => {
        expect(decide()).toEqual({
            kind: 'CHECK_ADDRESS',
            channel: 'EMAIL',
            hint: 'jo***@e***.com',
            startsAt: new Date(START),
        });
    });

    it.each([
        ['the day has come', { enforce_from: '2026-12-24T10:00:00Z' }],
        ['the day has passed', { enforce_from: '2026-12-01T00:00:00Z' }],
        ['the step is on for this person', { mode: 'ENFORCE' }],
        ['the step is on without a date', { mode: 'ENFORCE', enforce_from: undefined }],
    ])('says it has started when %s', (_name, over) => {
        expect(decide(over)).toMatchObject({ kind: 'CHECK_ADDRESS', startsAt: null });
    });

    it.each([
        ['the step is off', { mode: 'OFF' }],
        ['it does not apply', { applies: false }],
        ['an authenticator app is on', { totp_enabled: true }],
        ['no day is announced', { enforce_from: undefined }],
        ['the announced day is not a date', { enforce_from: 'soon' }],
        ['the email is confirmed', { email_confirmed: true }],
        ['the only number is confirmed', { email_hint: undefined, phone_confirmed: true }],
    ])('shows nothing when %s', (_name, over) => {
        expect(decide(over)).toBeNull();
    });

    it.each(['LOG', 'ENFORCE'])('shows nothing in %s mode without the new fields', (mode) => {
        const older = {
            mode,
            enforce_from: undefined,
            email_confirmed: undefined,
            phone_confirmed: undefined,
        };
        expect(decide(older)).toBeNull();
        expect(decide({ ...older, email_hint: undefined, phone_hint: undefined })).toBeNull();
    });

    it('shows nothing without a status', () => {
        expect(secondStepNotice(undefined, NOW)).toBeNull();
        expect(secondStepNotice(null, NOW)).toBeNull();
    });

    it('uses WhatsApp only when there is no email', () => {
        expect(decide({ email_hint: undefined })).toMatchObject({
            channel: 'WHATSAPP',
            hint: '******42',
        });
        expect(decide({ phone_confirmed: true })).toMatchObject({ channel: 'EMAIL' });
    });

    it('says when there is no address', () => {
        expect(decide({ email_hint: undefined, phone_hint: undefined })).toEqual({
            kind: 'NO_ADDRESS',
        });
    });
});

describe('remind me later', () => {
    const now = NOW.getTime();
    beforeEach(() => localStorage.clear());

    it('lasts a day, for that person only', () => {
        expect(isRemindLaterActive('user-1', now)).toBe(false);
        remindLater('user-1', now);
        expect(isRemindLaterActive('user-1', now + REMIND_LATER_MS - 1)).toBe(true);
        expect(isRemindLaterActive('user-1', now + REMIND_LATER_MS)).toBe(false);
        expect(isRemindLaterActive('user-2', now)).toBe(false);
    });

    it('ignores a stored value that is not a time within a day', () => {
        localStorage.setItem(`${REMIND_LATER_PREFIX}user-1`, 'forever');
        expect(isRemindLaterActive('user-1', now)).toBe(false);
        localStorage.setItem(`${REMIND_LATER_PREFIX}user-1`, String(now + 2 * REMIND_LATER_MS));
        expect(isRemindLaterActive('user-1', now)).toBe(false);
    });
});
