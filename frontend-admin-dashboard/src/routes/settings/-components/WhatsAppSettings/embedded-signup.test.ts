import { afterEach, describe, expect, it, vi } from 'vitest';
import {
    isFacebookOrigin,
    loadFacebookSdk,
    openEmbeddedSignup,
    parseSignupMessage,
} from './embedded-signup';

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
        ).toEqual({ event: 'FINISH', accountId: '11', phoneNumberId: '22', onPhoneApp: false });
        expect(parseSignupMessage(FB, message('FINISH', { waba_id: '11' }))?.accountId).toBe('11');
        expect(
            parseSignupMessage(FB, message('FINISH', { messaging_account_ids: ['11', '12'] }))
                ?.accountId
        ).toBeUndefined();
    });

    it('knows a number that stays on the phone', () => {
        const onPhone = 'FINISH_WHATSAPP_BUSINESS_APP_ONBOARDING';
        expect(parseSignupMessage(FB, message(onPhone))?.onPhoneApp).toBe(true);
        expect(parseSignupMessage(FB, message('FINISH', { is_on_biz_app: true }))?.onPhoneApp).toBe(
            true
        );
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

describe('loadFacebookSdk', () => {
    afterEach(() => vi.restoreAllMocks());

    it('loads again after a block, and hands out the real API, not the stand-in', async () => {
        // Kept out of the page: the test browser refuses to load scripts.
        const added = vi.spyOn(document.head, 'appendChild').mockImplementation((node) => node);
        const blocked = loadFacebookSdk('1');
        added.mock.lastCall?.[0].dispatchEvent(new Event('error'));
        await expect(blocked).rejects.toThrow();

        const standIn = { init: vi.fn(), login: vi.fn() };
        const real = { init: vi.fn(), login: vi.fn() };
        const loading = loadFacebookSdk('1');
        window.FB = standIn;
        added.mock.lastCall?.[0].dispatchEvent(new Event('load'));
        window.FB = real;
        window.fbAsyncInit?.();
        expect(await loading).toBe(real);
        expect(real.init).toHaveBeenCalledOnce();
        expect(standIn.init).not.toHaveBeenCalled();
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

    it('waits for ids that arrive after the login answer, and keeps the phone app off for a new number', async () => {
        const sdk = sdkAnswering('code-1');
        const outcome = openEmbeddedSignup(sdk, 'config-1', false);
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
            onPhoneApp: false,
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

    it('offers the phone app, and claims nothing when no message came', async () => {
        vi.useFakeTimers();
        const sdk = sdkAnswering('code-1');
        const outcome = openEmbeddedSignup(sdk, 'config-1', true);
        await vi.advanceTimersByTimeAsync(2000);
        expect(await outcome).toMatchObject({ kind: 'granted', onPhoneApp: false });
        expect(sdk.login.mock.calls[0]?.[1]?.extras).toEqual({ version: 'v5' });
    });

    it('is cancelled when no code comes back', async () => {
        vi.useFakeTimers();
        const outcome = openEmbeddedSignup(sdkAnswering(), 'config-1', false);
        await vi.advanceTimersByTimeAsync(2000);
        expect(await outcome).toEqual({ kind: 'cancelled' });
    });
});
