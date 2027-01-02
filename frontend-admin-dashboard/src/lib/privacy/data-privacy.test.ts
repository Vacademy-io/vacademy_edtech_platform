import axios, { type AxiosAdapter } from 'axios';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({
    roleKey: 'CUSTOM_ROLE_DISPLAY_SETTINGS_KEY_mh',
    privacy: {} as Record<string, boolean>,
    cached: true,
    fetchFails: false,
    fetches: 0,
}));

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst' }));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    getTokenDecodedData: () => ({ user: 'me' }),
}));
vi.mock('@/lib/auth/instituteUtils', () => ({
    getActiveRoleDisplaySettingsKey: () => state.roleKey,
}));
vi.mock('@/services/display-settings', () => ({
    getDisplaySettingsFromCache: () => (state.cached ? { dataPrivacy: state.privacy } : null),
    getDisplaySettings: async () => {
        state.fetches += 1;
        if (state.fetchFails) throw new Error('403');
        return { dataPrivacy: state.privacy };
    },
}));
vi.mock('sonner', () => ({ toast: { error: vi.fn() } }));

const sent: Array<{ url?: string; data?: unknown }> = [];
const adapter: AxiosAdapter = async (config) => {
    sent.push({ url: config.url, data: config.data });
    return {
        data: { lead_name: 'Ravi Kumar', phone: '919000000010' },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
    };
};
const client = axios.create({ adapter });
const LEADS = '/admin-core-service/v1/audience/leads';

// A fresh memo per test: the module holds its answer for a few seconds.
let clock = 1_000_000;

beforeAll(async () => {
    const { installDataPrivacy } = await import('./data-privacy');
    installDataPrivacy(client);
});

beforeEach(() => {
    clock += 60_000;
    vi.spyOn(Date, 'now').mockReturnValue(clock);
    sent.length = 0;
    state.cached = true;
    state.fetchFails = false;
    state.fetches = 0;
    state.roleKey = 'CUSTOM_ROLE_DISPLAY_SETTINGS_KEY_mh';
    state.privacy = {
        maskLeadNames: true,
        maskPhoneNumbers: true,
        maskEmails: true,
        blockExportImport: true,
    };
});

describe('data privacy on the shared client', () => {
    it('masks lead responses and sends the real number back', async () => {
        const { data } = await client.get(LEADS);
        expect(data.lead_name).toBe('R•••• K••••');
        expect(data.phone).toContain('•');

        await client.post(`/notification-service/conversations/${data.phone}/send`, {
            phone: data.phone,
        });
        expect(sent[1]!.url).toBe('/notification-service/conversations/919000000010/send');
        expect(String(sent[1]!.data)).toContain('919000000010');
    });

    it('keeps the country code on masked numbers only when the role has it on', async () => {
        const off = await client.get(LEADS);
        expect(off.data.phone).toBe('••••••••••10');

        state.privacy = { ...state.privacy, showPhoneCountryCode: true };
        clock += 60_000;
        vi.spyOn(Date, 'now').mockReturnValue(clock);
        const { data } = await client.get(LEADS);
        expect(data.phone).toBe('+91••••••••10');

        await client.post('/notification-service/whatsapp/send', { phone: data.phone });
        expect(String(sent.at(-1)!.data)).toContain('919000000010');
        expect(String(sent.at(-1)!.data)).not.toContain('•');
    });

    it('refuses export and import requests', async () => {
        await expect(client.get('/admin-core-service/v1/telephony/calls/export')).rejects.toThrow();
        await expect(
            client.post('/admin-core-service/v1/audience/lead/bulk-submit', {})
        ).rejects.toThrow();
        expect(sent).toHaveLength(0);
    });

    it('stops a CSV built in the browser from being saved', () => {
        const link = document.createElement('a');
        const opened = vi.fn((event: Event) => event.preventDefault());
        link.addEventListener('click', opened);
        link.download = 'leads.csv';
        link.click();
        expect(opened).not.toHaveBeenCalled();
        link.download = 'qr.png';
        link.click();
        expect(opened).toHaveBeenCalled();
    });

    it('never restricts an admin', async () => {
        state.roleKey = 'ADMIN_DISPLAY_SETTINGS';
        const { data } = await client.get(LEADS);
        expect(data.lead_name).toBe('Ravi Kumar');
        await client.get('/admin-core-service/v1/telephony/calls/export');
        expect(sent).toHaveLength(2);
    });

    it('changes nothing for a role with no privacy setting', async () => {
        state.privacy = {};
        const { data } = await client.get(LEADS);
        expect(data.phone).toBe('919000000010');
    });
});

