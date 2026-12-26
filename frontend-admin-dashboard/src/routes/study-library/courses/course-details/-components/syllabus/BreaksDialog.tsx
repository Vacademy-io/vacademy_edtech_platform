import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { toast } from 'sonner';
import { Trash } from '@phosphor-icons/react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Form, FormControl, FormField, FormItem, FormMessage } from '@/components/ui/form';
import {
    addBatchBreak,
    deleteBatchBreak,
    syllabusError,
    syllabusKeys,
    type BatchBreak,
} from '@/services/syllabus-tracking';
import { fmtRange } from './format';

const schema = z
    .object({
        from_date: z.string().min(1, 'Choose the first day of the break'),
        to_date: z.string().min(1, 'Choose the last day of the break'),
        reason: z.string().max(255, 'Keep the reason under 255 characters'),
    })
    .refine((v) => v.to_date >= v.from_date, {
        path: ['to_date'],
        message: 'The break ends before it starts',
    });

type Values = z.infer<typeof schema>;

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageSessionId: string;
    breaks: BatchBreak[];
}

/** This batch's own breaks (exam weeks, a teacher's leave). Institute holidays come from the classes calendar. */
export function BreaksDialog({ open, onOpenChange, packageSessionId, breaks }: Props) {
    const queryClient = useQueryClient();
    const form = useForm<Values>({
        resolver: zodResolver(schema),
        defaultValues: { from_date: '', to_date: '', reason: '' },
    });
    useEffect(() => {
        if (open) form.reset({ from_date: '', to_date: '', reason: '' });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open]);

    const onData = (data: Awaited<ReturnType<typeof addBatchBreak>>) =>
        queryClient.setQueryData(syllabusKeys.batch(packageSessionId), data);

    const add = useMutation({
        mutationFn: (v: Values) => addBatchBreak({ package_session_id: packageSessionId, ...v }),
        onSuccess: (data) => {
            onData(data);
            form.reset({ from_date: '', to_date: '', reason: '' });
            toast.success('Break added. Later units have moved.');
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not add the break')),
    });
    const remove = useMutation({
        mutationFn: (id: string) => deleteBatchBreak(packageSessionId, id),
        onSuccess: (data) => {
            onData(data);
            toast.success('Break removed');
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not remove the break')),
    });

    return (
        <MyDialog heading="Batch breaks" open={open} onOpenChange={onOpenChange} dialogWidth="max-w-lg">
            <div className="space-y-6">
                <div className="space-y-2">
                    <p className="text-body text-neutral-600">
                        A week with no class left after holidays and breaks is skipped, and later
                        units move. Institute holidays are added in the classes calendar.
                    </p>
                    {breaks.length === 0 ? (
                        <p className="rounded-md border border-dashed border-neutral-300 p-3 text-body text-neutral-500">
                            No breaks for this batch.
                        </p>
                    ) : (
                        <ul className="divide-y divide-neutral-200 rounded-md border border-neutral-200">
                            {breaks.map((b) => (
                                <li key={b.id} className="flex items-center justify-between gap-3 p-3">
                                    <div>
                                        <div className="text-subtitle font-semibold text-neutral-800">
                                            {fmtRange(b.from_date, b.to_date)}
                                        </div>
                                        {b.reason && (
                                            <div className="text-caption text-neutral-500">{b.reason}</div>
                                        )}
                                    </div>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        disable={remove.isPending}
                                        onClick={() => remove.mutate(b.id)}
                                        aria-label="Remove break"
                                    >
                                        <Trash className="size-4 text-danger-600" />
                                    </MyButton>
                                </li>
                            ))}
                        </ul>
                    )}
                </div>
                <Form {...form}>
                    <form
                        className="space-y-3 rounded-md bg-neutral-50 p-4"
                        onSubmit={form.handleSubmit((v) => add.mutate(v))}
                    >
                        <div className="text-subtitle font-semibold text-neutral-800">Add a break</div>
                        <div className="grid gap-3 sm:grid-cols-2">
                            <FormField
                                control={form.control}
                                name="from_date"
                                render={({ field }) => (
                                    <FormItem>
                                        <FormControl>
                                            <MyInput
                                                inputType="date"
                                                label="From"
                                                required
                                                input={field.value}
                                                onChangeFunction={(e) => field.onChange(e.target.value)}
                                            />
                                        </FormControl>
                                        <FormMessage />
                                    </FormItem>
                                )}
                            />
                            <FormField
                                control={form.control}
                                name="to_date"
                                render={({ field }) => (
                                    <FormItem>
                                        <FormControl>
                                            <MyInput
                                                inputType="date"
                                                label="To"
                                                required
                                                input={field.value}
                                                onChangeFunction={(e) => field.onChange(e.target.value)}
                                            />
                                        </FormControl>
                                        <FormMessage />
                                    </FormItem>
                                )}
                            />
                        </div>
                        <FormField
                            control={form.control}
                            name="reason"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            label="Reason (optional)"
                                            inputPlaceholder="Exams, teacher on leave…"
                                            input={field.value}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <div className="flex justify-end">
                            <MyButton
                                buttonType="primary"
                                scale="small"
                                disable={add.isPending}
                                onClick={form.handleSubmit((v) => add.mutate(v))}
                            >
                                {add.isPending ? 'Adding…' : 'Add break'}
                            </MyButton>
                        </div>
                    </form>
                </Form>
            </div>
        </MyDialog>
    );
}
