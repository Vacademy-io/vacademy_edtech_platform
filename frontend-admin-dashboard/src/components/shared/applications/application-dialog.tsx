/** Start an application for somebody, or change the courses on one. */
import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    AsyncSearchableSelect,
    type SearchableSelectOption,
} from '@/components/design-system/async-searchable-select';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { IntakeChoiceFields } from '@/components/shared/intakes/intake-choice-fields';
import type { InterestChoice } from '@/components/shared/intakes/intakes';
import { Label } from '@/components/ui/label';
import { fetchRecentLeads } from '@/routes/audience-manager/list/-services/get-recent-leads';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import { USER_ROLES, fetchAutosuggestUsers } from '@/services/user-autosuggest';
import {
    changeCourses,
    refreshApplications,
    startApplication,
    type Application,
    type ApplicationIntake,
} from './applications';

const MIN_SEARCH = 3;

/** Leads and learners. Somebody who is both shows once. */
async function findPeople(instituteId: string, search: string) {
    const query = search.trim();
    if (query.length < MIN_SEARCH) return { options: [], hasMore: false };
    const [leads, learners] = await Promise.allSettled([
        fetchRecentLeads({
            institute_id: instituteId,
            search_query: query,
            conversion_status_filter: 'ALL',
            page: 0,
            size: 10,
        }),
        fetchAutosuggestUsers({ instituteId, query, roles: [USER_ROLES.STUDENT] }),
    ]);
    if (leads.status === 'rejected' && learners.status === 'rejected') throw leads.reason;
    const people = new Map<string, SearchableSelectOption>();
    const add = (id?: string, ...parts: Array<string | null | undefined>) => {
        const label = parts.filter(Boolean).join(' · ');
        if (id && label && !people.has(id)) people.set(id, { value: id, label });
    };
    if (leads.status === 'fulfilled') {
        leads.value.content.forEach((l) =>
            add(
                l.user?.id ?? l.user_id,
                l.user?.full_name ?? l.parent_name,
                l.user?.mobile_number || l.parent_mobile || l.user?.email || l.parent_email
            )
        );
    }
    if (learners.status === 'fulfilled') {
        learners.value.forEach((u) => add(u.id, u.full_name, u.mobile_number || u.email));
    }
    return { options: [...people.values()], hasMore: false };
}

export function ApplicationDialog({
    instituteId,
    intakes,
    startIntakeId,
    person,
    application,
    onClose,
}: {
    instituteId: string;
    intakes: ApplicationIntake[];
    startIntakeId?: string;
    /** Already known when opened from somebody's profile. */
    person?: { id: string };
    /** Present = change its courses. */
    application?: Application;
    onClose: () => void;
}) {
    const { t } = useTranslation('applications');
    const queryClient = useQueryClient();
    const [who, setWho] = useState<SearchableSelectOption | null>(null);
    const [choice, setChoice] = useState<InterestChoice>({
        intakeId: application?.intake_id ?? startIntakeId ?? intakes[0]?.id ?? '',
        programmeIds:
            application?.choices
                .filter((c) => c.decision !== 'RELEASED')
                .map((c) => c.programme_id) ?? [],
    });
    const userId = person?.id ?? who?.value ?? '';
    const intake = intakes.find((i) => i.id === choice.intakeId);
    const tooMany = !!intake && choice.programmeIds.length > intake.max_choices;

    const { mutate: save, isPending } = useMutation({
        mutationFn: (): Promise<unknown> =>
            application
                ? changeCourses(application.id, choice.programmeIds)
                : startApplication({
                      intake_id: choice.intakeId,
                      user_id: userId,
                      programme_ids: choice.programmeIds,
                  }),
        onSuccess: () => {
            toast.success(t(application ? 'dialog.changed' : 'dialog.started'));
            refreshApplications(queryClient);
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t(application ? 'dialog.change' : 'dialog.start')}
            dialogWidth="w-full max-w-lg"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={
                            isPending ||
                            !choice.programmeIds.length ||
                            tooMany ||
                            (!application && (!userId || !intake))
                        }
                        onClick={() => save()}
                    >
                        {t(application ? 'save' : 'dialog.startNow')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-5 p-6">
                {!application && !person && (
                    <div className="flex min-w-0 flex-col gap-2">
                        <Label className="text-body font-medium text-neutral-700">
                            {t('dialog.who')}
                        </Label>
                        <AsyncSearchableSelect
                            value={who?.value ?? ''}
                            selectedLabel={who?.label}
                            onChange={(value, option) => setWho(option ?? { value, label: value })}
                            loadOptions={(search) => findPeople(instituteId, search)}
                            placeholder={t('dialog.choosePerson')}
                            searchPlaceholder={t('dialog.searchPerson')}
                            emptyText={t('dialog.nobody')}
                        />
                        <p className="text-caption text-neutral-500">{t('dialog.whoHint')}</p>
                    </div>
                )}
                <IntakeChoiceFields
                    intakes={intakes.map((i) => ({
                        id: i.id,
                        name: i.name,
                        programmes: i.programmes.map((p) => ({
                            ...p,
                            package_name: p.programme_name,
                        })),
                    }))}
                    value={choice}
                    onChange={setChoice}
                    disabled={isPending}
                    noneLabel={t('chooseIntake')}
                    coursesLabel={t('dialog.courses')}
                    hint={t('dialog.coursesHint', { count: intake?.max_choices ?? 1 })}
                    fixedIntake={!!application}
                    inDialog
                />
                {tooMany && (
                    <p className="text-caption text-danger-600">
                        {t('dialog.tooMany', { count: intake.max_choices })}
                    </p>
                )}
            </div>
        </MyDialog>
    );
}
