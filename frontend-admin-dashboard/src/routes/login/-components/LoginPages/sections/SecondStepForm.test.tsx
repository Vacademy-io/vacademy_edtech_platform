import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import { SignInStepError, type SecondStepChallenge } from '@/lib/auth/sign-in-step';
import { RESEND_WAIT_SECONDS, SecondStepForm, SECOND_STEP_TEXT } from './SecondStepForm';

const challenge = (over: Partial<SecondStepChallenge> = {}): SecondStepChallenge => ({
    second_step_required: true,
    challenge: 'ch-1',
    methods: ['EMAIL', 'WHATSAPP', 'TOTP', 'RECOVERY'],
    email_hint: 'a•••@x.com',
    phone_hint: '+91•••99',
    expires_in: 300,
    ...over,
});

const tokens = { accessToken: 'a', refreshToken: 'r' };
const sentAnswer = (channel: 'EMAIL' | 'WHATSAPP' = 'EMAIL') => ({
    channel,
    resendAfter: 30,
    emailHint: channel === 'EMAIL' ? 'a•••@x.com' : null,
    phoneHint: channel === 'WHATSAPP' ? '******4321' : null,
});

function setup(
    over: Partial<SecondStepChallenge> = {},
    extra: { onSessionLimit?: (sessions: unknown[]) => void } = {}
) {
    const api = {
        send: vi.fn(async (_c: string, channel: 'EMAIL' | 'WHATSAPP') => sentAnswer(channel)),
        verify: vi.fn(async (..._args: unknown[]) => tokens),
    };
    const onSignedIn = vi.fn();
    const onBack = vi.fn();
    render(
        <SecondStepForm
            challenge={challenge(over)}
            api={api}
            onSignedIn={onSignedIn}
            onBack={onBack}
            onSessionLimit={extra.onSessionLimit}
        />
    );
    const input = () => screen.getByRole('textbox') as HTMLInputElement;
    return { api, onSignedIn, onBack, input };
}

const flush = () => act(async () => {});

