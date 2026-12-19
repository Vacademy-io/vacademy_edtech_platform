import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { toast } from 'sonner';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Form, FormControl, FormField, FormItem, FormMessage } from '@/components/ui/form';
import { setBatchPlan, syllabusError, syllabusKeys, type Pacing } from '@/services/syllabus-tracking';

const schema = z
    .object({
        start_date: z.string().min(1, 'Choose the date the batch starts this syllabus'),
        end_date: z.string(),
        week_offset: z
            .string()
            .regex(/^\d{0,4}$/, 'Enter a whole number of 0 or more'),
    })
    .refine((v) => !v.end_date || v.end_date >= v.start_date, {
        path: ['end_date'],
        message: 'The end date is before the start date',
    });

type Values = z.infer<typeof schema>;

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageSessionId: string;
    pacing: Pacing;
    initial?: { start_date: string; end_date: string | null; week_offset: number } | null;
}

/** Start date, optional end date and (for week pacing) the week number the batch continues from. */
export function PlanDatesDialog({ open, onOpenChange, packageSessionId, pacing, initial }: Props) {
    const queryClient = useQueryClient();
    const form = useForm<Values>({
        resolver: zodResolver(schema),
        defaultValues: { start_date: '', end_date: '', week_offset: '0' },
    });

    useEffect(() => {
        if (open) {
            form.reset({
                start_date: initial?.start_date ?? '',
                end_date: initial?.end_date ?? '',
                week_offset: String(initial?.week_offset ?? 0),
            });
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open]);

    const save = useMutation({
        mutationFn: (v: Values) =>
            setBatchPlan({
                package_session_id: packageSessionId,
                start_date: v.start_date,
                end_date: v.end_date || null,
                week_offset: Number(v.week_offset || 0),
            }),
        onSuccess: (data) => {
            queryClient.setQueryData(syllabusKeys.batch(packageSessionId), data);
            toast.success(initial ? 'Dates saved. The plan has moved to match.' : 'Plan started');
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save the dates')),
    });

    return (
        <MyDialog
            heading={initial ? 'Change plan dates' : 'Start the plan'}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-md"
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" type="button" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        disable={save.isPending}
                        onClick={form.handleSubmit((v) => save.mutate(v))}
                    >
                        {save.isPending ? 'Saving…' : 'Save'}
                    </MyButton>
                </div>
            }
        >
            <Form {...form}>
                <form className="space-y-4" onSubmit={form.handleSubmit((v) => save.mutate(v))}>
                    <p className="text-body text-neutral-600">
                        Every unit gets its dates from the start date. Holidays and this batch&apos;s
                        breaks move everything after them.
                    </p>
                    <FormField
                        control={form.control}
                        name="start_date"
                        render={({ field }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        inputType="date"
                                        label="Start date"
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
                        name="end_date"
                        render={({ field }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        inputType="date"
                                        label="End date (optional)"
                                        input={field.value}
                                        onChangeFunction={(e) => field.onChange(e.target.value)}
                                    />
                                </FormControl>
                                <p className="text-caption text-neutral-500">
                                    The plan warns you if it runs past this date.
                                </p>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                    {pacing === 'WEEKS' && (
                        <FormField
                            control={form.control}
                            name="week_offset"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            inputType="number"
                                            label="Weeks done before this level"
                                            input={field.value}
                                            onChangeFunction={(e) => field.onChange(e.target.value)}
                                        />
                                    </FormControl>
                                    <p className="text-caption text-neutral-500">
                                        Week numbers continue from here. For example 48 shows this
                                        level as weeks 49 onwards.
                                    </p>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                    )}
                </form>
            </Form>
        </MyDialog>
    );
}
