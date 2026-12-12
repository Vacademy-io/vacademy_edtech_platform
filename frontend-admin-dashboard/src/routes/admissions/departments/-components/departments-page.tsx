import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Archive, PencilSimple, Plus, TreeStructure } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { Label } from '@/components/ui/label';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import {
    archiveDepartment,
    collectingCentre,
    createDepartment,
    departmentTree,
    departmentsKey,
    updateDepartment,
    useDepartments,
    withDescendants,
    type Department,
    type SaveDepartment,
} from '@/components/shared/departments/departments';
import { refreshApplications } from '@/components/shared/applications/applications';
import { useFlowRuleOptions } from '@/routes/audience-manager/onboarding/-services/flow-rules';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

const NONE = 'none';
const EMPTY: SaveDepartment = {
    name: '',
    code: null,
    parent_id: null,
    course_ids: [],
    centre_id: null,
};

/** Departments (schools, faculties, wings): what each is part of, its courses, and who collects its fees. */
export function DepartmentsPage() {
    const { t } = useTranslation('departments');
    const terms = instituteTerms();
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const queryClient = useQueryClient();
    const departments = useDepartments(instituteId);
    const options = useFlowRuleOptions(instituteId).lists;
    const [editing, setEditing] = useState<{ id: string | null; start: SaveDepartment } | null>(
        null
    );
    const [archiving, setArchiving] = useState<Department | null>(null);

    const list = useMemo(() => departments.data ?? [], [departments.data]);
    const rows = useMemo(() => departmentTree(list), [list]);
    const courseName = useMemo(
        () => new Map(options.course_ids.map((o) => [o.value, o.label])),
        [options.course_ids]
    );

    const refresh = () => {
        void queryClient.invalidateQueries({ queryKey: departmentsKey(instituteId) });
        refreshApplications(queryClient);
    };
    const archive = useMutation({
        mutationFn: (department: Department) => archiveDepartment(instituteId, department.id),
        onSuccess: () => {
            toast.success(t('archived'));
            setArchiving(null);
            refresh();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    if (departments.isLoading) return <DashboardLoader />;

    return (
        <div className="flex flex-col gap-4 p-2">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="min-w-0">
                    <h1 className="text-h2 font-semibold text-neutral-900">{t('title')}</h1>
                    <p className="max-w-3xl text-body text-neutral-500">
                        {t('subtitle', { courses: terms.courses.toLowerCase() })}
                    </p>
                </div>
                <MyButton
                    buttonType="primary"
                    scale="medium"
                    onClick={() => setEditing({ id: null, start: EMPTY })}
                >
                    <Plus size={16} /> {t('new')}
                </MyButton>
            </div>

            {rows.length === 0 ? (
                <div className="flex flex-col items-center gap-3 rounded-lg border border-neutral-200 bg-white px-6 py-12 text-center">
                    <TreeStructure size={32} weight="duotone" className="text-primary-500" />
                    <h2 className="text-title font-semibold text-neutral-900">
                        {t('empty.title')}
                    </h2>
                    <p className="max-w-md text-body text-neutral-500">{t('empty.hint')}</p>
                </div>
            ) : (
                <ul className="divide-y divide-neutral-100 rounded-lg border border-neutral-200 bg-white">
                    {rows.map(({ department, depth }) => {
                        const names = department.course_ids
                            .map((id) => courseName.get(id))
                            .filter(Boolean);
                        const centre = collectingCentre(list, department);
                        return (
                            <li
                                key={department.id}
                                className="flex flex-wrap items-start justify-between gap-3 px-4 py-3"
                                style={{ paddingInlineStart: `${1 + Math.min(depth, 6) * 1.5}rem` }}
                            >
                                <div className="min-w-0 flex-1">
                                    <p className="text-body font-medium text-neutral-900">
                                        {department.name}
                                        {department.code && (
                                            <span className="ms-2 text-caption font-normal text-neutral-500">
                                                {department.code}
                                            </span>
                                        )}
                                    </p>
                                    <p className="text-caption text-neutral-600">
                                        {names.length > 0
                                            ? names.join(', ')
                                            : t('noCourses', {
                                                  courses: terms.courses.toLowerCase(),
                                              })}
                                    </p>
                                    <p className="text-caption text-neutral-500">
                                        {centre ? t('collectsAs', { centre }) : t('organisesOnly')}
                                    </p>
                                </div>
                                <div className="flex shrink-0 gap-2">
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() =>
                                            setEditing({
                                                id: department.id,
                                                start: {
                                                    name: department.name,
                                                    code: department.code,
                                                    parent_id: department.parent_id,
                                                    course_ids: department.course_ids,
                                                    centre_id: department.centre_id,
                                                },
                                            })
                                        }
                                    >
                                        <PencilSimple size={14} /> {t('edit')}
                                    </MyButton>
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() => setArchiving(department)}
                                    >
                                        <Archive size={14} /> {t('archive')}
                                    </MyButton>
                                </div>
                            </li>
                        );
                    })}
                </ul>
            )}

            {editing && (
                <DepartmentDialog
                    instituteId={instituteId}
                    id={editing.id}
                    start={editing.start}
                    list={list}
                    courses={options.course_ids}
                    centres={options.sub_org_ids}
                    onClose={() => setEditing(null)}
                    onSaved={refresh}
                />
            )}

            <MyDialog
                heading={t('archiveTitle', { name: archiving?.name ?? '' })}
                open={!!archiving}
                onOpenChange={(open) => !open && setArchiving(null)}
                dialogWidth="max-w-md"
                footer={
                    <div className="flex w-full justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setArchiving(null)}
                        >
                            {t('cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={archive.isPending}
                            onClick={() => archiving && archive.mutate(archiving)}
                        >
                            {t('archive')}
                        </MyButton>
                    </div>
                }
            >
                <p className="p-6 text-body text-neutral-700">
                    {t('archiveText', { courses: terms.courses.toLowerCase() })}
                </p>
            </MyDialog>
        </div>
    );
}

function DepartmentDialog({
    instituteId,
    id,
    start,
    list,
    courses,
    centres,
    onClose,
    onSaved,
}: {
    instituteId: string;
    id: string | null;
    start: SaveDepartment;
    list: Department[];
    courses: Array<{ value: string; label: string }>;
    centres: Array<{ value: string; label: string }>;
    onClose: () => void;
    onSaved: () => void;
}) {
    const { t } = useTranslation('departments');
    const terms = instituteTerms();
    const [form, setForm] = useState<SaveDepartment>(start);
    useEffect(() => setForm(start), [start]);
    const set = (patch: Partial<SaveDepartment>) =>
        setForm((current) => ({ ...current, ...patch }));

    const blocked = id ? withDescendants(list, id) : new Set<string>();
    const parents = departmentTree(list)
        .filter(({ department }) => !blocked.has(department.id))
        .map(({ department, depth }) => ({
            value: department.id,
            label: `${'— '.repeat(Math.min(depth, 6))}${department.name}`,
        }));
    // A course sits in one department, so say where each of the others is now.
    const elsewhere = new Map<string, string>();
    for (const department of list) {
        if (department.id === id) continue;
        department.course_ids.forEach((courseId) => elsewhere.set(courseId, department.name));
    }
    const moving = form.course_ids.filter((courseId) => elsewhere.has(courseId));

    const save = useMutation({
        mutationFn: () => {
            const body = { ...form, name: form.name.trim(), code: form.code?.trim() || null };
            return id
                ? updateDepartment(instituteId, id, body)
                : createDepartment(instituteId, body);
        },
        onSuccess: () => {
            toast.success(t('saved'));
            onSaved();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <MyDialog
            heading={id ? t('form.edit') : t('form.new')}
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
                        disable={!form.name.trim() || save.isPending}
                        onClick={() => save.mutate()}
                    >
                        {t('save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-5 p-6">
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                    <div className="flex flex-col gap-1.5 sm:col-span-2">
                        <Label htmlFor="department-name">{t('form.name')}</Label>
                        <MyInput
                            id="department-name"
                            inputType="text"
                            inputPlaceholder={t('form.namePlaceholder')}
                            input={form.name}
                            onChangeFunction={(event) => set({ name: event.target.value })}
                            className="w-full"
                        />
                    </div>
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="department-code">{t('form.code')}</Label>
                        <MyInput
                            id="department-code"
                            inputType="text"
                            inputPlaceholder={t('form.codePlaceholder')}
                            input={form.code ?? ''}
                            onChangeFunction={(event) => set({ code: event.target.value })}
                            className="w-full"
                        />
                    </div>
                </div>

                {parents.length > 0 && (
                    <div className="flex min-w-0 flex-col gap-1.5">
                        <Label>{t('form.partOf')}</Label>
                        <SearchableSelect
                            modal
                            options={[{ value: NONE, label: t('form.partOfNothing') }, ...parents]}
                            value={form.parent_id ?? NONE}
                            onChange={(value) => set({ parent_id: value === NONE ? null : value })}
                            placeholder={t('form.partOfNothing')}
                            searchPlaceholder={t('search')}
                            emptyText={t('form.partOfNothing')}
                        />
                    </div>
                )}

                <div className="flex min-w-0 flex-col gap-1.5">
                    <Label>{terms.courses}</Label>
                    <MultiSelect
                        portal={false}
                        checkboxes
                        options={courses.map((course) => ({
                            value: course.value,
                            label: elsewhere.has(course.value)
                                ? `${course.label} (${elsewhere.get(course.value)})`
                                : course.label,
                        }))}
                        selected={form.course_ids}
                        onChange={(course_ids) => set({ course_ids })}
                        placeholder={t('form.chooseCourses', {
                            courses: terms.courses.toLowerCase(),
                        })}
                    />
                    {moving.length > 0 && (
                        <p className="text-caption text-warning-700">
                            {t('form.moving', { count: moving.length })}
                        </p>
                    )}
                </div>

                <div className="flex min-w-0 flex-col gap-1.5">
                    <Label>{t('form.money')}</Label>
                    {centres.length === 0 ? (
                        <p className="text-caption text-neutral-500">{t('form.noCentres')}</p>
                    ) : (
                        <>
                            <SearchableSelect
                                modal
                                options={[{ value: NONE, label: t('form.moneyNone') }, ...centres]}
                                value={form.centre_id ?? NONE}
                                onChange={(value) =>
                                    set({ centre_id: value === NONE ? null : value })
                                }
                                placeholder={t('form.moneyNone')}
                                searchPlaceholder={t('search')}
                                emptyText={t('form.moneyNone')}
                            />
                            <p className="text-caption text-neutral-500">{t('form.moneyHint')}</p>
                        </>
                    )}
                </div>
            </div>
        </MyDialog>
    );
}