describe('SecondStepForm', () => {
    beforeEach(() => {
        vi.useFakeTimers({ shouldAdvanceTime: false });
    });
    afterEach(() => {
        vi.useRealTimers();
    });

    it('asks for the email code straight away, once, and says where it went', async () => {
        const { api } = setup({ methods: ['EMAIL', 'WHATSAPP', 'RECOVERY'] });
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
            SECOND_STEP_TEXT.sendingEmail('a•••@x.com')
        );
        await flush();
        expect(api.send).toHaveBeenCalledTimes(1);
        expect(api.send).toHaveBeenCalledWith('ch-1', 'EMAIL', undefined);
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
            'We sent a code to a•••@x.com'
        );
    });

    it('does not send anything when the authenticator app comes first', async () => {
        const { api } = setup({ methods: ['TOTP', 'EMAIL', 'RECOVERY'] });
        await flush();
        expect(api.send).not.toHaveBeenCalled();
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(SECOND_STEP_TEXT.totp);
    });

    it('sends on the sixth digit, keeping only digits from a paste', async () => {
        const { api, onSignedIn, input } = setup({ methods: ['TOTP'] });
        fireEvent.change(input(), { target: { value: '12 34' } });
        expect(input().value).toBe('1234');
        expect(api.verify).not.toHaveBeenCalled();
        fireEvent.change(input(), { target: { value: '123 456' } });
        await flush();
        expect(api.verify).toHaveBeenCalledWith(
            { challenge: 'ch-1', method: 'TOTP', code: '123456', rememberDevice: false },
            undefined
        );
        expect(onSignedIn).toHaveBeenCalledWith(tokens);
    });

    it('sends the remember-device choice', async () => {
        const { api, input } = setup({ methods: ['TOTP'] });
        fireEvent.click(screen.getByLabelText(SECOND_STEP_TEXT.remember));
        fireEvent.change(input(), { target: { value: '654321' } });
        await flush();
        expect(api.verify.mock.calls[0]![0]).toMatchObject({ rememberDevice: true });
    });

    it('counts down before a new code can be sent', async () => {
        const { api } = setup({ methods: ['EMAIL'] });
        await flush();
        expect(
            screen.getByRole('button', { name: SECOND_STEP_TEXT.resendIn(RESEND_WAIT_SECONDS) })
        ).toBeDisabled();
        act(() => {
            vi.advanceTimersByTime(5000);
        });
        expect(
            screen.getByRole('button', { name: SECOND_STEP_TEXT.resendIn(RESEND_WAIT_SECONDS - 5) })
        ).toBeDisabled();
        act(() => {
            vi.advanceTimersByTime(RESEND_WAIT_SECONDS * 1000);
        });
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.resend }));
        await flush();
        expect(api.send).toHaveBeenCalledTimes(2);
    });

    it('switches to WhatsApp and sends there', async () => {
        const { api } = setup();
        await flush();
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useWhatsApp }));
        await flush();
        expect(api.send).toHaveBeenLastCalledWith('ch-1', 'WHATSAPP', undefined);
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
            '******4321 on WhatsApp'
        );
    });

    it('offers only the methods the server gave', async () => {
        setup({ methods: ['EMAIL'] });
        await flush();
        expect(screen.queryByRole('button', { name: SECOND_STEP_TEXT.useWhatsApp })).toBeNull();
        expect(screen.queryByRole('button', { name: SECOND_STEP_TEXT.useTotp })).toBeNull();
        expect(screen.queryByRole('button', { name: SECOND_STEP_TEXT.useRecovery })).toBeNull();
    });

    it('takes a recovery code without sending one', async () => {
        const { api, input } = setup({ methods: ['TOTP', 'RECOVERY'] });
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useRecovery }));
        fireEvent.change(input(), { target: { value: 'abcde-fghij' } });
        expect(api.verify).not.toHaveBeenCalled();
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.verify }));
        await flush();
        expect(api.verify.mock.calls[0]![0]).toMatchObject({
            method: 'RECOVERY',
            code: 'abcde-fghij',
        });
        expect(api.send).not.toHaveBeenCalled();
    });

    it('shows a wrong code and lets the person try again', async () => {
        const { api, input, onSignedIn } = setup({ methods: ['TOTP'] });
        api.verify.mockRejectedValueOnce(new SignInStepError('WRONG_CODE'));
        fireEvent.change(input(), { target: { value: '111111' } });
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.wrongCode);
        expect(input().value).toBe('');
        expect(input()).not.toBeDisabled();
        expect(onSignedIn).not.toHaveBeenCalled();
    });

    it.each([
        ['EXPIRED', SECOND_STEP_TEXT.expired],
        ['HELD', SECOND_STEP_TEXT.held],
        ['SESSION_LIMIT', SECOND_STEP_TEXT.sessionLimit],
    ] as const)('sends back to sign in again on %s', async (kind, text) => {
        const { api, input, onBack } = setup({ methods: ['TOTP'] });
        api.verify.mockRejectedValueOnce(new SignInStepError(kind));
        fireEvent.change(input(), { target: { value: '111111' } });
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(text);
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.signInAgain }));
        expect(onBack).toHaveBeenCalled();
    });

    it('hands a session limit to the page when it can show one', async () => {
        const onSessionLimit = vi.fn();
        const { api, input } = setup({ methods: ['TOTP'] }, { onSessionLimit });
        api.verify.mockRejectedValueOnce(new SignInStepError('SESSION_LIMIT', null, [{ id: 1 }]));
        fireEvent.change(input(), { target: { value: '111111' } });
        await flush();
        expect(onSessionLimit).toHaveBeenCalledWith([{ id: 1 }]);
    });

    it('explains a code that was not asked for yet', async () => {
        const { api, input } = setup({ methods: ['TOTP'] });
        api.verify.mockRejectedValueOnce(new SignInStepError('METHOD_UNAVAILABLE'));
        fireEvent.change(input(), { target: { value: '111111' } });
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.sendFirst);
    });

    it('explains an outdated build', async () => {
        const { api, input } = setup({ methods: ['TOTP'] });
        api.verify.mockRejectedValueOnce(new SignInStepError('UNSUPPORTED_CLIENT'));
        fireEvent.change(input(), { target: { value: '111111' } });
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.unsupported);
    });

    it('shows the wait when a new code is asked for too soon', async () => {
        const { api } = setup({ methods: ['TOTP', 'EMAIL'] });
        api.send.mockRejectedValueOnce(new SignInStepError('TOO_SOON', 12));
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useEmail }));
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.tooSoon);
        expect(screen.getByRole('button', { name: SECOND_STEP_TEXT.resendIn(12) })).toBeDisabled();
    });

    it('says when no code can reach the address, and leaves the other ways open', async () => {
        const { api } = setup({ methods: ['TOTP', 'EMAIL', 'WHATSAPP'] });
        api.send.mockRejectedValueOnce(new SignInStepError('CANNOT_DELIVER'));
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useEmail }));
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(
            "We cannot send email to a•••@x.com. Choose another way below, or ask your institute's administrator to put a working email address on your account."
        );
        // It no longer says that a code is on its way.
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
            SECOND_STEP_TEXT.noCodeYet
        );

        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useWhatsApp }));
        await flush();
        expect(screen.queryByRole('alert')).toBeNull();
        expect(screen.getByTestId('second-step-prompt')).toHaveTextContent('on WhatsApp');
    });

    it('sends the person to the administrator when email is the only way', async () => {
        const only = {
            send: vi.fn(async () => {
                throw new SignInStepError('CANNOT_DELIVER');
            }),
            verify: vi.fn(),
        };
        render(
            <SecondStepForm
                challenge={challenge({ methods: ['EMAIL'] })}
                api={only}
                onSignedIn={vi.fn()}
                onBack={vi.fn()}
            />
        );
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(
            "We cannot send email to a•••@x.com. Please ask your institute's administrator to put a working email address on your account."
        );
    });

    it('says when WhatsApp codes are not available', async () => {
        const { api } = setup({ methods: ['TOTP', 'WHATSAPP'] });
        api.send.mockRejectedValueOnce(new SignInStepError('CANNOT_DELIVER'));
        fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useWhatsApp }));
        await flush();
        expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.cannotWhatsApp);
    });

    it.each(['NOT_SENT', 'NETWORK'] as const)(
        'lets a failed send (%s) be tried again',
        async (kind) => {
            const { api } = setup({ methods: ['TOTP', 'EMAIL'] });
            api.send.mockRejectedValueOnce(new SignInStepError(kind));
            fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.useEmail }));
            await flush();
            expect(screen.getByRole('alert')).toHaveTextContent(SECOND_STEP_TEXT.notSent);
            expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
                SECOND_STEP_TEXT.noCodeYet
            );
            fireEvent.click(screen.getByRole('button', { name: SECOND_STEP_TEXT.send }));
            await flush();
            expect(screen.queryByRole('alert')).toBeNull();
            expect(screen.getByTestId('second-step-prompt')).toHaveTextContent(
                'We sent a code to a•••@x.com'
            );
        }
    );
});
