import { useState } from 'react';
import { Trash } from '@phosphor-icons/react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { formatRelative } from '@/lib/formatters';
import {
    addSuppression,
    apiErrorMessage,
    deleteSuppression,
    listSuppressions,
    type Suppression,
    type SuppressionKind,
    type SuppressionReason,
} from '../-services/lead-agent-api';

const KINDS: { value: SuppressionKind; label: string; placeholder: string }[] = [
    { value: 'DOMAIN', label: 'Website', placeholder: 'e.g. example.com' },
    { value: 'PHONE', label: 'Phone', placeholder: 'e.g. 98765 43210' },
    { value: 'EMAIL', label: 'Email', placeholder: 'e.g. owner@example.com' },
];

const REASON_LABEL: Record<SuppressionReason, string> = {
    OPTED_OUT: 'Opted out',
    CUSTOMER: 'Already a customer',
    COMPETITOR: 'Competitor',
    NOT_INTERESTED: 'Not interested',
    MANUAL: 'Added by hand',
};

const QUERY_KEY = ['leadAgentSuppressions'];

/**
 * The institute's do-not-contact list: no Lead Agent finds, researches or delivers an organisation whose
 * website, phone or email is on it. Leads that opt out in the CRM are added on their own (reason Opted
 * out); anyone can be added or removed here.
 */
export function DoNotContactTab() {
    const qc = useQueryClient();
    const list = useQuery({ queryKey: QUERY_KEY, queryFn: listSuppressions });
    const [kind, setKind] = useState<SuppressionKind>('DOMAIN');
    const [value, setValue] = useState('');
    const [note, setNote] = useState('');

    const add = useMutation({
        mutationFn: () =>
            addSuppression({ kind, value: value.trim(), note: note.trim() || undefined }),
        onSuccess: () => {
            toast.success('Added to the do-not-contact list');
            setValue('');
            setNote('');
            void qc.invalidateQueries({ queryKey: QUERY_KEY });
        },
        onError: (e) => toast.error(apiErrorMessage(e, 'Could not add it')),
    });
    const remove = useMutation({
        mutationFn: (id: string) => deleteSuppression(id),
        onSuccess: () => {
            toast.success('Removed from the do-not-contact list');
            void qc.invalidateQueries({ queryKey: QUERY_KEY });
        },
        onError: (e) => toast.error(apiErrorMessage(e, 'Could not remove it')),
    });

    const rows: Suppression[] = list.data ?? [];
    const picked = KINDS.find((k) => k.value === kind) ?? KINDS[0]!;

    return (
        <div className="flex flex-col gap-4">
            <p className="text-caption text-neutral-600">
                No agent of this institute finds, researches or delivers an organisation on this list.
                Leads that opt out in the CRM are added here on their own.
            </p>

            <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-card p-4">
                <Label className="text-subtitle font-semibold text-neutral-800">Add to the list</Label>
                <RadioGroup
                    value={kind}
                    onValueChange={(v) => setKind(v as SuppressionKind)}
                    className="flex flex-wrap gap-4"
                >
                    {KINDS.map((k) => (
                        <label key={k.value} className="flex items-center gap-2 text-body">
                            <RadioGroupItem value={k.value} aria-label={k.label} />
                            {k.label}
                        </label>
                    ))}
                </RadioGroup>
                <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
                    <div className="min-w-0 flex-1">
                        <MyInput
                            label={picked.label}
                            input={value}
                            onChangeFunction={(e) => setValue(e.target.value.slice(0, 320))}
                            inputPlaceholder={picked.placeholder}
                            className="sm:w-full"
                        />
                    </div>
                    <div className="min-w-0 flex-1">
                        <MyInput
                            label="Note (optional)"
                            input={note}
                            onChangeFunction={(e) => setNote(e.target.value.slice(0, 300))}
                            inputPlaceholder="Why, for whoever reads this later"
                            className="sm:w-full"
                        />
                    </div>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        disable={add.isPending || !value.trim()}
                        onClick={() => add.mutate()}
                    >
                        {add.isPending ? 'Adding…' : 'Add'}
                    </MyButton>
                </div>
            </div>

            {list.isLoading ? (
                <Skeleton className="h-24 w-full" />
            ) : list.isError ? (
                <p className="text-caption text-danger-600">
                    {apiErrorMessage(list.error, 'Could not load the list')}
                </p>
            ) : rows.length === 0 ? (
                <p className="text-caption text-neutral-500">Nobody is on the list yet.</p>
            ) : (
                <div className="overflow-x-auto rounded-lg border border-neutral-200">
                    <table className="w-full text-left text-body">
                        <thead className="bg-neutral-50 text-caption text-neutral-600">
                            <tr>
                                <th className="px-3 py-2 font-medium">Contact</th>
                                <th className="px-3 py-2 font-medium">Why</th>
                                <th className="px-3 py-2 font-medium">Added</th>
                                <th className="px-3 py-2" />
                            </tr>
                        </thead>
                        <tbody>
                            {rows.map((r) => (
                                <tr key={r.id} className="border-t border-neutral-100">
                                    <td className="px-3 py-2">
                                        <span className="text-caption text-neutral-500">
                                            {KINDS.find((k) => k.value === r.kind)?.label ?? r.kind}
                                        </span>
                                        <div className="break-all text-neutral-800">{r.value}</div>
                                    </td>
                                    <td className="px-3 py-2 text-neutral-700">
                                        {REASON_LABEL[r.reason] ?? r.reason}
                                        {r.note ? (
                                            <div className="text-caption text-neutral-500">{r.note}</div>
                                        ) : null}
                                    </td>
                                    <td className="px-3 py-2 text-caption text-neutral-500">
                                        {r.created_at ? formatRelative(r.created_at) : ''}
                                    </td>
                                    <td className="px-3 py-2 text-right">
                                        <MyButton
                                            type="button"
                                            buttonType="text"
                                            disable={remove.isPending}
                                            onClick={() => remove.mutate(r.id)}
                                            aria-label={`Remove ${r.value}`}
                                        >
                                            <Trash className="size-4" />
                                        </MyButton>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
        </div>
    );
}
