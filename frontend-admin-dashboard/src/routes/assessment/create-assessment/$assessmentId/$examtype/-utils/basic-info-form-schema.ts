import { z } from 'zod';
import { DEFAULT_PROCTORING_FORM } from '@/types/assessments/proctoring';
import { DEFAULT_EXAM_INTERFACE_FORM } from '@/types/assessments/exam-interface';
import { DEFAULT_REPORT_OPTIONS_FORM } from '@/types/assessments/report-options';
import type { ReportPagesForm } from '@/types/assessments/report-pages';

export const BasicInfoFormSchema = z.object({
    status: z.string(),
    testCreation: z.object({
        assessmentName: z.string().min(1, 'Assessment name is required'),
        subject: z.string(),
        assessmentInstructions: z.string(),
        liveDateRange: z
            .object({
                startDate: z.string().optional(),
                endDate: z.string().optional(),
            })
            .refine(
                (data) => {
                    // Ordering only. Whether the dates are required is decided by
                    // isBasicInfoStepComplete (a survey's are optional). With one side
                    // blank `new Date('')` is NaN, every comparison is false, and the
                    // End field showed this error while it still had a valid value.
                    const start = new Date(data.startDate ?? '').getTime();
                    const end = new Date(data.endDate ?? '').getTime();
                    if (Number.isNaN(start) || Number.isNaN(end)) return true;
                    return end > start;
                },
                {
                    message: 'End date must be greater than start date',
                    path: ['endDate'],
                }
            ),
    }),
    assessmentPreview: z.object({
        checked: z.boolean(),
        previewTimeLimit: z.string(),
    }),
    reattemptCount: z
        .string()
        .default('1') // Default to "1" to prevent undefined errors
        .refine(
            (value) => {
                const num = Number(value);
                return !isNaN(num) && num > 0;
            },
            {
                message: 'Reattempt count must be greater than 0',
                path: ['reattemptCount'],
            }
        ),
    submissionType: z.string(),
    durationDistribution: z.string(),
    evaluationType: z.string(),
    // No schema default: an unselected radio must fail loudly, not quietly
    // become a manually-checked assessment (see defaultResultTypeFor).
    resultType: z.string().min(1, 'Choose how results are evaluated'),
    // Automatic AI evaluation on submit. Off by default: it spends institute credits.
    aiEvaluationEnabled: z.boolean().default(false),
    // Pen-and-paper exam answered on a printed OMR sheet (single-correct MCQs only).
    omrMode: z.boolean().default(false),
    // Proctoring tier + knobs. NONE by default: the camera is only ever asked
    // for because someone chose a tier.
    proctoring: z
        .object({
            tier: z.enum(['NONE', 'BASIC', 'PRO', 'ULTRA']),
            cameraRequired: z.boolean(),
            snapshotIntervalSec: z.number().int().min(0).max(600),
            faceCheck: z.boolean(),
            maxViolations: z.number().int().min(0).max(20),
            showSelfView: z.boolean(),
        })
        .default(DEFAULT_PROCTORING_FORM),
    // Exam interface (the learner's test screen drawn like a known exam).
    // 'default' = the standard screen, saved as exam_interface null.
    examInterface: z
        .object({
            choice: z.string(),
            strict: z.boolean(),
            calculator: z.boolean().default(true),
            // Standard screen: passage beside the question (passage_beside_question).
            passageBeside: z.boolean().default(false),
            stored: z.record(z.unknown()).nullable(),
        })
        .default(DEFAULT_EXAM_INTERFACE_FORM),
    // What the student's report shows per question; saved as report_options
    // (null while useInstituteDefault is on).
    reportOptions: z
        .object({
            useInstituteDefault: z.boolean(),
            showQuestionWise: z.boolean(),
            showYourAnswer: z.boolean(),
            showCorrectAnswer: z.boolean(),
            showExplanation: z.boolean(),
            // Hide the question-wise items until the exam ends.
            solutionsAfterEnd: z.boolean().default(false),
            // Make an AI report for every student after they submit (starts as the institute default).
            aiReport: z.boolean().default(true),
            // The institute default this form was opened with; aiReport is saved only when it differs.
            aiReportDefault: z.boolean().default(true),
            // Registration fields printed under the student's name (this assessment only).
            studentFields: z.array(z.string()).default([]),
        })
        .default(DEFAULT_REPORT_OPTIONS_FORM),
    // Pages before/after the student's report (types/assessments/report-pages.ts). Loaded
    // from the server by the Report pages section; sent as report_pages only when changed.
    reportPages: z.custom<ReportPagesForm>().optional(),
    switchSections: z.boolean(),
    raiseReattemptRequest: z.boolean(),
    raiseTimeIncreaseRequest: z.boolean(),
});
