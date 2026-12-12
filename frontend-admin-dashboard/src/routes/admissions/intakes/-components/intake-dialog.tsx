/** Create or edit an intake. Also opens pre-filled for next year from an existing one. */
import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import {
    createIntake,
    intakesKey,
    programmeName,
    updateIntake,
    type Intake,
    type SaveIntake,
} from '@/components/shared/intakes/intakes';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import {
    audienceListTerm,
    toOptions,
    type FlowRuleOptions,
} from '@/routes/audience-manager/onboarding/-services/flow-rules';
import {
    fetchOnboardingFlows,
    onboardingFlowsKey,
} from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

const NONE = '__none__';

export const EMPTY_INTAKE: SaveIntake = {
    name: '',
    session_id: null,
    sub_org_id: null,
    opens_on: null,
    closes_on: null,
    programmes: [],
    applications: { flow_id: null, max_choices: 3, fill_online: false },
};

const keyOf = (p: { package_id: string; level_id: string }) => `${p.package_id}|${p.level_id}`;

export function IntakeDialog({
    instituteId,
    intakeId,
    start,
    startNames,
    options,
    open,
    onOpenChange,
}: {
    instituteId: string;
    /** Null = a new intake. */
    intakeId: string | null;
    start: SaveIntake;
    /** Names of courses already chosen, in case their batches are gone from the institute's lists. */
    startNames: Intake['programmes'];
    options: FlowRuleOptions['lists'];
    open: boolean;
    onOpenChange: (open: boolean) => void;
}) {
    const { t } = useTranslation('intakes');
    const terms = instituteTerms();
    const sessionTerm = audienceListTerm('session_ids') ?? '';
    const queryClient = useQueryClient();
    const batches = useInstituteDetailsStore((s) => s.instituteDetails?.batches_for_sessions);
    const [form, setForm] = useState<SaveIntake>(start);

    useEffect(() => {
        if (open) setForm(start);
    }, [open, start]);

    const programmeOptions = useMemo(
        () =>
            toOptions([
                ...(batches ?? []).map((b) => ({
                    value: `${b.package_dto.id}|${b.level.id}`,
                    label: programmeName({ ...b.package_dto, level_name: b.level.level_name }),
                })),
                ...startNames.map((p) => ({ value: keyOf(p), label: programmeName(p) })),
            ]),
        [batches, startNames]
    );
    const set = (patch: Partial<SaveIntake>) => setForm((f) => ({ ...f, ...patch }));

    const setProgrammes = (keys: string[]) => {
        const kept = new Map(form.programmes.map((p) => [keyOf(p), p]));
        // Listed the way people read them (Class 5, 6, 7), not in the order they were ticked.
        const ordered = programmeOptions.map((o) => o.value).filter((v) => keys.includes(v));
        set({
            programmes: ordered.map((key) => {
                const [package_id = '', level_id = ''] = key.split('|');
                return kept.get(key) ?? { package_id, level_id, seats: null };
            }),
        });
    };

    const pickSession = (id: string) => {
        const session_id = id === NONE ? null : id;
        const inSession = (batches ?? []).filter((b) => b.session.id === session_id);
        const keys = new Set(inSession.map((b) => `${b.package_dto.id}|${b.level.id}`));
        setForm((f) => ({
            ...f,
            session_id,
            name: f.name || inSession[0]?.session.session_name || '',
            // A fresh intake starts with everything that session runs; the admin unticks what is not open.
            programmes:
                f.programmes.length > 0
                    ? f.programmes
                    : programmeOptions
                          .filter((o) => keys.has(o.value))
                          .map((o) => {
                              const [package_id = '', level_id = ''] = o.value.split('|');
                              return { package_id, level_id, seats: null };
                          }),
        }));
    };

    const { mutate: save, isPending } = useMutation({
        mutationFn: () =>
            intakeId ? updateIntake(intakeId, form) : createIntake(instituteId, form),
        onSuccess: () => {
            toast.success(t('form.saved'));
            void queryClient.invalidateQueries({ queryKey: intakesKey(instituteId) });
            void queryClient.invalidateQueries({ queryKey: ['admission-applications'] });
            onOpenChange(false);
        },
        onError: (error) =>
            toast.error(
                (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex ??
                    t('form.saveError')
            ),
    });

    const applications = form.applications ?? EMPTY_INTAKE.applications!;
    const setApplications = (patch: Partial<typeof applications>) =>
        set({ applications: { ...applications, ...patch } });
    const flows = useQuery({
        queryKey: onboardingFlowsKey(instituteId, 'ACTIVE'),
        queryFn: () => fetchOnboardingFlows(instituteId, 'ACTIVE'),
        enabled: open && !!instituteId,
        staleTime: 60 * 1000,
        retry: false,
    });

    const datesWrong = !!form.opens_on && !!form.closes_on && form.closes_on < form.opens_on;

    return (
        <MyDialog
            heading={intakeId ? t('form.edit') : t('form.new')}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="w-full max-w-2xl"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                    >
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={isPending || !form.name.trim() || datesWrong}
                        onClick={() => save()}
                    >
                        {t('save')}
                    </MyButton>
                </div>
            }
        >
            <div className="grid gap-5 p-6 sm:grid-cols-2">
                <div className="flex flex-col gap-2">
                    <Label className="text-body font-medium text-neutral-700">{sessionTerm}</Label>
                    <SearchableSelect
                        options={[
                            {
                                value: NONE,
                                label: t('form.noSession', { session: sessionTerm.toLowerCase() }),
                            },
                            ...options.session_ids,
                        ]}
                        value={form.session_id ?? NONE}
                        onChange={pickSession}
                        modal
                    />
                </div>
                <div className="flex flex-col gap-2">
                    <Label htmlFor="intake-name" className="text-body font-medium text-neutral-700">
                        {t('form.name')}
                    </Label>
                    <Input
                        id="intake-name"
                        value={form.name}
                        onChange={(e) => set({ name: e.target.value })}
                        placeholder={t('form.namePlaceholder')}
                        maxLength={120}
                    />
                </div>
                <div className="flex flex-col gap-2">
                    <Label
                        htmlFor="intake-opens"
                        className="text-body font-medium text-neutral-700"
                    >
                        {t('form.opens')}
                    </Label>
                    <Input
                        id="intake-opens"
                        type="date"
                        value={form.opens_on ?? ''}
                        onChange={(e) => set({ opens_on: e.target.value || null })}
                    />
                </div>
                <div className="flex flex-col gap-2">
                    <Label
                        htmlFor="intake-closes"
                        className="text-body font-medium text-neutral-700"
                    >
                        {t('form.closes')}
                    </Label>
                    <Input
                        id="intake-closes"
                        type="date"
                        value={form.closes_on ?? ''}
                        onChange={(e) => set({ closes_on: e.target.value || null })}
                    />
                    {datesWrong && (
                        <p className="text-caption text-danger-600">{t('form.datesWrong')}</p>
                    )}
                </div>
                {options.sub_org_ids.length > 0 && (
                    <div className="flex flex-col gap-2 sm:col-span-2">
                        <Label className="text-body font-medium text-neutral-700">
                            {audienceListTerm('sub_org_ids')}
                        </Label>
                        <SearchableSelect
                            options={[
                                { value: NONE, label: t('form.everywhere') },
                                ...options.sub_org_ids,
                            ]}
                            value={form.sub_org_id ?? NONE}
                            onChange={(id) => set({ sub_org_id: id === NONE ? null : id })}
                            modal
                        />
                    </div>
                )}
                <div className="flex flex-col gap-2 sm:col-span-2">
                    <Label className="text-body font-medium text-neutral-700">
                        {t('form.programmes', { courses: terms.courses })}
                    </Label>
                    <MultiSelectFilter
                        label={t('choice.pick', { courses: terms.courses.toLowerCase() })}
                        options={programmeOptions}
                        selected={form.programmes.map(keyOf)}
                        onChange={setProgrammes}
                        widthClass="w-full"
                    />
                    {form.programmes.length > 0 && (
                        <div className="flex flex-col divide-y divide-neutral-100 rounded-md border border-neutral-200">
                            {form.programmes.map((p, i) => {
                                const name =
                                    programmeOptions.find((o) => o.value === keyOf(p))?.label ?? '';
                                return (
                                    <div
                                        key={keyOf(p)}
                                        className="flex items-center gap-3 px-3 py-2"
                                    >
                                        <span className="min-w-0 flex-1 truncate text-body text-neutral-800">
                                            {name}
                                        </span>
                                        <Input
                                            type="number"
                                            min={0}
                                            value={p.seats ?? ''}
                                            onChange={(e) =>
                                                set({
                                                    programmes: form.programmes.map((x, n) =>
                                                        n === i
                                                            ? {
                                                                  ...x,
                                                                  seats:
                                                                      e.target.value === ''
                                                                          ? null
                                                                          : Math.max(
                                                                                0,
                                                                                Math.floor(
                                                                                    Number(
                                                                                        e.target
                                                                                            .value
                                                                                    )
                                                                                )
                                                                            ),
                                                              }
                                                            : x
                                                    ),
                                                })
                                            }
                                            placeholder={t('form.seats')}
                                            aria-label={t('form.seatsFor', { name })}
                                            className="w-24"
                                        />
                                        <button
                                            type="button"
                                            aria-label={t('choice.remove', { name })}
                                            onClick={() =>
                                                set({
                                                    programmes: form.programmes.filter(
                                                        (_, n) => n !== i
                                                    ),
                                                })
                                            }
                                            className="text-neutral-400 hover:text-neutral-700"
                                        >
                                            <X size={16} />
                                        </button>
                                    </div>
                                );
                            })}
                        </div>
                    )}
                </div>
                {((flows.data?.length ?? 0) > 0 || applications.flow_id) && (
                    <div className="flex flex-col gap-4 rounded-lg border border-neutral-200 p-4 sm:col-span-2">
                        <div className="flex flex-col gap-2">
                            <Label className="text-body font-medium text-neutral-700">
                                {t('applications.flow')}
                            </Label>
                            <SearchableSelect
                                options={[
                                    { value: NONE, label: t('applications.off') },
                                    ...(flows.data ?? []).map((f) => ({
                                        value: f.id,
                                        label: f.name,
                                    })),
                                ]}
                                value={applications.flow_id ?? NONE}
                                onChange={(id) =>
                                    setApplications({ flow_id: id === NONE ? null : id })
                                }
                                modal
                            />
                            <p className="text-caption text-neutral-500">
                                {t('applications.flowHint')}
                            </p>
                        </div>
                        {applications.flow_id && (
                            <>
                                <div className="flex items-center justify-between gap-4">
                                    <Label htmlFor="intake-max" className="text-body">
                                        {t('applications.max', {
                                            courses: terms.courses.toLowerCase(),
                                        })}
                                    </Label>
                                    <Input
                                        id="intake-max"
                                        type="number"
                                        min={1}
                                        max={10}
                                        value={applications.max_choices ?? ''}
                                        onChange={(e) =>
                                            setApplications({
                                                max_choices:
                                                    e.target.value === ''
                                                        ? null
                                                        : Math.min(
                                                              10,
                                                              Math.max(
                                                                  1,
                                                                  Math.floor(Number(e.target.value))
                                                              )
                                                          ),
                                            })
                                        }
                                        className="w-24"
                                    />
                                </div>
                                <div className="flex items-center justify-between gap-4">
                                    <div className="min-w-0">
                                        <Label
                                            htmlFor="intake-online"
                                            className="cursor-pointer text-body"
                                        >
                                            {t('applications.online')}
                                        </Label>
                                        <p className="text-caption text-neutral-500">
                                            {t('applications.onlineHint')}
                                        </p>
                                    </div>
                                    <Switch
                                        id="intake-online"
                                        checked={applications.fill_online}
                                        onCheckedChange={(fill_online) =>
                                            setApplications({ fill_online })
                                        }
                                    />
                                </div>
                            </>
                        )}
                    </div>
                )}
            </div>
        </MyDialog>
    );
}
