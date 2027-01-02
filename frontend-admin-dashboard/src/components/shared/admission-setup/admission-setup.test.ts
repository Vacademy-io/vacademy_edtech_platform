import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ BASE_URL: '', GET_INSITITUTE_SETTINGS: '/get' }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'i1' }));
vi.mock('@/routes/audience-manager/onboarding/-services/process-templates', () => ({}));

import { readAdmissionSetup, suggestedKind } from './admission-setup';

describe('admission set-up', () => {
    it('reads the kind an institute gave at sign-up, however it was typed', () => {
        expect(suggestedKind('School')).toBe('SCHOOL');
        expect(suggestedKind('University')).toBe('UNIVERSITY');
        expect(suggestedKind('Coaching Institute')).toBe('COACHING');
        expect(suggestedKind('coaching')).toBe('COACHING');
        expect(suggestedKind('Corporate')).toBeNull();
        expect(suggestedKind(null)).toBeNull();
    });

    it('is off until an institute chooses, and ignores a kind it does not know', () => {
        expect(readAdmissionSetup(undefined)).toEqual({
            kind: null,
            ask_every_lead: false,
            collapsed: false,
        });
        expect(readAdmissionSetup({ kind: 'HOSPITAL', ask_every_lead: 'yes' })).toEqual({
            kind: null,
            ask_every_lead: false,
            collapsed: false,
        });
        expect(readAdmissionSetup({ kind: 'SCHOOL', ask_every_lead: true }).ask_every_lead).toBe(
            true
        );
    });
});
