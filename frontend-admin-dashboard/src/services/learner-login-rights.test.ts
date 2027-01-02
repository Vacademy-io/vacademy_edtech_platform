import { describe, expect, it } from 'vitest';
import { contactLocked, learnerLoginAccess, loginsWithheld } from './learner-login-rights';
import type { LearnerManagementSettings } from '@/types/display-settings';

const card = (over: Partial<LearnerManagementSettings> = {}): LearnerManagementSettings => ({
    allowPortalAccess: true,
    allowViewPassword: true,
    allowSendResetPasswordMail: true,
    showApprovalToggle: false,
    ...over,
});
const rights = (allowed: boolean, enforced = true) => ({
    enforced,
    view: allowed,
    edit: allowed,
    portal: allowed,
});

describe('learnerLoginAccess', () => {
    it('follows the display settings alone where the server does not enforce the rights', () => {
        const expected = {
            canView: true,
            canEdit: false,
            canOpenPortal: true,
            canShare: true,
        };
        expect(learnerLoginAccess(card(), false, rights(false, false))).toEqual(expected);
        expect(learnerLoginAccess(card(), false, undefined)).toEqual(expected);
        expect(learnerLoginAccess(card(), true, undefined).canEdit).toBe(true);
    });

    it('offers other roles nothing the server refuses, whatever their old switches say', () => {
        expect(
            learnerLoginAccess(card({ allowEditCredentials: true }), false, rights(false))
        ).toEqual({ canView: false, canEdit: false, canOpenPortal: false, canShare: true });
    });

    it('offers other roles what the server allows, whatever their old switches say', () => {
        const off = card({ allowViewPassword: false, allowPortalAccess: false });
        expect(learnerLoginAccess(off, false, rights(true))).toEqual({
            canView: true,
            canEdit: true,
            canOpenPortal: true,
            canShare: true,
        });
    });

    it('keeps what the admin role hides from itself', () => {
        const access = learnerLoginAccess(card({ allowViewPassword: false }), true, rights(true));
        expect(access).toEqual({
            canView: false,
            canEdit: true,
            canOpenPortal: true,
            canShare: false,
        });
    });
});

describe('loginsWithheld', () => {
    it('is true only when the server enforces the rights and refuses', () => {
        expect(loginsWithheld(rights(false))).toBe(true);
        expect(loginsWithheld(rights(true))).toBe(false);
        expect(loginsWithheld(rights(false, false))).toBe(false);
        expect(loginsWithheld(undefined)).toBe(false);
    });
});

describe('contactLocked', () => {
    it('follows the right to change logins, and only where the server enforces it', () => {
        const answer = { view: true, portal: true };
        expect(contactLocked({ ...answer, enforced: true, edit: false })).toBe(true);
        expect(contactLocked({ ...answer, enforced: true, edit: true })).toBe(false);
        expect(contactLocked({ ...answer, enforced: false, edit: false })).toBe(false);
        expect(contactLocked(undefined)).toBe(false);
    });
});
