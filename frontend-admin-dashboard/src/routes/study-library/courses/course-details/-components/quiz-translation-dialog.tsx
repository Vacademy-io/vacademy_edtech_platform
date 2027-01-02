/**
 * Course header → "Quiz translation": the language learners see next to each
 * quiz question (side-by-side quiz translation).
 *
 * Stored in the course's own settings (package.course_setting,
 * QUIZ_TRANSLATION_SETTING). A quiz shows the translation only when its own
 * "Show translation" switch is on, so graded quizzes stay untranslated.
 */
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { toast } from 'sonner';
import { Columns } from '@phosphor-icons/react';

import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import SelectField from '@/components/design-system/select-field';
import { Form } from '@/components/ui/form';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { getLanguageSetting } from '@/services/language-settings';
import { normalizeLocale } from '@/i18n/locales';
import { getTranslationTargetOptions } from '@/services/translation/translation-languages';
import {
    getQuizTranslationSetting,
    saveQuizTranslationSetting,
} from '@/services/translation/quiz-translation-setting';

/** Select value for "no translation". */
export const QUIZ_TRANSLATION_OFF = 'OFF';

const formSchema = z.object({ locale: z.string().min(1) });
type FormValues = z.infer<typeof formSchema>;

interface QuizTranslationDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageId: string;
}

export function QuizTranslationDialog({
    open,
    onOpenChange,
    packageId,
}: QuizTranslationDialogProps) {
    const { t } = useTranslation();
    const [loading, setLoading] = useState(false);
    const [loadFailed, setLoadFailed] = useState(false);
    const [saving, setSaving] = useState(false);

    const sourceLocale = normalizeLocale(getLanguageSetting()?.content_source_locale);
    const languageOptions = useMemo(
        () => [
            {
                _id: QUIZ_TRANSLATION_OFF,
                value: QUIZ_TRANSLATION_OFF,
                label: t('translation.quizDialog.off'),
            },
            ...getTranslationTargetOptions(sourceLocale),
        ],
        [sourceLocale, t]
    );

    const form = useForm<FormValues>({
        resolver: zodResolver(formSchema),
        defaultValues: { locale: QUIZ_TRANSLATION_OFF },
    });

    useEffect(() => {
        if (!open) return;
        let active = true;
        setLoading(true);
        setLoadFailed(false);
        getQuizTranslationSetting(packageId)
            .then((setting) => {
                if (active) form.reset({ locale: setting.locale ?? QUIZ_TRANSLATION_OFF });
            })
            .catch(() => {
                if (active) setLoadFailed(true);
            })
            .finally(() => {
                if (active) setLoading(false);
            });
        return () => {
            active = false;
        };
    }, [open, packageId, form]);

    const handleSave = form.handleSubmit(async ({ locale }) => {
        setSaving(true);
        try {
            await saveQuizTranslationSetting(packageId, {
                locale: locale === QUIZ_TRANSLATION_OFF ? null : locale,
            });
            toast.success(t('translation.quizDialog.saved'));
            onOpenChange(false);
        } catch {
            toast.error(t('translation.quizDialog.saveFailed'));
        } finally {
            setSaving(false);
        }
    });

    const footer = (
        <div className="flex w-full items-center justify-end gap-2">
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                onClick={() => onOpenChange(false)}
            >
                {t('actions.cancel')}
            </MyButton>
            <MyButton
                type="button"
                buttonType="primary"
                scale="medium"
                disable={loading || loadFailed || saving}
                onClick={handleSave}
            >
                {saving ? t('translation.quizDialog.saving') : t('translation.quizDialog.save')}
            </MyButton>
        </div>
    );

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={t('translation.quizDialog.heading')}
            dialogWidth="max-w-lg"
            footer={footer}
        >
            <div className="flex flex-col gap-4 p-6">
                <div className="flex items-start gap-3 rounded-md border border-primary-100 bg-primary-50 p-3">
                    <Columns size={20} className="mt-0.5 shrink-0 text-primary-500" />
                    <div className="flex flex-col gap-1">
                        <p className="text-body text-neutral-700">
                            {t('translation.quizDialog.intro')}
                        </p>
                        <p className="text-caption text-neutral-500">
                            {t('translation.quizDialog.noCredits')}
                        </p>
                    </div>
                </div>

                {loading ? (
                    <DashboardLoader />
                ) : loadFailed ? (
                    <p className="text-body text-danger-600">
                        {t('translation.quizDialog.loadFailed')}
                    </p>
                ) : (
                    <Form {...form}>
                        <form className="flex flex-col gap-2" onSubmit={handleSave}>
                            <SelectField
                                label={t('translation.quizDialog.language')}
                                name="locale"
                                options={languageOptions}
                                control={form.control}
                                className="w-full"
                                labelStyle="w-full"
                            />
                        </form>
                    </Form>
                )}

                <div className="flex flex-col gap-1">
                    <p className="text-subtitle font-medium text-neutral-700">
                        {t('translation.quizDialog.stepsTitle')}
                    </p>
                    <ol className="list-decimal space-y-1 ps-5 text-caption text-neutral-600">
                        <li>{t('translation.quizDialog.step1')}</li>
                        <li>{t('translation.quizDialog.step2')}</li>
                        <li>{t('translation.quizDialog.step3')}</li>
                    </ol>
                </div>
            </div>
        </MyDialog>
    );
}
