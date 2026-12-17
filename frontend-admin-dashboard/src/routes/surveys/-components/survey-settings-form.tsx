import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { MultiSelect, type OptionType } from '@/components/design-system/multi-select';
import { Textarea } from '@/components/ui/textarea';
import { Label } from '@/components/ui/label';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import type { DraftSurvey } from '../-utils/survey-draft';
import { SettingsCard, SwitchRow, SurveyInput } from './survey-bits';

interface Props {
    draft: DraftSurvey;
    onChange: (patch: Partial<DraftSurvey>) => void;
    /** Responses have arrived: anonymity can no longer be switched. */
    locked: boolean;
    problems: { minGroupSize: boolean; endBeforeStart: boolean };
}

/** Who can fill, how it is kept private, when it is open. The share link sits beside it. */
export function SurveySettingsForm({ draft, onChange, locked, problems }: Props) {
    const { t } = useTranslation('survey');
    const { instituteDetails } = useInstituteDetailsStore();

    // Courses are the packages behind the institute's batches; a batch is a package session.
    const { courseOptions, batchOptions } = useMemo(() => {
        const courses = new Map<string, OptionType>();
        const batches: OptionType[] = [];
        for (const b of instituteDetails?.batches_for_sessions ?? []) {
            const pkg = b.package_dto;
            if (pkg?.id && !courses.has(pkg.id)) {
                courses.set(pkg.id, { value: pkg.id, label: pkg.package_name });
            }
            batches.push({
                value: b.id,
                label: [pkg?.package_name, b.level?.level_name, b.session?.session_name]
                    .filter(Boolean)
                    .join(' · '),
            });
        }
        const byLabel = (a: OptionType, b: OptionType) => a.label.localeCompare(b.label);
        return {
            courseOptions: [...courses.values()].sort(byLabel),
            batchOptions: batches.sort(byLabel),
        };
    }, [instituteDetails?.batches_for_sessions]);

    const targeted = draft.targetPackageIds.length + draft.targetPackageSessionIds.length > 0;

    return (
        <div className="flex flex-col gap-4">
            <SettingsCard title={t('settings.audience.title')} description={t('settings.audience.description')}>
                <SwitchRow
                    id="survey-allow-learners"
                    label={t('settings.audience.learners')}
                    help={t('settings.audience.learnersHelp')}
                    checked={draft.allowLearners}
                    onChange={(v) => onChange({ allowLearners: v })}
                />
                {draft.allowLearners ? (
                    <div className="flex flex-col gap-3 rounded-md bg-neutral-50 p-4">
                        <p className="text-caption text-neutral-500">
                            {targeted
                                ? t('settings.audience.targetedNote')
                                : t('settings.audience.everyoneNote')}
                        </p>
                        <div className="flex flex-col gap-1">
                            <Label className="text-subtitle font-regular">
                                {t('settings.audience.courses')}
                            </Label>
                            <MultiSelect
                                options={courseOptions}
                                selected={draft.targetPackageIds}
                                onChange={(v) => onChange({ targetPackageIds: v })}
                                placeholder={t('settings.audience.coursesPlaceholder')}
                                checkboxes
                            />
                        </div>
                        <div className="flex flex-col gap-1">
                            <Label className="text-subtitle font-regular">
                                {t('settings.audience.batches')}
                            </Label>
                            <MultiSelect
                                options={batchOptions}
                                selected={draft.targetPackageSessionIds}
                                onChange={(v) => onChange({ targetPackageSessionIds: v })}
                                placeholder={t('settings.audience.batchesPlaceholder')}
                                checkboxes
                            />
                        </div>
                    </div>
                ) : null}
                <SwitchRow
                    id="survey-allow-staff"
                    label={t('settings.audience.staff')}
                    help={t('settings.audience.staffHelp')}
                    checked={draft.allowStaff}
                    onChange={(v) => onChange({ allowStaff: v })}
                />
                <SwitchRow
                    id="survey-allow-public"
                    label={t('settings.audience.public')}
                    help={t('settings.audience.publicHelp')}
                    checked={draft.allowPublic}
                    onChange={(v) => onChange({ allowPublic: v })}
                />
            </SettingsCard>

            <SettingsCard title={t('settings.privacy.title')}>
                <SwitchRow
                    id="survey-anonymous"
                    label={t('settings.privacy.anonymous')}
                    help={locked ? t('settings.privacy.lockedHelp') : t('settings.privacy.anonymousHelp')}
                    checked={draft.anonymous}
                    onChange={(v) => onChange({ anonymous: v })}
                    disabled={locked}
                />
                {draft.anonymous ? (
                    <div className="flex flex-col gap-1">
                        <SurveyInput
                            label={t('settings.privacy.minGroup')}
                            inputType="number"
                            input={String(draft.minGroupSize)}
                            onChangeFunction={(e) =>
                                onChange({ minGroupSize: Math.max(0, Math.floor(Number(e.target.value) || 0)) })
                            }
                            error={problems.minGroupSize ? t('problems.minGroupSize') : undefined}
                            size="medium"
                            className="sm:w-40"
                            min={2}
                        />
                        <p className="text-caption text-neutral-500">{t('settings.privacy.minGroupHelp')}</p>
                    </div>
                ) : null}
            </SettingsCard>

            <SettingsCard title={t('settings.schedule.title')} description={t('settings.schedule.description')}>
                <div className="grid gap-4 md:grid-cols-2">
                    <SurveyInput
                        label={t('settings.schedule.opens')}
                        inputType="datetime-local"
                        input={draft.startsAt}
                        onChangeFunction={(e) => onChange({ startsAt: e.target.value })}
                        className="sm:w-full"
                    />
                    <SurveyInput
                        label={t('settings.schedule.closes')}
                        inputType="datetime-local"
                        input={draft.endsAt}
                        onChangeFunction={(e) => onChange({ endsAt: e.target.value })}
                        error={problems.endBeforeStart ? t('problems.endBeforeStart') : undefined}
                        className="sm:w-full"
                    />
                </div>
                <SwitchRow
                    id="survey-allow-multiple"
                    label={t('settings.schedule.multiple')}
                    help={t('settings.schedule.multipleHelp')}
                    checked={draft.allowMultiple}
                    onChange={(v) => onChange({ allowMultiple: v })}
                />
            </SettingsCard>

            <SettingsCard title={t('settings.thanks.title')} description={t('settings.thanks.description')}>
                <Textarea
                    value={draft.thankYouMessage}
                    onChange={(e) => onChange({ thankYouMessage: e.target.value })}
                    rows={3}
                    aria-label={t('settings.thanks.title')}
                    placeholder={t('settings.thanks.placeholder')}
                />
            </SettingsCard>
        </div>
    );
}
