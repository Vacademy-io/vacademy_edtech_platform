import { describe, expect, it } from 'vitest';
import { subOrgDisplayStatus } from './status-display';

describe('subOrgDisplayStatus', () => {
    it('shows the admin plan status while the sub-org is active', () => {
        expect(subOrgDisplayStatus({ plan_status: 'PENDING_FOR_PAYMENT', status: 'ACTIVE' })).toBe(
            'PENDING_FOR_PAYMENT'
        );
    });

    it('falls back to the sub-org status when there is no plan', () => {
        expect(subOrgDisplayStatus({ plan_status: null, status: 'ACTIVE' })).toBe('ACTIVE');
    });

    it('lets a non-active sub-org status win over an active plan', () => {
        expect(subOrgDisplayStatus({ plan_status: 'ACTIVE', status: 'INACTIVE' })).toBe('INACTIVE');
    });

    it('is null when neither is known', () => {
        expect(subOrgDisplayStatus({ plan_status: null, status: null })).toBeNull();
    });
});