describe('export and import are switched off separately', () => {
    const EXPORT = '/admin-core-service/v1/telephony/calls/export';
    const IMPORT = '/admin-core-service/v1/audience/lead/bulk-submit';

    const saves = (name: string) => {
        const link = document.createElement('a');
        const opened = vi.fn((event: Event) => event.preventDefault());
        link.addEventListener('click', opened);
        link.download = name;
        link.click();
        return opened.mock.calls.length === 1;
    };

    it('lets a role import without exporting, template included', async () => {
        state.privacy = { blockExport: true, blockImport: false };
        await expect(client.get(EXPORT)).rejects.toThrow();
        await client.post(IMPORT, {});
        expect(sent).toHaveLength(1);
        expect(saves('leads.csv')).toBe(false);
        expect(saves('bulk_enroll_template.csv')).toBe(true);
        expect(saves('offline-entry-sample.zip')).toBe(true);
    });

    it('lets a role export without importing', async () => {
        state.privacy = { blockExport: false, blockImport: true };
        await expect(client.post(IMPORT, {})).rejects.toThrow();
        await client.get(EXPORT);
        expect(sent).toHaveLength(1);
        expect(saves('leads.csv')).toBe(true);
    });

    it('reads the old combined switch as both, until the new ones are saved', async () => {
        const { resolveTransferBlocks } = await import('./transfer-blocks');
        expect(resolveTransferBlocks({ blockExportImport: true })).toEqual({
            blockExport: true,
            blockImport: true,
            blockExportImport: true,
        });
        expect(
            resolveTransferBlocks({ blockExportImport: true, blockImport: false })
        ).toMatchObject({ blockExport: true, blockImport: false });
        expect(
            resolveTransferBlocks({
                blockExportImport: true,
                blockExport: false,
                blockImport: false,
            }).blockExportImport
        ).toBe(false);
        expect(saves('bulk_enroll_template.csv')).toBe(false);
    });
});

describe('everyone without the restriction keeps the app exactly as it was', () => {
    it('hands responses and request bodies through as the same objects', async () => {
        state.privacy = {};
        const { applyDataPrivacy } = await import('./data-privacy');
        const body = { full_name: 'Ravi Kumar', phone: '919000000010' };
        expect(await applyDataPrivacy(body, LEADS)).toBe(body);
    });

    it('lets an admin send any text, dots included', async () => {
        state.roleKey = 'ADMIN_DISPLAY_SETTINGS';
        await client.post('/notification-service/v1/send', { text: 'pin: ••••••', phone: '12' });
        expect(sent).toHaveLength(1);
    });

    it('does not break or keep retrying when the role settings cannot be fetched', async () => {
        state.roleKey = 'CUSTOM_ROLE_DISPLAY_SETTINGS_KEY_other';
        state.cached = false;
        state.fetchFails = true;
        const first = await client.get(LEADS);
        const second = await client.get(LEADS);
        expect(first.data.phone).toBe('919000000010');
        expect(second.data.phone).toBe('919000000010');
        expect(state.fetches).toBe(1);
    });

    it('does not make unrelated screens wait for the role settings', async () => {
        state.roleKey = 'CUSTOM_ROLE_DISPLAY_SETTINGS_KEY_teacher';
        state.cached = false;
        await client.get('/admin-core-service/study-library/courses');
        expect(state.fetches).toBe(0);
    });
});

describe('a restricted role cannot send a mask on to a lead', () => {
    it('refuses a message built from part of a masked name', async () => {
        const { data } = await client.get(LEADS);
        const firstName = data.lead_name.split(' ')[0];
        await expect(
            client.post('/notification-service/v1/send', { text: `Hi ${firstName}` })
        ).rejects.toThrow();
    });

    it('sends the real name when the whole masked name is used', async () => {
        const { data } = await client.get(LEADS);
        await client.post('/notification-service/v1/send', { text: `Hi ${data.lead_name}` });
        expect(String(sent[1]!.data)).toContain('Hi Ravi Kumar');
    });
});
