import { describe, expect, it } from 'vitest';
import { ABSENCE_DEFAULTS, mergeAbsenceSettings } from '@/services/absence-followup';
import { settingsToSave, toggleStage } from './absence-settings-utils';

const defaults = { STUDENT_MISSED: 'Hello {{name}}', STAFF_ALERT: 'Follow up {{name}}' };

describe('absence follow-up settings', () => {
    it('loads defaults and keeps unknown keys (pilot_user_ids) on save', () => {
        const loaded = mergeAbsenceSettings({
            enabled: true,
            pilot_user_ids: ['u1'],
            max_stage: 3,
        });
        expect(loaded.staff_alert_stages).toEqual([2, 3, 4]);
        expect(loaded.channels).toEqual({ bell: true, push: true, email: false });
        const saved = settingsToSave(loaded, {}, defaults, '2026-12-21');
        expect(saved.pilot_user_ids).toEqual(['u1']);
        // Stages above the last stage are dropped.
        expect(saved.staff_alert_stages).toEqual([2, 3]);
    });

    it('sets count_from to today when switched on without one', () => {
        expect(
            settingsToSave({ ...ABSENCE_DEFAULTS, enabled: true }, {}, defaults, '2026-12-21')
                .count_from
        ).toBe('2026-12-21');
        expect(
            settingsToSave({ ...ABSENCE_DEFAULTS }, {}, defaults, '2026-12-21').count_from
        ).toBeNull();
        expect(
            settingsToSave(
                { ...ABSENCE_DEFAULTS, enabled: true, count_from: '2026-12-01' },
                {},
                defaults,
                '2026-12-21'
            ).count_from
        ).toBe('2026-12-01');
    });

    it('clamps numbers to what the server accepts', () => {
        const saved = settingsToSave(
            { ...ABSENCE_DEFAULTS, max_stage: 40, minutes_before: 1, risk_after_days: 500 },
            {},
            defaults,
            '2026-12-21'
        );
        expect(saved.max_stage).toBe(10);
        expect(saved.minutes_before).toBe(5);
        expect(saved.risk_after_days).toBe(120);
    });

    it('saves only wording that differs from the default', () => {
        const saved = settingsToSave(
            { ...ABSENCE_DEFAULTS, messages: { STAFF_RISK: 'kept', OTHER: 'x' } },
            { STUDENT_MISSED: 'Hi {{name}}', STAFF_ALERT: 'Follow up {{name}}' },
            defaults,
            '2026-12-21'
        );
        expect(saved.messages).toEqual({
            STUDENT_MISSED: 'Hi {{name}}',
            STAFF_RISK: 'kept',
            OTHER: 'x',
        });
    });

    it('toggles stages sorted and unique', () => {
        expect(toggleStage([3, 1], 2, true)).toEqual([1, 2, 3]);
        expect(toggleStage([1, 2], 2, true)).toEqual([1, 2]);
        expect(toggleStage([1, 2], 1, false)).toEqual([2]);
    });
});
