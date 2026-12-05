import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    NUMBER_PREFIX_PATTERN,
    applyCentreAssignments,
    buildBillingProfilePayload,
    centreOwners,
    normaliseModeCodes,
    parseStartNumber,
    planCentreAssignments,
    toBillingProfileFormValues,
    toBillingProfileWrite,
    type BillingProfile,
} from './billing-profiles';

const http = authenticatedAxiosInstance as unknown as Record<
    'get' | 'post' | 'put' | 'delete',
    ReturnType<typeof vi.fn>
>;

const saved: BillingProfile = {
    id: 'p1',
    institute_id: 'inst-1',
    name: 'North branch',
    status: 'ACTIVE',
    is_default: true,
    display_name: 'North Learning',
    legal_name: 'North Learning Pvt Ltd',
    tax_id_label: 'GSTIN',
    tax_id: '22AAAAA0000A1Z5',
    tax_ids: [{ label: 'PAN', value: 'AAAAA0000A' }],
    address_line: '1 Main Road',
    city: 'Pune',
    state: 'Maharashtra',
    state_code: '27',
    pin_code: '411001',
    country: 'India',
    contact_phone: '+91 90000 00000',
    contact_email: 'accounts@example.com',
    website: 'https://example.com',
    number_prefix: 'NB-',
    number_start_from: 100,
    series_key: 'abcd1234',
    logo_file_id: 'file-9',
    footer_text: 'Thank you',
    terms_text: 'No refunds',
    bank_details: 'A/C 123',
    offline_payment_modes: ['CASH', 'UPI'],
    centre_ids: ['c1', 'c2'],
    documents_issued: 4,
};

describe('buildBillingProfilePayload', () => {
    it('sends a saved identity back unchanged, including what the form does not edit', () => {
        const payload = buildBillingProfilePayload(toBillingProfileFormValues(saved), saved);
        expect(payload).toEqual({
            name: 'North branch',
            status: 'ACTIVE',
            is_default: true,
            display_name: 'North Learning',
            legal_name: 'North Learning Pvt Ltd',
            tax_id_label: 'GSTIN',
            tax_id: '22AAAAA0000A1Z5',
            tax_ids: [{ label: 'PAN', value: 'AAAAA0000A' }],
            address_line: '1 Main Road',
            city: 'Pune',
            state: 'Maharashtra',
            state_code: '27',
            pin_code: '411001',
            country: 'India',
            contact_phone: '+91 90000 00000',
            contact_email: 'accounts@example.com',
            website: 'https://example.com',
            number_prefix: 'NB-',
            number_start_from: 100,
            logo_file_id: 'file-9',
            footer_text: 'Thank you',
            terms_text: 'No refunds',
            bank_details: 'A/C 123',
            offline_payment_modes: ['CASH', 'UPI'],
        });
    });

    it('never sends the fields the server works out itself', () => {
        const payload = buildBillingProfilePayload(toBillingProfileFormValues(saved), saved);
        for (const key of ['id', 'institute_id', 'series_key', 'centre_ids', 'documents_issued']) {
            expect(payload).not.toHaveProperty(key);
        }
    });

    it('trims text, turns blanks into null and defaults a new identity to in use', () => {
        const values = toBillingProfileFormValues(null, {
            name: '  Head office  ',
            legal_name: '   ',
            number_prefix: ' HO- ',
            number_start_from: '',
        });
        const payload = buildBillingProfilePayload(values, null);
        expect(payload.name).toBe('Head office');
        expect(payload.legal_name).toBeNull();
        expect(payload.number_prefix).toBe('HO-');
        expect(payload.number_start_from).toBe(0);
        expect(payload.status).toBe('ACTIVE');
        expect(payload.is_default).toBe(false);
        expect(payload.tax_ids).toBeNull();
        expect(payload.logo_file_id).toBeNull();
        expect(payload.offline_payment_modes).toEqual([]);
    });

    it('keeps an identity that is not in use that way unless the switch is turned on', () => {
        const inactive = { ...saved, status: 'INACTIVE' };
        expect(toBillingProfileFormValues(inactive).active).toBe(false);
        expect(toBillingProfileWrite(inactive).status).toBe('INACTIVE');
        expect(toBillingProfileWrite(inactive, { is_default: true })).toMatchObject({
            status: 'INACTIVE',
            is_default: true,
            number_prefix: 'NB-',
        });
    });
});

