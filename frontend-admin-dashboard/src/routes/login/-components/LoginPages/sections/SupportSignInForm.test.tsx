import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import {
    getSupportRecord,
    SignInStepError,
    SUPPORT_SIGN_IN_PREFIX,
    type SecondStepChallenge,
} from '@/lib/auth/sign-in-step';
import { SecondStepCard } from './SecondStepCard';
import { SecondStepForm, SECOND_STEP_TEXT } from './SecondStepForm';
import { SUPPORT_SIGN_IN_SCREEN, SUPPORT_SIGN_IN_TEXT as TEXT } from './SupportSignInForm';

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

const KEY = `${SUPPORT_SIGN_IN_PREFIX}${window.location.host}`;
const REASON = 'Report shows a wrong total';
const tokens = { accessToken: 'a', refreshToken: 'r' };
const challenge: SecondStepChallenge = {
    second_step_required: true,
    challenge: 'ch',
    methods: ['EMAIL', 'TOTP'],
    email_hint: 's***@example.com',
    phone_hint: null,
    expires_in: 600,
    support_sign_in: true,
};

const hold = (over: Record<string, unknown> = {}) =>
    localStorage.setItem(
        KEY,
        JSON.stringify({
            email: 'dev@example.com',
            value: 'pass-1',
            endsAt: Date.now() + 60 * 60 * 1000,
            accountsLeft: 3,
            accounts: 5,
            ...over,
        })
    );

