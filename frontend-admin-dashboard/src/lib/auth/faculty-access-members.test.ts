import { beforeEach, describe, expect, it } from 'vitest';
import type { AccessMapping } from '@/types/faculty-access';
import {
    isCallerSubOrgMember,
    processAccessMappings,
    saveFacultyAccessData,
} from './facultyAccessUtils';

const mapping = (over: Partial<AccessMapping>): AccessMapping =>
    ({
        id: 'm-1',
        userType: 'ROLE',
        accessType: 'PACKAGE_SESSION',
        accessId: 'ps-1',
        linkageType: 'SUB_ORG',
        suborgId: 'branch-1',
        status: 'ACTIVE',
        ...over,
    }) as AccessMapping;

const signInWith = (...mappings: AccessMapping[]) =>
    saveFacultyAccessData({ ...processAccessMappings(mappings), selectedSubOrgId: null });

describe('isCallerSubOrgMember', () => {
    beforeEach(() => localStorage.clear());

    it('is true for the admin and the team of a sub-org', () => {
        signInWith(mapping({ userType: 'ROOT_ADMIN' as AccessMapping['userType'] }));
        expect(isCallerSubOrgMember()).toBe(true);
        signInWith(mapping({ name: 'Asha' }));
        expect(isCallerSubOrgMember()).toBe(true);
    });

    it('is false for head office and for staff who only look after a sub-org', () => {
        expect(isCallerSubOrgMember()).toBe(false);
        signInWith(mapping({}));
        expect(isCallerSubOrgMember()).toBe(false);
        signInWith(mapping({ name: 'Asha', status: 'INACTIVE' as AccessMapping['status'] }));
        expect(isCallerSubOrgMember()).toBe(false);
    });
});
