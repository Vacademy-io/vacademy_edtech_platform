import { describe, expect, it } from 'vitest';
import { convertDataToStep3 } from './helper';

const notify = (reportGenerated: boolean) => ({
    when_assessment_created: false,
    before_assessment_goes_live: { checked: false, value: '' },
    when_assessment_live: false,
    when_student_appears: false,
    when_student_finishes_test: false,
    when_assessment_report_generated: reportGenerated,
});

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const form = (parentsTicked: boolean): any => ({
    status: 'COMPLETE',
    closed_test: true,
    open_test: {
        checked: false,
        start_date: '',
        end_date: '',
        instructions: '',
        custom_fields: [],
    },
    select_batch: { checked: true, batch_details: {} },
    select_individually: { checked: false, student_details: [] },
    join_link: '',
    show_leaderboard: false,
    notify_student: notify(true),
    notify_parent: notify(parentsTicked),
});

describe('assessment edit — Notify Parents box', () => {
    it('sends the parents choice as report_on_release', () => {
        expect(convertDataToStep3(form(true), form(false)).notify_parent.report_on_release).toBe(
            false
        );
        expect(convertDataToStep3(form(false), form(true)).notify_parent.report_on_release).toBe(
            true
        );
    });

    it('does not add the choice to the learners', () => {
        expect(
            'report_on_release' in convertDataToStep3(form(true), form(true)).notify_student
        ).toBe(false);
    });
});
