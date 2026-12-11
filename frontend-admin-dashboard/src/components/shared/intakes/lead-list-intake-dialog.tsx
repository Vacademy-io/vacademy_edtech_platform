/** Which intake a lead list collects for, and whether its form asks which course. */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    fetchLeadListIntake,
    intakesKey,
    leadListIntakeKey,
    programmeName,
    saveLeadListIntake,
    useIntakes,
    type LeadListIntake,
} from './intakes';

const NONE = '__none__';
const CHOICE_COUNTS = ['1', '2', '3', '4', '5'];

export function LeadListIntakeDialog({
    instituteId,
    audienceId: fixedAudienceId,
    audienceOptions,
    startIntakeId,
    open,
    onOpenChange,
}: {
    instituteId: string;
    /** The list being set up; leave out to let the admin pick one from audienceOptions. */
    audienceId?: string;
    audienceOptions?: Array<{ value: string; label: string }>;
    /** Preselected when the list has no intake yet. */
    startIntakeId?: string;
    open: boolean;
    onOpenChange: (open: boolean) => void;
}) {
    const { t } = useTranslation('intakes');
    const terms = instituteTerms();
    const queryClient = useQueryClient();
    const { intakes, active } = useIntakes(instituteId);
    const [pickedList, setPickedList] = useState('');
    const audienceId = fixedAudienceId || pickedList;
    const [form, setForm] = useState<LeadListIntake | null>(null);

    const saved = useQuery({
        queryKey: leadListIntakeKey(audienceId),
        queryFn: () => fetchLeadListIntake(audienceId),
        enabled: open && !!audienceId,
    });

    useEffect(() => {
        if (!open) {
            setPickedList('');
            setForm(null);
        } else if (saved.data) {
            setForm({
                ...saved.data,
                // Opened from an intake: that intake is what the admin came to connect.
                ...(startIntakeId && saved.data.intake_id !== startIntakeId
                    ? { intake_id: startIntakeId, programme_ids: [] }
                    : {}),
                apply_to_existing: false,
            });
        }
    }, [open, saved.data, startIntakeId]);

    const { mutate: save, isPending } = useMutation({
        mutationFn: (body: LeadListIntake) => saveLeadListIntake(audienceId, body),
        onSuccess: () => {
            toast.success(t('list.saved'));
            void queryClient.invalidateQueries({ queryKey: leadListIntakeKey(audienceId) });
            void queryClient.invalidateQueries({ queryKey: intakesKey(instituteId) });
            void queryClient.invalidateQueries({ queryKey: ['campaignUsers'] });
            void queryClient.invalidateQueries({ queryKey: ['recent-leads'] });
            onOpenChange(false);
        },
        onError: () => toast.error(t('list.saveError')),
    });

    const intake = intakes.find((i) => i.id === form?.intake_id);
    const pickable = intakes.filter((i) => active.includes(i) || i.id === form?.intake_id);
    const set = (patch: Partial<LeadListIntake>) => setForm((f) => (f ? { ...f, ...patch } : f));
    const courses = terms.courses.toLowerCase();

    return (
        <MyDialog
            heading={t('list.title')}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="w-full max-w-lg"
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
                        disable={!form || isPending}
                        onClick={() => form && save(form)}
                    >
                        {t('save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-5 p-6">
                {!fixedAudienceId && (
                    <div className="flex flex-col gap-2">
                        <Label className="text-body font-medium text-neutral-700">
                            {t('list.leadList')}
                        </Label>
                        <SearchableSelect
                            options={audienceOptions ?? []}
                            value={pickedList}
                            onChange={(id) => {
                                setForm(null);
                                setPickedList(id);
                            }}
                            placeholder={t('list.pickList')}
                            modal
                        />
                    </div>
                )}
                {saved.isError && <p className="text-body text-danger-600">{t('loadError')}</p>}
                {form && (
                    <>
                        <div className="flex flex-col gap-2">
                            <Label className="text-body font-medium text-neutral-700">
                                {t('intake')}
                            </Label>
                            <SearchableSelect
                                options={[
                                    { value: NONE, label: t('list.noIntake') },
                                    ...pickable.map((i) => ({ value: i.id, label: i.name })),
                                ]}
                                value={form.intake_id || NONE}
                                onChange={(id) =>
                                    set({ intake_id: id === NONE ? null : id, programme_ids: [] })
                                }
                                modal
                            />
                        </div>
                        {intake && (
                            <>
                                <RadioGroup
                                    value={form.ask_visitor ? 'ask' : 'same'}
                                    onValueChange={(v) => set({ ask_visitor: v === 'ask' })}
                                    className="flex flex-col gap-3"
                                >
                                    {(['ask', 'same'] as const).map((mode) => (
                                        <label
                                            key={mode}
                                            htmlFor={`intake-mode-${mode}`}
                                            className="flex cursor-pointer items-start gap-3"
                                        >
                                            <RadioGroupItem
                                                id={`intake-mode-${mode}`}
                                                value={mode}
                                                className="mt-1"
                                            />
                                            <span className="flex flex-col">
                                                <span className="text-body font-medium text-neutral-800">
                                                    {t(`list.${mode}.title`, { courses })}
                                                </span>
                                                <span className="text-caption text-neutral-500">
                                                    {t(`list.${mode}.hint`, { courses })}
                                                </span>
                                            </span>
                                        </label>
                                    ))}
                                </RadioGroup>
                                <div className="flex flex-col gap-2">
                                    <Label className="text-body font-medium text-neutral-700">
                                        {t(form.ask_visitor ? 'list.offered' : 'list.given', {
                                            courses: terms.courses,
                                        })}
                                    </Label>
                                    <MultiSelectFilter
                                        label={t(form.ask_visitor ? 'list.all' : 'undecided', {
                                            courses,
                                        })}
                                        options={intake.programmes.map((p) => ({
                                            value: p.id,
                                            label: programmeName(p),
                                        }))}
                                        selected={form.programme_ids}
                                        onChange={(programme_ids) => set({ programme_ids })}
                                        showSelectedLabel
                                        widthClass="w-full"
                                    />
                                </div>
                                {form.ask_visitor && (
                                    <div className="flex flex-col gap-2">
                                        <Label className="text-body font-medium text-neutral-700">
                                            {t('list.howMany', { courses })}
                                        </Label>
                                        <SearchableSelect
                                            options={CHOICE_COUNTS.map((n) => ({
                                                value: n,
                                                label: n,
                                            }))}
                                            value={String(form.max_choices)}
                                            onChange={(n) => set({ max_choices: Number(n) })}
                                            modal
                                        />
                                    </div>
                                )}
                                <label
                                    htmlFor="intake-existing"
                                    className="flex cursor-pointer items-start gap-3 text-body text-neutral-700"
                                >
                                    <Checkbox
                                        id="intake-existing"
                                        checked={form.apply_to_existing}
                                        onCheckedChange={(c) =>
                                            set({ apply_to_existing: c === true })
                                        }
                                        className="mt-1"
                                    />
                                    {t('list.existing')}
                                </label>
                            </>
                        )}
                    </>
                )}
            </div>
        </MyDialog>
    );
}
