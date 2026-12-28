import { describe, expect, it } from 'vitest';
import {
    carriesBrokenContact,
    createMaskRegistry,
    maskContactData,
    restoreContactData,
    restoreText,
    type MaskContext,
    type MaskOptions,
} from './contact-mask';
import { splitPhoneCountry } from './phone-country';

const all = { names: true, phones: true, emails: true };
const context = (over: Partial<MaskContext> = {}): MaskContext => ({
    options: all,
    registry: createMaskRegistry(),
    ...over,
});

const lead = {
    response_id: 'a1b2c3d4-0000-1111-2222-333344445555',
    campaign_name: 'Summer Campaign',
    assigned_counselor_name: 'Asha Verma',
    submitted_at_local: '1764825600000',
    user: {
        id: 'lead-1',
        full_name: 'Ravi Kumar',
        mobile_number: '919000000010',
        email: 'ravi.kumar@example.com',
    },
    parent_name: 'Suresh Kumar',
    parent_mobile: '+919000000078',
    custom_field_values: { f1: 'Ravi Kumar', f2: '9000001234', f3: 'Grade 6' },
    custom_field_metadata: {
        f1: { fieldName: 'Full Name' },
        f2: { fieldName: 'Alternate Phone' },
        f3: { fieldName: 'Grade' },
    },
};

describe('maskContactData', () => {
    it('masks the lead name, phone and email, and the same in custom fields', () => {
        const out = maskContactData(lead, context());
        expect(out.user.full_name).toBe('R•••• K••••');
        expect(out.user.mobile_number).toBe('••••••••••10');
        expect(out.user.email).toBe('r••••@e••••.com');
        expect(out.parent_name).toBe('S•••• K••••');
        expect(out.parent_mobile).toBe('+91••••••••78');
        expect(out.custom_field_values.f1).not.toContain('Ravi');
        expect(out.custom_field_values.f2).toMatch(/^•+34$/);
        expect(out.custom_field_values.f3).toBe('Grade 6');
    });

    it('leaves campaign names, counsellor names, ids and timestamps alone', () => {
        const out = maskContactData(lead, context());
        expect(out.campaign_name).toBe('Summer Campaign');
        expect(out.assigned_counselor_name).toBe('Asha Verma');
        expect(out.response_id).toBe(lead.response_id);
        expect(out.user.id).toBe('lead-1');
        expect(out.submitted_at_local).toBe('1764825600000');
    });

    it('does not modify the original object', () => {
        maskContactData(lead, context());
        expect(lead.user.full_name).toBe('Ravi Kumar');
    });

    it('masks call log rows', () => {
        const out = maskContactData(
            { lead_name: 'Neha Shah', lead_number: '+919000000033', counsellor_name: 'Asha' },
            context()
        );
        expect(out.lead_name).toBe('N•••• S••••');
        expect(out.lead_number).toBe('+91••••••••33');
        expect(out.counsellor_name).toBe('Asha');
    });

    it('masks only what is switched on', () => {
        const out = maskContactData(
            lead,
            context({ options: { names: false, phones: true, emails: false } })
        );
        expect(out.user.full_name).toBe('Ravi Kumar');
        expect(out.user.email).toBe('ravi.kumar@example.com');
        expect(out.user.mobile_number).toContain('•');
    });

    it("keeps the signed-in user's and staff records readable", () => {
        const me = { id: 'me', full_name: 'My Name', email: 'me@example.com' };
        const staff = { full_name: 'Asha Verma', email: 'asha@example.com', roles: ['COUNSELLOR'] };
        const out = maskContactData([me, staff], context({ selfUserId: 'me' }));
        expect(out).toEqual([me, staff]);
    });

    it('masks contacts written inside a sentence but not links', () => {
        const out = maskContactData(
            {
                description: 'Called +91 90000 00010 and mailed a@b.co today',
                url: 'https://x.com/file/9000000010',
            },
            context()
        );
        expect(out.description).not.toContain('00010 and');
        expect(out.description).not.toContain('a@b.co');
        expect(out.url).toBe('https://x.com/file/9000000010');
    });

    it('masks a plain `name` only on inbox rows', () => {
        const row = { name: 'Meera', email: 'meera@example.com' };
        expect(maskContactData(row, context()).name).toBe('Meera');
        expect(maskContactData(row, context({ plainNameIsPerson: true })).name).toBe('M••••');
    });
});