describe('support sign-in on the second step', () => {
    let host: HTMLDivElement;
    let root: Root;
    const api = { send: vi.fn(), verify: vi.fn() };
    const supportApi = { send: vi.fn(), verify: vi.fn(), continueWithPass: vi.fn() };
    const onSignedIn = vi.fn();
    const onBack = vi.fn();
    const onSessionLimit = vi.fn();

    const open = (over: Partial<SecondStepChallenge> = {}, handleLimit = true) =>
        act(async () =>
            root.render(
                <SecondStepForm
                    challenge={{ ...challenge, ...over }}
                    api={api}
                    supportApi={supportApi}
                    supportForm={SUPPORT_SIGN_IN_SCREEN}
                    onSignedIn={onSignedIn}
                    onBack={onBack}
                    onSessionLimit={handleLimit ? onSessionLimit : undefined}
                />
            )
        );
    const button = (label: string) =>
        Array.from(host.querySelectorAll('button')).find((b) => b.textContent === label);
    const click = (label: string) => act(async () => button(label)!.click());
    const field = (name: string) =>
        host.querySelector(`[name="${name}"]`) as HTMLInputElement | HTMLTextAreaElement | null;
    const fill = (name: string, value: string) =>
        act(async () => {
            const element = field(name)!;
            const proto = element.tagName === 'TEXTAREA' ? HTMLTextAreaElement : HTMLInputElement;
            Object.getOwnPropertyDescriptor(proto.prototype, 'value')!.set!.call(element, value);
            element.dispatchEvent(new Event('input', { bubbles: true }));
        });
    const alertText = () => host.querySelector('[role="alert"]')?.textContent;
    const inSupport = () => host.querySelector('[data-state="support-sign-in"]') !== null;

    /** From the link to a code that is ready to be sent. */
    const reachCode = async () => {
        await open();
        await click(TEXT.title);
        await fill('support-email', 'dev@example.com');
        await click(TEXT.send);
        await fill('support-code', '1234 5678');
        await fill('support-reason', REASON);
    };

    beforeEach(() => {
        vi.useFakeTimers();
        localStorage.clear();
        host = document.body.appendChild(document.createElement('div'));
        root = createRoot(host);
        [api, supportApi].forEach((group) => Object.values(group).forEach((fn) => fn.mockReset()));
        [onSignedIn, onBack, onSessionLimit].forEach((fn) => fn.mockReset());
        api.send.mockResolvedValue({
            channel: 'EMAIL',
            resendAfter: 30,
            emailHint: null,
            phoneHint: null,
        });
        supportApi.send.mockResolvedValue({ resendAfter: 30 });
        supportApi.verify.mockResolvedValue(tokens);
        supportApi.continueWithPass.mockResolvedValue(tokens);
    });
    afterEach(async () => {
        await act(async () => root.unmount());
        host.remove();
        vi.useRealTimers();
    });

    it.each([undefined, null, false])('shows nothing when the offer is %s', async (offer) => {
        hold();
        await open({ support_sign_in: offer });
        expect(inSupport()).toBe(false);
        expect(host.textContent).not.toContain(TEXT.title);
        expect(api.send).toHaveBeenCalledTimes(1);
    });

    it('is not part of the bare form, whatever the server and this browser say', async () => {
        hold();
        await act(async () =>
            root.render(
                <SecondStepForm
                    challenge={challenge}
                    api={api}
                    supportApi={supportApi}
                    onSignedIn={onSignedIn}
                    onBack={onBack}
                />
            )
        );
        expect(inSupport()).toBe(false);
        expect(host.textContent).not.toContain(TEXT.title);
        expect(api.send).toHaveBeenCalledTimes(1);
    });

    it('comes with the card of the full-page sign-in screens', async () => {
        await act(async () =>
            root.render(
                <SecondStepCard
                    challenge={challenge}
                    api={api}
                    supportApi={supportApi}
                    onSignedIn={onSignedIn}
                    onBack={onBack}
                />
            )
        );
        expect(button(TEXT.title)).toBeTruthy();
        await click(TEXT.title);
        expect(inSupport()).toBe(true);
    });

    it('offers a link, and sends the usual code, in a browser that never used it', async () => {
        await open();
        expect(inSupport()).toBe(false);
        expect(button(TEXT.title)).toBeTruthy();
        expect(api.send).toHaveBeenCalledTimes(1);
        await click(TEXT.title);
        expect(host.textContent).toContain(TEXT.intro);
        await click(TEXT.ownCode);
        expect(inSupport()).toBe(false);
        expect(api.send).toHaveBeenCalledTimes(1);
    });

    it('signs in with a code to the work e-mail and a reason', async () => {
        await reachCode();
        expect(supportApi.send).toHaveBeenCalledWith('ch', 'dev@example.com', undefined);
        expect(host.textContent).toContain(TEXT.sent);
        await click(TEXT.continue);
        expect(supportApi.verify).toHaveBeenCalledWith(
            { challenge: 'ch', email: 'dev@example.com', code: '12345678', reason: REASON },
            undefined
        );
        expect(onSignedIn).toHaveBeenCalledWith(tokens);
        expect(api.verify).not.toHaveBeenCalled();
    });

    it('asks for a usable e-mail, all 8 digits and a reason', async () => {
        await open();
        await click(TEXT.title);
        await fill('support-email', 'dev');
        expect(button(TEXT.send)!.disabled).toBe(true);
        await fill('support-email', 'dev@example.com');
        await click(TEXT.send);
        await fill('support-code', '1234567');
        await fill('support-reason', REASON);
        expect(button(TEXT.continue)!.disabled).toBe(true);
        await fill('support-code', '12345678');
        await fill('support-reason', 'abc');
        expect(button(TEXT.continue)!.disabled).toBe(true);
        await fill('support-reason', REASON);
        expect(button(TEXT.continue)!.disabled).toBe(false);
    });

    it('waits before a new code, and asks again for another address', async () => {
        await reachCode();
        expect(button(TEXT.waiting(TEXT.newCode, 30))!.disabled).toBe(true);
        await act(async () => {
            vi.advanceTimersByTime(30_000);
        });
        await click(TEXT.newCode);
        expect(supportApi.send).toHaveBeenCalledTimes(2);
        await fill('support-email', 'other@example.com');
        expect(field('support-code')).toBeNull();
    });

    it('opens on the pass without a code to anyone, and continues with a reason', async () => {
        hold();
        await open();
        expect(inSupport()).toBe(true);
        expect(api.send).not.toHaveBeenCalled();
        const time = new Intl.DateTimeFormat(undefined, {
            hour: 'numeric',
            minute: '2-digit',
        }).format(getSupportRecord()!.endsAt);
        expect(host.textContent).toContain(`Your pass ends at ${time}. 3 of 5 accounts left.`);
        expect(field('support-code')).toBeNull();
        await fill('support-reason', REASON);
        await click(TEXT.continue);
        expect(supportApi.continueWithPass).toHaveBeenCalledWith(
            { challenge: 'ch', reason: REASON },
            undefined
        );
        expect(supportApi.send).not.toHaveBeenCalled();
        expect(onSignedIn).toHaveBeenCalledWith(tokens);
    });

    it('sends the usual code once on leaving', async () => {
        hold();
        await open();
        await click(TEXT.ownCode);
        expect(api.send).toHaveBeenCalledTimes(1);
        expect(api.send).toHaveBeenCalledWith('ch', 'EMAIL', undefined);
        await click(TEXT.title);
        await click(TEXT.ownCode);
        expect(api.send).toHaveBeenCalledTimes(1);
    });

    it('says when the pass has run out, and keeps the e-mail for a new code', async () => {
        hold({ endsAt: Date.now() - 1 });
        await open();
        expect(alertText()).toBe('Your support pass has ended. Get a new code.');
        expect(field('support-email')!.value).toBe('dev@example.com');
        expect(api.send).not.toHaveBeenCalled();
    });

    it('goes to a new code when the server says the pass has ended', async () => {
        hold();
        supportApi.continueWithPass.mockRejectedValue(new SignInStepError('SUPPORT_PASS_ENDED'));
        await open();
        await fill('support-reason', REASON);
        await click(TEXT.continue);
        expect(alertText()).toBe(TEXT.ended);
        expect(getSupportRecord()).toMatchObject({ email: 'dev@example.com', value: null });
        await click(TEXT.send);
        expect(supportApi.send).toHaveBeenCalledWith('ch', 'dev@example.com', undefined);
    });

    it('lets a full pass go back to a used account or get a new code', async () => {
        const full =
            'You have used all 5 accounts. You can go back to one of them, or get a new code.';
        hold({ accountsLeft: 0 });
        supportApi.continueWithPass.mockRejectedValue(new SignInStepError('SUPPORT_PASS_FULL'));
        await open();
        expect(host.textContent).toContain(full);
        await fill('support-reason', REASON);
        await click(TEXT.continue);
        expect(alertText()).toBe(full);
        expect(host.textContent!.split(full)).toHaveLength(2);
        await click(TEXT.newCode);
        expect(supportApi.send).toHaveBeenCalledWith('ch', 'dev@example.com', undefined);
        expect(field('support-code')).not.toBeNull();
    });

    it.each([
        ['SUPPORT_REFUSED', TEXT.refused],
        ['HELD', TEXT.held],
        ['SUPPORT_DETAILS', TEXT.details],
        ['WRONG_CODE', SECOND_STEP_TEXT.wrongCode],
        ['NETWORK', SECOND_STEP_TEXT.noConnection],
    ] as const)('explains %s and stays open', async (kind, message) => {
        supportApi.verify.mockRejectedValue(new SignInStepError(kind));
        await reachCode();
        await click(TEXT.continue);
        expect(alertText()).toBe(message);
        expect(field('support-reason')!.value).toBe(REASON);
        expect(button(TEXT.ownCode)).toBeTruthy();
        expect(onSignedIn).not.toHaveBeenCalled();
    });

    it('starts over when the sign-in has ended', async () => {
        supportApi.verify.mockRejectedValue(new SignInStepError('EXPIRED'));
        await reachCode();
        await click(TEXT.continue);
        expect(alertText()).toBe(SECOND_STEP_TEXT.expired);
        await click(SECOND_STEP_TEXT.signInAgain);
        expect(onBack).toHaveBeenCalledTimes(1);
    });

    it('hands a session limit to the page, or explains it', async () => {
        supportApi.verify.mockRejectedValue(
            new SignInStepError('SESSION_LIMIT', null, [{ session_id: 's' }])
        );
        await reachCode();
        await click(TEXT.continue);
        expect(onSessionLimit).toHaveBeenCalledWith([{ session_id: 's' }]);
        await open({}, false);
        await fill('support-code', '12345678');
        await click(TEXT.continue);
        expect(alertText()).toBe(SECOND_STEP_TEXT.sessionLimit);
    });

    it('forgets support sign-in without sending the account a code', async () => {
        hold();
        await open();
        await click(TEXT.forget);
        expect(localStorage.getItem(KEY)).toBeNull();
        expect(field('support-email')!.value).toBe('');
        expect(button(TEXT.forget)).toBeUndefined();
        expect(api.send).not.toHaveBeenCalled();
    });
});
