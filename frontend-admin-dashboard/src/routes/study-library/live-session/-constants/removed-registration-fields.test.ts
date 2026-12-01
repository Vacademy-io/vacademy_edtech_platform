import { describe, it, expect } from 'vitest';
import { transformFormToDTOStep2 } from '@/routes/study-library/live-session/-constants/helper';
import { AccessType } from '@/routes/study-library/live-session/-constants/enums';

/**
 * Removing a field from a live class's registration form must reach the backend.
 *
 * The save splits the on-screen fields into added (no id) and updated (has id); the
 * backend writes those and deletes nothing. So a removed field simply went missing from
 * the payload and stayed on the learner form. The ids the class was opened with that are
 * no longer on screen now go out as `removed_field_ids`; `deleted_field_ids` stays empty
 * because the backend hard-deletes the shared field for anything named there.
 */
const field = (id: string | undefined, label: string) => ({
    id,
    label,
    required: true,
    isDefault: false,
    type: 'text',
});

const buildForm = (overrides: Record<string, unknown> = {}) =>
    ({
        accessType: AccessType.PUBLIC,
        joinLink: 'https://learner.example.com/register/live-class?sessionId=s1',
        batchSelectionType: 'batch',
        selectedLearners: [],
        fields: [field('cf-name', 'Full Name'), field('cf-email', 'Email')],
        notifyBy: { mail: true, whatsapp: false },
        notifySettings: {
            onCreate: false,
            beforeLive: false,
            beforeLiveTime: [],
            onLive: false,
            onAttendance: false,
        },
        paymentEnabled: false,
        ...overrides,
    }) as unknown as Parameters<typeof transformFormToDTOStep2>[0];

const SAVED = ['cf-name', 'cf-email', 'cf-designation', 'cf-class'];

describe('removed registration fields', () => {
    it('names the saved fields that are no longer on the form', () => {
        const dto = transformFormToDTOStep2(buildForm(), 's1', [], null, [], SAVED);
        expect(dto.removed_field_ids).toEqual(['cf-designation', 'cf-class']);
        expect(dto.deleted_field_ids).toEqual([]);
        expect(dto.updated_fields.map((f) => f.id)).toEqual(['cf-name', 'cf-email']);
    });

    it('a newly added field (no id yet) is not mistaken for a removal', () => {
        const dto = transformFormToDTOStep2(
            buildForm({ fields: [...buildForm().fields, field(undefined, 'City')] }),
            's1',
            [],
            null,
            [],
            ['cf-name', 'cf-email']
        );
        expect(dto.removed_field_ids).toEqual([]);
        expect(dto.added_fields.map((f) => f.label)).toEqual(['City']);
    });

    it('removes nothing for a private class, whose empty field list is not an edit', () => {
        const dto = transformFormToDTOStep2(
            buildForm({ accessType: AccessType.PRIVATE, fields: [] }),
            's1',
            [],
            null,
            [],
            SAVED
        );
        expect(dto.removed_field_ids).toEqual([]);
    });

    it('removes nothing when no saved fields are passed (new class, bulk create)', () => {
        const dto = transformFormToDTOStep2(buildForm({ fields: [] }), 's1', []);
        expect(dto.removed_field_ids).toEqual([]);
    });
});
