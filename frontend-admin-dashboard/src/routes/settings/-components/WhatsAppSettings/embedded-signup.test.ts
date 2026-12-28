import { afterEach, describe, expect, it, vi } from 'vitest';
import { isFacebookOrigin, openEmbeddedSignup, parseSignupMessage } from './embedded-signup';

const FB = 'https://www.facebook.com';
const message = (event: string, data: Record<string, unknown> = {}) =>
    JSON.stringify({ type: 'WA_EMBEDDED_SIGNUP', event, data });

describe('parseSignupMessage', () => {
    it('listens to Facebook only', () => {
        expect(isFacebookOrigin(FB)).toBe(true);
        for (const origin of [
            'https://facebook.com.example.com',
            'https://notfacebook.com',
            'http://www.facebook.com',
            'null',
            '',
        ]) {
            expect(isFacebookOrigin(origin)).toBe(false);
            expect(parseSignupMessage(origin, message('FINISH'))).toBeNull();
        }
    });

    it('reads the account and the number', () => {
        expect(
            parseSignupMessage(
                FB,
                message('FINISH', { phone_number_id: 22, messaging_account_ids: ['11'] })
            )
        ).toEqual({ event: 'FINISH', accountId: '11', phoneNumberId: '22' });
        expect(parseSignupMessage(FB, message('FINISH', { waba_id: '11' }))?.accountId).toBe('11');
        expect(
            parseSignupMessage(FB, message('FINISH', { messaging_account_ids: ['11', '12'] }))
                ?.accountId
        ).toBeUndefined();
    });

    it('tells an error from a closed window', () => {
        expect(parseSignupMessage(FB, message('CANCEL', { current_step: 'X' }))?.event).toBe(
            'CANCEL'
        );
        expect(parseSignupMessage(FB, message('CANCEL', { error_message: 'no' }))).toEqual({
            event: 'ERROR',
            error: 'no',
        });
    });

    it('ignores everything else', () => {
        for (const raw of ['cb=1&x=2', '', null, 5, '{"type":"other"}'])
            expect(parseSignupMessage(FB, raw)).toBeNull();
    });
});

describe('openEmbeddedSignup', () => {
    afterEach(() => vi.useRealTimers());

    const sdkAnswering = (code?: string) => {
        const login = vi.fn(
            (
                callback: (r: { authResponse?: { code?: string } | null }) => void,
                options: Record<string, unknown>
            ) => {
                void options;
                callback({ authResponse: code ? { code } : null });
            }
        );
        return { init: vi.fn(), login };
    };

    it('waits for ids that arrive after the login answer, and keeps the phone app off', async () => {
        const sdk = sdkAnswering('code-1');
        const outcome = openEmbeddedSignup(sdk, 'config-1');
        window.dispatchEvent(
            new MessageEvent('message', {
                origin: FB,
                data: message('FINISH', { phone_number_id: '22', messaging_account_ids: ['11'] }),
            })
        );
        expect(await outcome).toEqual({
            kind: 'granted',
            code: 'code-1',
            accountId: '11',
            phoneNumberId: '22',
        });
        expect(sdk.login.mock.calls[0]?.[1]).toMatchObject({
            config_id: 'config-1',
            response_type: 'code',
            override_default_response_type: true,
            extras: {
                version: 'v5',
                features: [{ name: 'whatsapp_business_app_onboarding', enabled: false }],
            },
        });
    });

    it('is cancelled when no code comes back', async () => {
        vi.useFakeTimers();
        const outcome = openEmbeddedSignup(sdkAnswering(), 'config-1');
        await vi.advanceTimersByTimeAsync(2000);
        expect(await outcome).toEqual({ kind: 'cancelled' });
    });
});
