import { describe, expect, it } from 'vitest';
import {
    DEFAULT_REPORT_OPTIONS_FORM,
    MAX_REPORT_STUDENT_FIELDS,
    cleanStudentFields,
    reportOptionsFormFromWire,
    reportOptionsWireFromForm,
    reportStudentFieldChoices,
} from '@/types/assessments/report-options';

describe('report options', () => {
    it('reads a stored null as the institute default', () => {
        expect(reportOptionsFormFromWire(null)).toEqual(DEFAULT_REPORT_OPTIONS_FORM);
        expect(reportOptionsFormFromWire(undefined)).toEqual(DEFAULT_REPORT_OPTIONS_FORM);
        expect(reportOptionsFormFromWire([])).toEqual(DEFAULT_REPORT_OPTIONS_FORM);
    });

    it('reads stored options, missing keys shown', () => {
        expect(reportOptionsFormFromWire({ show_correct_answer: false })).toEqual({
            useInstituteDefault: false,
            showQuestionWise: true,
            showYourAnswer: true,
            showCorrectAnswer: false,
            showExplanation: true,
            solutionsAfterEnd: false,
            aiReport: true,
            aiReportDefault: true,
            studentFields: [],
        });
    });

    it('keeps the AI report on by default and stores it only when it is turned off', () => {
        expect(DEFAULT_REPORT_OPTIONS_FORM.aiReport).toBe(true);
        expect(reportOptionsFormFromWire({ ai_report: false })).toEqual({
            ...DEFAULT_REPORT_OPTIONS_FORM,
            aiReport: false,
        });
        expect(reportOptionsFormFromWire({ solutions_after_end: true }).aiReport).toBe(true);
        expect(reportOptionsWireFromForm({ ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: false })).toEqual({
            ai_report: false,
        });
        expect(reportOptionsWireFromForm({ ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: true })).toBeNull();
        const custom = { ...DEFAULT_REPORT_OPTIONS_FORM, useInstituteDefault: false, showExplanation: false, aiReport: false };
        expect(reportOptionsFormFromWire(reportOptionsWireFromForm(custom))).toEqual(custom);
    });

    it('starts a test on the institute AI report default and stores it only when it differs', () => {
        // Institute default off: a test that never chose starts off and saves nothing for it.
        const fresh = reportOptionsFormFromWire(null, false);
        expect(fresh).toEqual({ ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: false, aiReportDefault: false });
        expect(reportOptionsWireFromForm(fresh)).toBeNull();
        expect(reportOptionsFormFromWire({ solutions_after_end: true }, false).aiReport).toBe(false);
        // Turned on for this test: stored, so it beats the default; reads back as on.
        const on = { ...fresh, aiReport: true };
        expect(reportOptionsWireFromForm(on)).toEqual({ ai_report: true });
        expect(reportOptionsFormFromWire({ ai_report: true }, false)).toEqual({
            ...fresh,
            aiReport: true,
        });
        // Its own choice survives a default of on, and off still stores under a default of on.
        expect(reportOptionsFormFromWire({ ai_report: false }, true).aiReport).toBe(false);
        expect(reportOptionsWireFromForm({ ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: false })).toEqual({
            ai_report: false,
        });
        // A form without the default (an older store) behaves as an institute default of on.
        const legacy = { ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: false } as Record<string, unknown>;
        delete legacy.aiReportDefault;
        expect(reportOptionsWireFromForm(legacy as never)).toEqual({ ai_report: false });
    });

    it('saves and reads the solutions hold on its own, without pinning the switches', () => {
        const form = { ...DEFAULT_REPORT_OPTIONS_FORM, solutionsAfterEnd: true };
        expect(reportOptionsWireFromForm(form)).toEqual({ solutions_after_end: true });
        expect(reportOptionsFormFromWire({ solutions_after_end: true })).toEqual(form);
    });

    it('round-trips the solutions hold with custom switches', () => {
        const wire = {
            show_question_wise: true,
            show_your_answer: true,
            show_correct_answer: true,
            show_explanation: false,
            solutions_after_end: true,
        };
        expect(reportOptionsWireFromForm(reportOptionsFormFromWire(wire))).toEqual(wire);
    });

    it('saves null for the institute default so the backend clears its own value', () => {
        expect(reportOptionsWireFromForm(DEFAULT_REPORT_OPTIONS_FORM)).toBeNull();
        expect(reportOptionsWireFromForm(undefined)).toBeNull();
    });

    it('round-trips custom options', () => {
        const wire = {
            show_question_wise: true,
            show_your_answer: false,
            show_correct_answer: false,
            show_explanation: true,
        };
        expect(reportOptionsWireFromForm(reportOptionsFormFromWire(wire))).toEqual(wire);
    });

    it('reads student fields saved without switches as the institute default plus fields', () => {
        expect(reportOptionsFormFromWire({ student_fields: ['Student Roll Number', 'College'] })).toEqual({
            ...DEFAULT_REPORT_OPTIONS_FORM,
            studentFields: ['Student Roll Number', 'College'],
        });
    });

    it('sends only the fields while the switches follow the institute default', () => {
        expect(
            reportOptionsWireFromForm({
                ...DEFAULT_REPORT_OPTIONS_FORM,
                studentFields: [' College ', 'college', ''],
            })
        ).toEqual({ student_fields: ['College'] });
        expect(
            reportOptionsWireFromForm({ ...DEFAULT_REPORT_OPTIONS_FORM, studentFields: [] })
        ).toBeNull();
    });

    it('round-trips custom switches with fields', () => {
        const wire = {
            show_question_wise: true,
            show_your_answer: true,
            show_correct_answer: false,
            show_explanation: true,
            student_fields: ['Student Roll Number'],
        };
        expect(reportOptionsWireFromForm(reportOptionsFormFromWire(wire))).toEqual(wire);
    });

    it('treats a form saved before student fields existed as having none', () => {
        const old = { ...DEFAULT_REPORT_OPTIONS_FORM, useInstituteDefault: false } as Record<string, unknown>;
        delete old.studentFields;
        expect(reportOptionsWireFromForm(old as never)).toEqual({
            show_question_wise: true,
            show_your_answer: true,
            show_correct_answer: true,
            show_explanation: true,
        });
    });

    it('caps and cleans the field list', () => {
        const many = Array.from({ length: MAX_REPORT_STUDENT_FIELDS + 5 }, (_, i) => `Field ${i}`);
        expect(cleanStudentFields(many)).toHaveLength(MAX_REPORT_STUDENT_FIELDS);
        expect(cleanStudentFields('College')).toEqual([]);
        expect(cleanStudentFields([1, ' Roll No ', null])).toEqual(['Roll No']);
    });

    it('offers form fields first, then institute fields, without name and email', () => {
        expect(
            reportStudentFieldChoices({
                formFields: ['Full Name', 'Email', 'Student Roll Number', 'School/College'],
                instituteFields: ['Student Roll Number', 'Branch of Engineering', 'Phone Number'],
                selected: ['Old Field'],
            })
        ).toEqual([
            { name: 'Student Roll Number', onForm: true },
            { name: 'School/College', onForm: true },
            { name: 'Branch of Engineering', onForm: false },
            { name: 'Phone Number', onForm: false },
            { name: 'Old Field', onForm: false },
        ]);
        // Before the registration form is saved nothing can be called "not on the form".
        expect(
            reportStudentFieldChoices({
                formFields: [],
                instituteFields: ['Student Roll Number'],
                selected: [],
            })
        ).toEqual([{ name: 'Student Roll Number', onForm: null }]);
    });
});