describe('small helpers', () => {
    it('normalises payment mode codes the way the server stores them', () => {
        expect(normaliseModeCodes([' cash ', 'CASH', '', null, 'upi'])).toEqual(['CASH', 'UPI']);
        expect(normaliseModeCodes(null)).toEqual([]);
    });

    it('reads a start number as a whole number of 0 or more', () => {
        expect(parseStartNumber('250')).toBe(250);
        expect(parseStartNumber(' 7 ')).toBe(7);
        expect(parseStartNumber('')).toBe(0);
        expect(parseStartNumber('-3')).toBe(0);
        expect(parseStartNumber('abc')).toBe(0);
        expect(parseStartNumber(12.9)).toBe(12);
    });

    it('accepts the prefixes the server accepts', () => {
        for (const ok of ['NB-', 'A', 'a1/b_c.d-', 'X'.repeat(24)]) {
            expect(NUMBER_PREFIX_PATTERN.test(ok)).toBe(true);
        }
        for (const bad of ['', '-NB', 'N B', '{{seq}}', 'X'.repeat(25)]) {
            expect(NUMBER_PREFIX_PATTERN.test(bad)).toBe(false);
        }
    });

    it('maps each centre to the identity it uses', () => {
        const other = { ...saved, id: 'p2', name: 'South', centre_ids: ['c3'] };
        const owners = centreOwners([saved, other]);
        expect(owners.c1?.id).toBe('p1');
        expect(owners.c3?.id).toBe('p2');
        expect(owners.c9).toBeUndefined();
    });
});

describe('planCentreAssignments', () => {
    it('assigns the added centres and unassigns the removed ones', () => {
        expect(planCentreAssignments(['c1', 'c2'], ['c2', 'c3'])).toEqual({
            assign: ['c3'],
            unassign: ['c1'],
        });
    });

    it('does nothing when the choice did not change', () => {
        expect(planCentreAssignments(['c1', 'c2'], ['c2', 'c1'])).toEqual({
            assign: [],
            unassign: [],
        });
        expect(planCentreAssignments(null, undefined)).toEqual({ assign: [], unassign: [] });
    });

    it('assigns everything picked on a new identity', () => {
        expect(planCentreAssignments(undefined, ['c1', 'c1', ''])).toEqual({
            assign: ['c1'],
            unassign: [],
        });
    });
});

describe('applyCentreAssignments', () => {
    it('calls the assign and unassign routes and reports the centres that failed', async () => {
        http.put
            .mockReset()
            .mockImplementation((url: string) =>
                url.endsWith('/centres/c3') ? Promise.reject(new Error('no')) : Promise.resolve({})
            );
        http.delete.mockReset().mockResolvedValue({});

        const result = await applyCentreAssignments('inst-1', 'p1', {
            assign: ['c2', 'c3'],
            unassign: ['c1'],
        });

        expect(result.failed).toEqual(['c3']);
        expect(http.put.mock.calls.map((call) => call[0])).toEqual([
            expect.stringMatching(/\/admin-core-service\/v1\/billing-profiles\/p1\/centres\/c2$/),
            expect.stringMatching(/\/admin-core-service\/v1\/billing-profiles\/p1\/centres\/c3$/),
        ]);
        expect(http.put.mock.calls[0]?.[2]).toEqual({ params: { instituteId: 'inst-1' } });
        expect(http.delete.mock.calls[0]?.[0]).toMatch(
            /\/admin-core-service\/v1\/billing-profiles\/centres\/c1$/
        );
        expect(http.delete.mock.calls[0]?.[1]).toEqual({ params: { instituteId: 'inst-1' } });
    });
});
