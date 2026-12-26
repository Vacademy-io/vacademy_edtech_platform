import { describe, expect, it } from 'vitest';
import type { CampaignUserTable } from '@/routes/audience-manager/list/-components/campaign-users/campaign-users-columns';
import {
    campaignRowToVM,
    mapCampaignRowToStudent,
    mapRecentLeadToStudent,
    recentLeadPhone,
    recentLeadToVM,
} from '../../lead-view-model';

// A repeat enquiry with the same email but a new phone joins the first enquiry's auth
// user, so the user's mobile is NOT this enquiry's number.
const user = {
    id: 'u1',
    full_name: 'Asha',
    email: 'asha@example.com',
    mobile_number: '9000000001',
};

describe('recentLeadPhone', () => {
    it("shows this enquiry's own number over the shared auth user's", () => {
        expect(recentLeadPhone({ parent_mobile: '919000000002', user })).toBe('919000000002');
        expect(
            recentLeadToVM({ response_id: 'r1', parent_mobile: '919000000002', user }).phone
        ).toBe('919000000002');
    });

    it("falls back to the auth user's number, then '-'", () => {
        expect(recentLeadPhone({ parent_mobile: '', user })).toBe('9000000001');
        expect(recentLeadPhone({ user })).toBe('9000000001');
        expect(recentLeadPhone({})).toBe('-');
    });

    it("keeps the side view's identity on the auth user (Edit Lead saves it there)", () => {
        const student = mapRecentLeadToStudent({ parent_mobile: '919000000002', user });
        expect(student.mobile_number).toBe('9000000001');
        expect(student.father_mobile_number).toBe('919000000002');
    });
});

describe('campaign Lead List row', () => {
    const row = (phone: string | null, u: typeof user | Record<string, never>) =>
        ({ id: 'r1', phone_number: phone, _user: u }) as unknown as CampaignUserTable;

    it("shows the row's phone_number (this enquiry's number)", () => {
        expect(campaignRowToVM(row('919000000002', user)).phone).toBe('919000000002');
    });

    it("seeds the side view / Edit Lead with the auth user's number, as before", () => {
        expect(mapCampaignRowToStudent(row('919000000002', user)).mobile_number).toBe('9000000001');
        expect(mapCampaignRowToStudent(row('919000000002', {})).mobile_number).toBe('919000000002');
        expect(mapCampaignRowToStudent(row(null, {})).mobile_number).toBe('');
    });
});

describe('lastEnquiryIso', () => {
    it('carries when the lead last enquired again, and nothing when it never did', () => {
        expect(
            recentLeadToVM({ response_id: 'r1', last_enquiry_at_local: '2026-11-12T22:45:49' })
                .lastEnquiryIso
        ).toBe('2026-11-12T22:45:49');
        expect(recentLeadToVM({ response_id: 'r2' }).lastEnquiryIso).toBeUndefined();
    });
});

describe('UTM columns', () => {
    it('carries source, campaign and content from a Recent Leads row', () => {
        const vm = recentLeadToVM({
            response_id: 'r1',
            utm_source: 'meta',
            utm_campaign: 'diwali-2026',
            utm_content: 'reel-a',
        });
        expect(vm.utmSource).toBe('meta');
        expect(vm.utmCampaign).toBe('diwali-2026');
        expect(vm.utmContent).toBe('reel-a');
    });

    it("shows '-' for each UTM value the lead was not tagged with", () => {
        const vm = recentLeadToVM({ response_id: 'r1', utm_campaign: 'diwali-2026' });
        expect(vm.utmSource).toBe('-');
        expect(vm.utmContent).toBe('-');
    });

    it('passes utm_content through the campaign Lead List row and the side view', () => {
        const row = {
            id: 'r1',
            _user: user,
            _utm_source: 'meta',
            _utm_campaign: 'diwali-2026',
            _utm_content: 'reel-a',
        } as unknown as CampaignUserTable;
        const vm = campaignRowToVM(row);
        expect(vm.utmSource).toBe('meta');
        expect(vm.utmContent).toBe('reel-a');
        expect(
            campaignRowToVM({ id: 'r2', _user: user } as unknown as CampaignUserTable).utmContent
        ).toBe('-');
        const student = mapCampaignRowToStudent(row) as unknown as Record<string, unknown>;
        expect(student._utm_content).toBe('reel-a');
        const fromRecent = mapRecentLeadToStudent({
            utm_content: 'reel-a',
            user,
        }) as unknown as Record<string, unknown>;
        expect(fromRecent._utm_content).toBe('reel-a');
    });
});
