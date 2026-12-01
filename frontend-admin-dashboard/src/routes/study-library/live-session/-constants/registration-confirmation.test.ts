import { describe, it, expect } from 'vitest';
import { transformFormToDTOStep2 } from '@/routes/study-library/live-session/-constants/helper';
import { AccessType } from '@/routes/study-library/live-session/-constants/enums';

/**
 * "When someone registers" is a public-class setting the backend keeps once per class, so a
 * public class must always send it — on or off — for an untick to switch it off. A private
 * class has no registration form and must never send it. It travels in its own field so an
 * older backend ignores it instead of rejecting an unknown notification type.
 */
const buildForm = (accessType: AccessType, onRegistration?: boolean) =>
    ({
        accessType,
        batchSelectionType: 'batch',
        selectedLearners: [],
        fields: [],
        notifyBy: { mail: true, whatsapp: true, push_notification: false, system_notification: false },
        notifySettings: { onCreate: false, onLive: true, onAttendance: false, onRegistration },
        paymentEnabled: false,
    }) as unknown as Parameters<typeof transformFormToDTOStep2>[0];

type Step2 = ReturnType<typeof transformFormToDTOStep2>;

describe('Registration confirmation setting', () => {
    it('public class, ticked: sent on, with the class channels', () => {
        const dto: Step2 = transformFormToDTOStep2(buildForm(AccessType.PUBLIC, true), 's-1', []);
        expect(dto.registration_confirmation?.notify).toBe(true);
        expect(dto.registration_confirmation?.notify_by.mail).toBe(true);
        expect(dto.registration_confirmation?.notify_by.whatsapp).toBe(true);
    });

    it('public class, unticked: still sent, as off', () => {
        const dto: Step2 = transformFormToDTOStep2(buildForm(AccessType.PUBLIC, false), 's-1', []);
        expect(dto.registration_confirmation?.notify).toBe(false);
    });

    it('private class: never sent', () => {
        const dto: Step2 = transformFormToDTOStep2(buildForm(AccessType.PRIVATE, true), 's-1', ['ps-1']);
        expect(dto.registration_confirmation).toBeUndefined();
    });

    it('never added as a notification action (an older backend would reject the type)', () => {
        const dto: Step2 = transformFormToDTOStep2(buildForm(AccessType.PUBLIC, true), 's-1', []);
        expect((dto.added_notification_actions ?? []).map((a) => a.type)).toEqual(['ON_LIVE']);
    });
});
