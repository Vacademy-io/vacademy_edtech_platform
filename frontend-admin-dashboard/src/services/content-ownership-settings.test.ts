import { describe, expect, it } from 'vitest';
import {
    cleanRoleNames,
    isRoleSelected,
    mergeContentOwnership,
    readContentOwnership,
} from './content-ownership-settings';

describe('content ownership setting', () => {
    it('reads nothing saved as off with no roles', () => {
        expect(readContentOwnership(null)).toEqual({ branchLectures: false, sharedContentRoles: [] });
        expect(readContentOwnership({ branchLectures: 'true' })).toEqual({
            branchLectures: false,
            sharedContentRoles: [],
        });
    });

    it('reads the switch and cleans the role list', () => {
        expect(
            readContentOwnership({
                branchLectures: true,
                sharedContentRoles: [' Senior Faculty ', 'senior faculty', '', 7, 'Coordinator'],
            })
        ).toEqual({ branchLectures: true, sharedContentRoles: ['Senior Faculty', 'Coordinator'] });
        expect(cleanRoleNames('Senior Faculty')).toEqual([]);
    });

    it('keeps keys it does not own when saving', () => {
        expect(
            mergeContentOwnership(
                { branchLectures: false, somethingElse: { a: 1 } },
                { branchLectures: true, sharedContentRoles: ['Coordinator', ' coordinator'] }
            )
        ).toEqual({
            branchLectures: true,
            sharedContentRoles: ['Coordinator'],
            somethingElse: { a: 1 },
        });
        expect(mergeContentOwnership(null, { branchLectures: false, sharedContentRoles: [] })).toEqual({
            branchLectures: false,
            sharedContentRoles: [],
        });
    });

    it('matches a selected role ignoring case', () => {
        expect(isRoleSelected(['Senior Faculty'], 'SENIOR FACULTY ')).toBe(true);
        expect(isRoleSelected(['Senior Faculty'], 'Faculty')).toBe(false);
    });
});
