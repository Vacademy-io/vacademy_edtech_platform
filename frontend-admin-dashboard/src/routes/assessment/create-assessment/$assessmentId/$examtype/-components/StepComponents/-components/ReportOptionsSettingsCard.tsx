import { Control, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { FileText, Info } from '@phosphor-icons/react';
import { FormControl, FormField, FormItem, FormLabel } from '@/components/ui/form';
import { Switch } from '@/components/ui/switch';
import type { BasicSectionFormType } from '@/types/assessments/assessment-steps';
import type { ReportOptionsForm } from '@/types/assessments/report-options';
import { ReportStudentFieldsSection } from './ReportStudentFieldsSection';
import { ReportPagesSection } from './ReportPagesSection';

type ToggleName =
    | 'reportOptions.showQuestionWise'
    | 'reportOptions.showYourAnswer'
    | 'reportOptions.showCorrectAnswer'
    | 'reportOptions.showExplanation';

const TOGGLES: { name: ToggleName; key: string; perQuestion: boolean }[] = [
    { name: 'reportOptions.showQuestionWise', key: 'questionWise', perQuestion: false },
    { name: 'reportOptions.showYourAnswer', key: 'yourAnswer', perQuestion: true },
    { name: 'reportOptions.showCorrectAnswer', key: 'correctAnswer', perQuestion: true },
    { name: 'reportOptions.showExplanation', key: 'explanation', perQuestion: true },
];

/**
 * Step 1 "Student report" card: what the student's report shows per question —
 * the question-wise section itself, their answer, the correct answer and the
 * explanation. Saved per assessment as `report_options` (types/assessments/report-options.ts);
 * "Institute default" saves null so the institute's report settings apply.
 * "Show solutions after exam ends" and "AI report for every student" work with either choice and
 * are this assessment's own.
 * Below that, the registration details printed under the student's name (student_fields)
 * and the extra pages before/after the report, both always this assessment's own choice.
 */
export const ReportOptionsSettingsCard = ({
    control,
    instituteId,
    assessmentId,
    formFieldNames = [],
    hasEndTime = false,
    resultType,
}: {
    control: Control<BasicSectionFormType>;
    instituteId?: string;
    /** The saved test's id (empty while it is not saved yet), for its report pages. */
    assessmentId?: string | null;
    /** This test's saved registration form fields, in form order. */
    formFieldNames?: string[];
    /** Whether this type of test closes (mock and practice never do). */
    hasEndTime?: boolean;
    /** The chosen result release type, to warn when scores are held too. */
    resultType?: string;
}) => {
    const { t } = useTranslation('assessmentStep1BasicInfo');
    const options = useWatch({ control, name: 'reportOptions' }) as ReportOptionsForm | undefined;
    const custom = options?.useInstituteDefault === false;
    const questionWise = options?.showQuestionWise !== false;

    return (
        <div
            className="flex flex-col gap-4 rounded-lg border border-slate-200 bg-white p-4"
            id="report-options-settings"
        >
            <div className="flex items-start gap-3">
                <div className="flex size-9 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <FileText className="size-4" />
                </div>
                <div className="flex flex-col">
                    <span className="text-sm font-semibold text-slate-900">
                        {t('reportOptions.title')}
                    </span>
                    <span className="text-xs text-slate-500">{t('reportOptions.description')}</span>
                </div>
            </div>

            <FormField
                control={control}
                name="reportOptions.useInstituteDefault"
                render={({ field }) => (
                    <FormItem className="flex items-center justify-between gap-4 space-y-0">
                        <div className="flex flex-col">
                            <FormLabel className="text-sm text-slate-900">
                                {t('reportOptions.instituteDefault.label')}
                            </FormLabel>
                            <span className="text-xs text-slate-500">
                                {t('reportOptions.instituteDefault.description')}
                            </span>
                        </div>
                        <FormControl>
                            <Switch
                                checked={field.value !== false}
                                onCheckedChange={field.onChange}
                            />
                        </FormControl>
                    </FormItem>
                )}
            />

            {custom && (
                <div className="flex flex-col gap-4 border-t border-slate-100 pt-4">
                    {TOGGLES.map((toggle) => (
                        <FormField
                            key={toggle.name}
                            control={control}
                            name={toggle.name}
                            render={({ field }) => (
                                <FormItem className="flex items-center justify-between gap-4 space-y-0">
                                    <div className="flex flex-col">
                                        <FormLabel className="text-sm text-slate-900">
                                            {t(`reportOptions.${toggle.key}.label`)}
                                        </FormLabel>
                                        <span className="text-xs text-slate-500">
                                            {t(`reportOptions.${toggle.key}.description`)}
                                        </span>
                                    </div>
                                    <FormControl>
                                        <Switch
                                            checked={field.value !== false}
                                            onCheckedChange={field.onChange}
                                            disabled={toggle.perQuestion && !questionWise}
                                        />
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                    ))}
                    <p className="flex items-start gap-2 text-xs text-slate-500">
                        <Info className="mt-0.5 size-3.5 shrink-0" />
                        <span>{t('reportOptions.appliesTo')}</span>
                    </p>
                </div>
            )}

            <FormField
                control={control}
                name="reportOptions.aiReport"
                render={({ field }) => (
                    <FormItem className="flex items-center justify-between gap-4 space-y-0 border-t border-slate-100 pt-4">
                        <div className="flex flex-col">
                            <FormLabel className="text-sm text-slate-900">
                                {t('reportOptions.aiReport.label')}
                            </FormLabel>
                            <span className="text-xs text-slate-500">
                                {t('reportOptions.aiReport.description')}
                            </span>
                            {options?.aiReportDefault === false && (
                                <span className="text-xs text-slate-500">
                                    {t('reportOptions.aiReport.instituteOff')}
                                </span>
                            )}
                        </div>
                        <FormControl>
                            <Switch
                                checked={field.value !== false}
                                onCheckedChange={field.onChange}
                            />
                        </FormControl>
                    </FormItem>
                )}
            />

            {hasEndTime && (
                <FormField
                    control={control}
                    name="reportOptions.solutionsAfterEnd"
                    render={({ field }) => (
                        <FormItem className="flex flex-col gap-2 space-y-0 border-t border-slate-100 pt-4">
                            <div className="flex items-center justify-between gap-4">
                                <div className="flex flex-col">
                                    <FormLabel className="text-sm text-slate-900">
                                        {t('reportOptions.solutionsAfterEnd.label')}
                                    </FormLabel>
                                    <span className="text-xs text-slate-500">
                                        {t('reportOptions.solutionsAfterEnd.description')}
                                    </span>
                                </div>
                                <FormControl>
                                    <Switch
                                        checked={field.value === true}
                                        onCheckedChange={field.onChange}
                                    />
                                </FormControl>
                            </div>
                            {field.value === true && resultType === 'AUTO_AFTER_ASSESSMENT_END' && (
                                <p className="flex items-start gap-2 text-xs text-slate-500">
                                    <Info className="mt-0.5 size-3.5 shrink-0" />
                                    <span>
                                        {t('reportOptions.solutionsAfterEnd.scoreAlsoHeld')}
                                    </span>
                                </p>
                            )}
                        </FormItem>
                    )}
                />
            )}

            <ReportStudentFieldsSection
                control={control}
                instituteId={instituteId}
                formFieldNames={formFieldNames}
            />

            <ReportPagesSection control={control} instituteId={instituteId} assessmentId={assessmentId} />
        </div>
    );
};
