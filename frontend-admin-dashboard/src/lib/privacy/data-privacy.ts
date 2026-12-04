/**
 * Applies a role's "data privacy" display settings to the admin app: masks lead names, phone
 * numbers and emails in API responses, and turns off export and import.
 *
 * Screen-level only. The server still sends the real values and serves its own endpoints, so
 * this keeps contacts off the screen and out of downloads but is not a security boundary.
 * Admins are never restricted.
 */
import type { AxiosInstance, AxiosResponse, InternalAxiosRequestConfig } from 'axios';
import { useEffect, useState } from 'react';
import i18next from 'i18next';
import { toast } from 'sonner';
import { getInstituteId } from '@/constants/helper';
import { TokenKey } from '@/constants/auth/tokens';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import { getDisplaySettings, getDisplaySettingsFromCache } from '@/services/display-settings';
import {
    ADMIN_DISPLAY_SETTINGS_KEY,
    type DataPrivacySettings,
    type DisplaySettingsData,
} from '@/types/display-settings';
import {
    carriesBrokenContact,
    createMaskRegistry,
    maskContactData,
    restoreContactData,
    restoreText,
    type MaskOptions,
} from './contact-mask';

const NAMESPACE = 'settingsDataPrivacyCard';

export type DataPrivacy = Required<DataPrivacySettings>;

export const NO_RESTRICTION: DataPrivacy = {
    maskLeadNames: false,
    maskPhoneNumbers: false,
    maskEmails: false,
    blockExportImport: false,
};

/** Sign-in, settings and institute configuration: nothing here is about a lead. */
const UNTOUCHED_URL =
    /\/(institute\/setting|institute\/v1\/(details|setup)|domain-routing|auth-service\/v1\/institute|media-service|faculty)|refresh-token|\/login/i;
/** Names are only rewritten where lead and contact data is served. */
const LEAD_DATA_URL =
    /(audience|telephony|timeline|lead|enquiry|workbench|call-intelligence|notification-service|contact|user-tags|sales-dashboard|workflow|chatbot)/i;
/** Lists of the institute's own staff: their names stay readable. */
const STAFF_DIRECTORY_URL =
    /(lead-counsellor-options|counselor-pool|autosuggest-users|users-by-institute-id-and-roles|user-roles|org-team)/i;
/** Inbox and report rows call the person simply `name`, next to their phone or email. */
const PLAIN_NAME_URL = /(inbox|whatsapp|reports?)/i;
const EXPORT_IMPORT_URL = /(^|[/_-])(export|import|bulk-submit|bulk-upload)(s?([/_.?-]|$))/i;
const BLOCKED_FILE = /\.(csv|tsv|xlsx|xls|vcf|zip|pdf|txt|json)$/i;

const registry = createMaskRegistry();

const toPrivacy = (settings: DisplaySettingsData | null | undefined): DataPrivacy => ({
    maskLeadNames: settings?.dataPrivacy?.maskLeadNames === true,
    maskPhoneNumbers: settings?.dataPrivacy?.maskPhoneNumbers === true,
    maskEmails: settings?.dataPrivacy?.maskEmails === true,
    blockExportImport: settings?.dataPrivacy?.blockExportImport === true,
});

const activeRoleKey = () => {
    if (!getTokenFromCookie(TokenKey.accessToken) || !getInstituteId()) return null;
    const key = getActiveRoleDisplaySettingsKey();
    return key === ADMIN_DISPLAY_SETTINGS_KEY ? null : key;
};

// Reading the cache re-merges the whole settings blob; hold the answer briefly.
let memo: { id: string; at: number; value: DataPrivacy } | null = null;
const pending = new Map<string, Promise<DataPrivacy>>();
const failedAt = new Map<string, number>();

const MEMO_MS = 3000;
/** After a failed settings request, leave it alone this long instead of retrying per response. */
const RETRY_AFTER_MS = 60_000;
/** A hung settings request must not hold other responses back. */
const SETTINGS_WAIT_MS = 5000;

const activeRole = () => {
    const key = activeRoleKey();
    return key ? { key, id: `${getInstituteId()}:${key}` } : null;
};

const remember = (id: string, value: DataPrivacy) => {
    memo = { id, at: Date.now(), value };
    return value;
};

const known = (id: string, key: string): DataPrivacy | null => {
    if (memo && memo.id === id && Date.now() - memo.at < MEMO_MS) return memo.value;
    const cached = getDisplaySettingsFromCache(key);
    if (cached) return remember(id, toPrivacy(cached));
    return memo?.id === id ? memo.value : null;
};

/**
 * The restriction as far as it is known right now (cached settings only). Never throws: this
 * sits in front of every request, and anything unexpected must leave the app as it was.
 */
export function getDataPrivacy(): DataPrivacy {
    try {
        const role = activeRole();
        if (!role) return NO_RESTRICTION;
        return known(role.id, role.key) ?? NO_RESTRICTION;
    } catch (error) {
        console.error('[data-privacy] could not read the role settings', error);
        return NO_RESTRICTION;
    }
}

