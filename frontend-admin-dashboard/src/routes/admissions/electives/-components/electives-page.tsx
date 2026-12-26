import { useEffect, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ListChecks, PencilSimple, Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Label } from '@/components/ui/label';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import {
    batchElectivesKey,
    deleteElectiveGroup,
    saveElectiveGroup,
    useBatchElectives,
    type BatchElectives,
    type ElectiveGroup,
} from '@/components/shared/electives/electives';
import { useFlowRuleOptions } from '@/routes/audience-manager/onboarding/-services/flow-rules';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

/** Elective groups of one batch: which subjects students choose between, and how many they take. */
export function ElectivesPage() {
    const { t } = useTranslation('electives');
    const terms = instituteTerms();
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const batches = useFlowRuleOptions(instituteId).lists.package_session_ids;
    const queryClient = useQueryClient();
    const [batchId, setBatchId] = useState('');
    const electives = useBatchElectives(batchId || undefined);
    const [editing, setEditing] = useState<ElectiveGroup | 'new' | null>(null);
    const data = electives.data;
    const name = new Map((data?.subjects ?? []).map((subject) => [subject.id, subject.name]));
    const refresh = () =>
        void queryClient.invalidateQueries({ queryKey: batchElectivesKey(batchId) });

    const remove = useMutation({
        mutationFn: (group: ElectiveGroup) => deleteElectiveGroup(group.id),
        onSuccess: () => {
            toast.success(t('page.removed'));
            refresh();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <div className="flex flex-col gap-4 p-2">
            <div className="min-w-0">
                <h1 className="text-h2 font-semibold text-neutral-900">{t('page.title')}</h1>
                <p className="max-w-3xl text-body text-neutral-500">{t('page.subtitle')}</p>
            </div>

            <div className="flex flex-wrap items-end gap-3">
                <div className="flex w-full min-w-0 max-w-md flex-col gap-1.5">
                    <Label>{terms.batch}</Label>
                    <SearchableSelect
                        options={batches}
                        value={batchId}
                        onChange={setBatchId}
                        placeholder={t('page.chooseBatch', { batch: terms.batch.toLowerCase() })}
                        searchPlaceholder={t('search')}
                        emptyText={t('page.noBatches', { batches: terms.batches.toLowerCase() })}
                    />
                </div>
                {data && data.subjects.length >= 2 && (
                    <MyButton buttonType="primary" scale="medium" onClick={() => setEditing('new')}>
                        <Plus size={16} /> {t('page.newGroup')}
                    </MyButton>
                )}
            </div>

            {!batchId ? (
                <div className="flex flex-col items-center gap-3 rounded-lg border border-neutral-200 bg-white px-6 py-12 text-center">
                    <ListChecks size={32} weight="duotone" className="text-primary-500" />
                    <p className="max-w-md text-body text-neutral-500">{t('page.pickFirst')}</p>
                </div>
            ) : !data ? null : data.subjects.length < 2 ? (
                <p className="rounded-lg border border-neutral-200 bg-white p-6 text-body text-neutral-600">
                    {t('page.fewSubjects')}
                </p>
            ) : (
                <>
                    {data.groups.length === 0 && (
                        <p className="rounded-lg border border-neutral-200 bg-white p-6 text-body text-neutral-600">
                            {t('page.noGroups')}
                        </p>
                    )}
                    {data.groups.map((group) => (
                        <section
                            key={group.id}
                            className="rounded-lg border border-neutral-200 bg-white"
                        >
                            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-neutral-100 px-4 py-3">
                                <div className="min-w-0">
                                    <h2 className="text-body font-medium text-neutral-900">
                                        {group.name}
                                    </h2>
                                    <p className="text-caption text-neutral-500">
                                        {t('page.rule', {
                                            count: group.choose_count,
                                            of: group.subject_ids.length,
                                        })}
                                    </p>
                                </div>
                                <div className="flex shrink-0 gap-2">
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => setEditing(group)}
                                    >
                                        <PencilSimple size={14} /> {t('edit')}
                                    </MyButton>
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        disable={remove.isPending}
                                        onClick={() => remove.mutate(group)}
                                    >
                                        <Trash size={14} /> {t('page.remove')}
                                    </MyButton>
                                </div>
                            </div>
                            <ul className="divide-y divide-neutral-100">
                                {group.subject_ids.map((subjectId) => (
                                    <li
                                        key={subjectId}
                                        className="flex items-center justify-between gap-3 px-4 py-2 text-body"
                                    >
                                        <span className="min-w-0 text-neutral-900">
                                            {name.get(subjectId) ?? t('removedSubject')}
                                        </span>
                                        <span className="shrink-0 text-caption text-neutral-500">
                                            {t('page.takers', {
                                                count: group.takers[subjectId] ?? 0,
                                            })}
                                        </span>
                                    </li>
                                ))}
                            </ul>
                        </section>
                    ))}
                    <p className="text-caption text-neutral-500">{t('page.everyone')}</p>
                </>
            )}

            {editing && data && (
                <GroupDialog
                    batch={data}
                    group={editing === 'new' ? null : editing}
                    onClose={() => setEditing(null)}
                    onSaved={refresh}
                />
            )}
        </div>
    );
}

function GroupDialog({
    batch,
    group,
    onClose,
    onSaved,
}: {
    batch: BatchElectives;
    group: ElectiveGroup | null;
    onClose: () => void;
    onSaved: () => void;
}) {
    const { t } = useTranslation('electives');
    const [name, setName] = useState(group?.name ?? '');
    const [count, setCount] = useState(String(group?.choose_count ?? 1));
    const [subjectIds, setSubjectIds] = useState<string[]>(group?.subject_ids ?? []);
    useEffect(() => {
        setName(group?.name ?? '');
        setCount(String(group?.choose_count ?? 1));
        setSubjectIds(group?.subject_ids ?? []);
    }, [group]);

    // A subject sits in one group, so the others' subjects are not on offer here.
    const taken = new Set(
        batch.groups.filter((other) => other.id !== group?.id).flatMap((other) => other.subject_ids)
    );
    const options = batch.subjects
        .filter((subject) => !taken.has(subject.id))
        .map((subject) => ({ value: subject.id, label: subject.name }));
    const choose = Number(count);
    const problem =
        subjectIds.length < 2
            ? t('group.needTwo')
            : !Number.isInteger(choose) || choose < 1 || choose >= subjectIds.length
              ? t('group.badCount', { max: subjectIds.length - 1 })
              : null;

    const save = useMutation({
        mutationFn: () =>
            saveElectiveGroup({
                id: group?.id ?? null,
                batch_id: batch.batch_id,
                name: name.trim(),
                choose_count: choose,
                subject_ids: subjectIds,
            }),
        onSuccess: () => {
            toast.success(t('group.saved'));
            onSaved();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <MyDialog
            heading={group ? t('group.edit') : t('group.new')}
            open
            onOpenChange={(open) => !open && onClose()}
            dialogWidth="w-full max-w-xl"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={!name.trim() || !!problem || save.isPending}
                        onClick={() => save.mutate()}
                    >
                        {t('save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-5 p-6">
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="elective-group-name">{t('group.name')}</Label>
                    <MyInput
                        id="elective-group-name"
                        inputType="text"
                        inputPlaceholder={t('group.namePlaceholder')}
                        input={name}
                        onChangeFunction={(event) => setName(event.target.value)}
                        className="w-full"
                    />
                </div>
                <div className="flex min-w-0 flex-col gap-1.5">
                    <Label>{t('group.subjects')}</Label>
                    <MultiSelect
                        portal={false}
                        checkboxes
                        options={options}
                        selected={subjectIds}
                        onChange={setSubjectIds}
                        placeholder={t('group.chooseSubjects')}
                    />
                </div>
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="elective-group-count">{t('group.count')}</Label>
                    <MyInput
                        id="elective-group-count"
                        inputType="number"
                        input={count}
                        onChangeFunction={(event) => setCount(event.target.value)}
                        className="w-28"
                    />
                    {subjectIds.length > 0 && problem && (
                        <p className="text-caption text-warning-700">{problem}</p>
                    )}
                </div>
                {group && <p className="text-caption text-neutral-500">{t('group.editHint')}</p>}
            </div>
        </MyDialog>
    );
}
