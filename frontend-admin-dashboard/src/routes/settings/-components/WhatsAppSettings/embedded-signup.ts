/** Meta's Embedded Signup window (version 5): loading Facebook's script, opening it, reading its answer. */

const SDK_URL = 'https://connect.facebook.net/en_US/sdk.js';
const SDK_VERSION = 'v25.0';
/** The script fetches a second one; without an answer by then it counts as blocked. */
const SDK_WAIT_MS = 20000;
/** The window's closing message can arrive just after the login callback. */
const SESSION_INFO_WAIT_MS = 1500;

interface FacebookLoginResponse {
    authResponse?: { code?: string } | null;
}

interface FacebookSdk {
    init: (options: Record<string, unknown>) => void;
    login: (
        callback: (response: FacebookLoginResponse) => void,
        options: Record<string, unknown>
    ) => void;
}

declare global {
    interface Window {
        FB?: FacebookSdk;
        fbAsyncInit?: () => void;
    }
}

export interface SignupMessage {
    event: 'FINISH' | 'CANCEL' | 'ERROR' | 'OTHER';
    accountId?: string;
    phoneNumberId?: string;
    /** The number stays in use in the WhatsApp Business app. */
    onPhoneApp?: boolean;
    error?: string;
}

export type SignupOutcome =
    | {
          kind: 'granted';
          code: string;
          accountId?: string;
          phoneNumberId?: string;
          onPhoneApp: boolean;
      }
    | { kind: 'cancelled' }
    | { kind: 'failed'; message?: string };

let sdkPromise: Promise<FacebookSdk> | null = null;

export function loadFacebookSdk(appId: string): Promise<FacebookSdk> {
    if (sdkPromise) return sdkPromise;
    sdkPromise = new Promise<FacebookSdk>((resolve, reject) => {
        const script = document.createElement('script');
        script.src = SDK_URL;
        script.async = true;
        script.crossOrigin = 'anonymous';
        const fail = () => {
            window.clearTimeout(timer);
            script.remove();
            reject(new Error('Facebook script could not be loaded'));
        };
        const timer = window.setTimeout(fail, SDK_WAIT_MS);
        // Not on the script's own load event: window.FB is then a stand-in whose login does nothing,
        // and Facebook replaces it with the real one before calling this.
        window.fbAsyncInit = () => {
            if (!window.FB) return fail();
            window.clearTimeout(timer);
            window.FB.init({ appId, version: SDK_VERSION, xfbml: false, autoLogAppEvents: false });
            resolve(window.FB);
        };
        script.onerror = fail;
        document.head.appendChild(script);
    });
    // A blocked or failed load must not stay remembered: the next try loads it again.
    sdkPromise.catch(() => {
        sdkPromise = null;
    });
    return sdkPromise;
}

export function isFacebookOrigin(origin: string): boolean {
    try {
        const { protocol, hostname } = new URL(origin);
        return (
            protocol === 'https:' &&
            (hostname === 'facebook.com' || hostname.endsWith('.facebook.com'))
        );
    } catch {
        return false;
    }
}

const text = (value: unknown): string | undefined =>
    typeof value === 'string' || typeof value === 'number' ? String(value) : undefined;

/** Null for anything that is not the sign-up window's own message. */
export function parseSignupMessage(origin: string, raw: unknown): SignupMessage | null {
    if (!isFacebookOrigin(origin)) return null;
    let message: { type?: unknown; event?: unknown; data?: Record<string, unknown> };
    try {
        message = typeof raw === 'string' ? JSON.parse(raw) : (raw as typeof message);
    } catch {
        return null;
    }
    if (!message || typeof message !== 'object' || message.type !== 'WA_EMBEDDED_SIGNUP')
        return null;
    const data = message.data ?? {};
    const event = String(message.event ?? '');
    if (event === 'ERROR' || (event === 'CANCEL' && data.error_message))
        return { event: 'ERROR', error: text(data.error_message) };
    if (event === 'CANCEL') return { event: 'CANCEL' };
    if (event.startsWith('FINISH')) {
        const accounts = Array.isArray(data.messaging_account_ids)
            ? data.messaging_account_ids
            : [];
        // Several accounts: the server decides from what was really granted.
        const accountId =
            accounts.length === 1 ? text(accounts[0]) : accounts.length ? undefined : data.waba_id;
        return {
            event: 'FINISH',
            accountId: text(accountId),
            phoneNumberId: text(data.phone_number_id),
            onPhoneApp:
                event === 'FINISH_WHATSAPP_BUSINESS_APP_ONBOARDING' || data.is_on_biz_app === true,
        };
    }
    return { event: 'OTHER' };
}

/**
 * Must be called directly from a click, or the browser blocks the window. `phoneApp`: the customer
 * wants to connect the number of their WhatsApp Business app and keep using the app.
 */
export function openEmbeddedSignup(
    sdk: FacebookSdk,
    configId: string,
    phoneApp: boolean
): Promise<SignupOutcome> {
    return new Promise((resolve) => {
        let last: SignupMessage | null = null;
        const onMessage = (event: MessageEvent) => {
            const message = parseSignupMessage(event.origin, event.data);
            if (message && message.event !== 'OTHER') last = message;
        };
        window.addEventListener('message', onMessage);

        const finish = (code: string | undefined) => {
            window.removeEventListener('message', onMessage);
            if (code) {
                resolve({
                    kind: 'granted',
                    code,
                    accountId: last?.accountId,
                    phoneNumberId: last?.phoneNumberId,
                    onPhoneApp: last?.onPhoneApp ?? false,
                });
            } else if (last?.event === 'ERROR') {
                resolve({ kind: 'failed', message: last.error });
            } else {
                resolve({ kind: 'cancelled' });
            }
        };

        // Facebook refuses an async function here.
        sdk.login(
            (response) => {
                const code = response?.authResponse?.code;
                if (last) finish(code);
                else window.setTimeout(() => finish(code), SESSION_INFO_WAIT_MS);
            },
            {
                config_id: configId,
                response_type: 'code',
                override_default_response_type: true,
                extras: {
                    version: 'v5',
                    // Version 5 offers the phone app's number unless told not to.
                    ...(phoneApp
                        ? {}
                        : {
                              features: [
                                  { name: 'whatsapp_business_app_onboarding', enabled: false },
                              ],
                          }),
                },
            }
        );
    });
}