const fetchPrivacy = (id: string, key: string): Promise<DataPrivacy> => {
    const running = pending.get(id);
    if (running) return running;
    if (Date.now() - (failedAt.get(id) ?? -RETRY_AFTER_MS) < RETRY_AFTER_MS) {
        return Promise.resolve(NO_RESTRICTION);
    }
    let timer: ReturnType<typeof setTimeout> | undefined;
    const request = Promise.race([
        getDisplaySettings(key as Parameters<typeof getDisplaySettings>[0]).then(toPrivacy),
        new Promise<never>((_, reject) => {
            timer = setTimeout(
                () => reject(new Error('settings request timed out')),
                SETTINGS_WAIT_MS
            );
        }),
    ])
        .then((value) => remember(id, value))
        .catch(() => {
            failedAt.set(id, Date.now());
            return NO_RESTRICTION;
        })
        .finally(() => {
            clearTimeout(timer);
            pending.delete(id);
        });
    pending.set(id, request);
    return request;
};

/** The restriction, fetching the role's settings first when they are not known yet. */
export async function loadDataPrivacy(): Promise<DataPrivacy> {
    try {
        const role = activeRole();
        if (!role) return NO_RESTRICTION;
        return known(role.id, role.key) ?? (await fetchPrivacy(role.id, role.key));
    } catch (error) {
        console.error('[data-privacy] could not load the role settings', error);
        return NO_RESTRICTION;
    }
}

export function useDataPrivacy(): DataPrivacy {
    const [privacy, setPrivacy] = useState<DataPrivacy>(getDataPrivacy);
    useEffect(() => {
        let active = true;
        void loadDataPrivacy().then((next) => {
            if (active) setPrivacy(next);
        });
        return () => {
            active = false;
        };
    }, []);
    return privacy;
}

const maskOptions = (privacy: DataPrivacy): MaskOptions => ({
    names: privacy.maskLeadNames,
    phones: privacy.maskPhoneNumbers,
    emails: privacy.maskEmails,
});

const masksAnything = (options: MaskOptions) => options.names || options.phones || options.emails;

const selfUserId = (): string | undefined => {
    const token = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken));
    return token?.user;
};

/**
 * Masks one response body for the signed-in role. Used by the axios hook and by `fetch` callers.
 * Hands the body back untouched if anything goes wrong.
 */
export async function applyDataPrivacy<T>(data: T, url: string): Promise<T> {
    try {
        if (UNTOUCHED_URL.test(url)) return data;
        const leadData = LEAD_DATA_URL.test(url) && !STAFF_DIRECTORY_URL.test(url);
        // Only lead data is worth waiting on a settings request; the rest of the app uses
        // what is already known, so nobody else's screens are held back.
        const privacy = leadData ? await loadDataPrivacy() : getDataPrivacy();
        const options = maskOptions(privacy);
        if (!masksAnything(options)) return data;
        return maskContactData(data, {
            options: { ...options, names: options.names && leadData },
            registry,
            selfUserId: selfUserId(),
            plainNameIsPerson: PLAIN_NAME_URL.test(url),
        });
    } catch (error) {
        console.error('[data-privacy] could not mask a response', error);
        return data;
    }
}

const message = (key: 'exportBlocked' | 'editBlocked', fallback: string) =>
    i18next.t(`${NAMESPACE}:toast.${key}`, { defaultValue: fallback });

/** Shows why, and returns true, when export and import are off for this role. */
export function refuseExportImport(): boolean {
    if (!getDataPrivacy().blockExportImport) return false;
    toast.error(message('exportBlocked', 'Export and import are turned off for your role.'), {
        id: 'data-privacy-export',
    });
    return true;
}

const prepareRequest = (request: InternalAxiosRequestConfig) => {
    const privacy = getDataPrivacy();
    const url = request.url ?? '';
    if (privacy.blockExportImport && EXPORT_IMPORT_URL.test(url.split('?')[0] ?? '')) {
        refuseExportImport();
        throw new Error('Export and import are turned off for this role');
    }
    // Nothing has ever been masked in this tab: every other user ends here.
    if (registry.size === 0) return request;

    try {
        request.url = restoreText(url, registry);
        request.params = restoreContactData(request.params, registry);
        request.data = restoreContactData(request.data, registry);
    } catch (error) {
        console.error('[data-privacy] could not restore a request', error);
    }

    const writes = /^(post|put|patch)$/i.test(request.method ?? '');
    const options = maskOptions(privacy);
    if (writes && masksAnything(options) && carriesBrokenContact(request.data, options)) {
        const text = message(
            'editBlocked',
            'Hidden contact details cannot be saved or sent by your role.'
        );
        toast.error(text, { id: 'data-privacy-edit' });
        throw new Error(text);
    }
    return request;
};

const prepareResponse = async (response: AxiosResponse) => {
    response.data = await applyDataPrivacy(response.data, response.config.url ?? '');
    return response;
};

/** Stops files built in the browser (CSV, Excel…) from being saved. */
const guardDownloads = () => {
    if (typeof HTMLAnchorElement === 'undefined') return;
    const proto = HTMLAnchorElement.prototype;
    const click = proto.click;
    proto.click = function (this: HTMLAnchorElement) {
        if (this.download && BLOCKED_FILE.test(this.download) && refuseExportImport()) return;
        click.call(this);
    };
    const dispatch = proto.dispatchEvent;
    proto.dispatchEvent = function (this: HTMLAnchorElement, event: Event) {
        if (
            event.type === 'click' &&
            this.download &&
            BLOCKED_FILE.test(this.download) &&
            refuseExportImport()
        ) {
            return false;
        }
        return dispatch.call(this, event);
    };
};

let installed = false;

export function installDataPrivacy(client: AxiosInstance): void {
    if (installed) return;
    installed = true;
    client.interceptors.request.use(prepareRequest);
    client.interceptors.response.use(prepareResponse);
    guardDownloads();
    void i18next.loadNamespaces?.(NAMESPACE)?.catch(() => undefined);
}