describe('restoring originals', () => {
    it('gives different originals different masks and restores each', () => {
        const registry = createMaskRegistry();
        const out = maskContactData(
            [{ phone: '9000000010' }, { phone: '9111111110' }],
            context({ registry })
        );
        expect(out[0]!.phone).not.toBe(out[1]!.phone);
        expect(restoreContactData(out, registry)).toEqual([
            { phone: '9000000010' },
            { phone: '9111111110' },
        ]);
    });

    it('restores a masked value inside a URL, encoded or not', () => {
        const registry = createMaskRegistry();
        const { phone } = maskContactData({ phone: '919000000010' }, context({ registry }));
        expect(restoreText(`/conversations/${encodeURIComponent(phone)}/messages`, registry)).toBe(
            '/conversations/919000000010/messages'
        );
        expect(restoreText(`/by-phone?phone=${phone}`, registry)).toBe(
            '/by-phone?phone=919000000010'
        );
    });
});

describe('carriesBrokenContact', () => {
    it('refuses values that are still masked or cut down from a mask', () => {
        expect(carriesBrokenContact({ user: { full_name: 'R•••• X' } }, all)).toBe(true);
        expect(carriesBrokenContact({ mobile_number: '+91 10' }, all)).toBe(true);
    });

    it('looks inside a body that was already turned into text', () => {
        expect(carriesBrokenContact(JSON.stringify({ note: 'call R••••' }), all)).toBe(true);
        expect(carriesBrokenContact(JSON.stringify({ note: 'call Ravi' }), all)).toBe(false);
    });

    it('lets ordinary saves through', () => {
        expect(
            carriesBrokenContact(
                { mobile_number: '919000000010', phone_country_code: '91', note: '• point one' },
                all
            )
        ).toBe(false);
    });
});

describe('masked phone numbers with the country code', () => {
    const withCountry: MaskOptions = { ...all, phoneCountry: splitPhoneCountry };
    const masked = (phone: unknown, options: MaskOptions = withCountry) =>
        maskContactData({ phone }, context({ options })).phone;

    it('keeps the country code however the number is stored', () => {
        expect(masked('971501234567')).toBe('+971•••••••67');
        expect(masked('447911123456')).toBe('+44••••••••56');
        expect(masked('+1 415 555 2671')).toBe('+1••••••••71');
        expect(masked('00966501234567')).toBe('+966•••••••67');
        expect(masked(971501234567)).toBe('+971•••••••67');
    });

    it('marks Indian numbers with and without the code as +91', () => {
        expect(masked('919000000010')).toBe('+91••••••••10');
        expect(masked('+91 90000 00078')).toBe('+91••••••••78');
        expect(masked('9876543210')).toBe('+91••••••••10');
    });

    it('falls back to the plain mask when the country is not certain', () => {
        expect(masked('557123456')).toBe('•••••••56');
        expect(masked('0012345678')).toBe('••••••••78');
    });

    it('is off unless switched on', () => {
        expect(masked('971501234567', all)).toBe('••••••••••67');
        expect(masked('+919000000078', all)).toBe('+91••••••••78');
    });

    it('keeps one number stored two ways apart, still ending in digits', () => {
        const registry = createMaskRegistry();
        const out = maskContactData(
            { phone: '971501234567', mobile: '+971 50 123 4567' },
            context({ options: withCountry, registry })
        );
        expect(out.phone).toBe('+971•••••••67');
        expect(out.mobile).toBe('+971••••••••67');
        expect(restoreText(out.phone, registry)).toBe('971501234567');
        expect(restoreText(out.mobile, registry)).toBe('+971 50 123 4567');
    });

    it('turns back into the real number on the way out, also inside a URL', () => {
        const registry = createMaskRegistry();
        const out = maskContactData(
            { phone: '971501234567' },
            context({ options: withCountry, registry })
        );
        expect(restoreText(out.phone, registry)).toBe('971501234567');
        const query = new URLSearchParams({ phone: out.phone }).toString();
        expect(restoreText(`/lead?${query}`, registry)).not.toContain('%E2%80%A2');
        expect(carriesBrokenContact({ mobile_number: out.phone }, withCountry)).toBe(true);
    });
});
