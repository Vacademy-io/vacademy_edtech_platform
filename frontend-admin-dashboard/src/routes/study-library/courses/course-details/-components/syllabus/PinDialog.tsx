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
import { pinUnit, syllabusError, syllabusKeys, type PlanUnit } from '@/services/syllabus-tracking';
import { fmtDate } from './format';

const schema = z.object({ date: z.string().min(1, 'Choose a date') });
type Values = z.infer<typeof schema>;

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageSessionId: string;
    unit: PlanUnit | null;
}

/** Fix the date a unit starts on (e.g. a trimester that must begin on 1 April); later units follow it. */
export function PinDialog({ open, onOpenChange, packageSessionId, unit }: Props) {
    const queryClient = useQueryClient();
    const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { date: '' } });

    useEffect(() => {
        if (open) form.reset({ date: unit?.pinned_start ?? unit?.start ?? '' });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open]);

    const save = useMutation({
        mutationFn: (date: string | null) =>
            pinUnit({ package_session_id: packageSessionId, unit_id: unit?.id ?? '', date }),
        onSuccess: (data, date) => {
            queryClient.setQueryData(syllabusKeys.batch(packageSessionId), data);
            toast.success(date ? 'Start date fixed' : 'The unit follows the plan again');
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save the date')),
    });

    return (
        <MyDialog
            heading={`When does ${unit?.title ?? 'this unit'} start?`}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-md"
            footerLeft={
                unit?.pinned_start ? (
                    <MyButton buttonType="text" scale="small" disable={save.isPending} onClick={() => save.mutate(null)}>
                        Remove fixed date
                    </MyButton>
                ) : undefined
            }
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        disable={save.isPending}
                        onClick={form.handleSubmit((v) => save.mutate(v.date))}
                    >
                        {save.isPending ? 'Saving…' : 'Save'}
                    </MyButton>
                </div>
            }
        >
            <Form {...form}>
                <form className="space-y-4" onSubmit={form.handleSubmit((v) => save.mutate(v.date))}>
                    <p className="text-body text-neutral-600">
                        The unit starts in the first {unit && unit.first !== null ? 'slot' : 'week or class'} on or
                        after this date, never earlier than the plan allows. Units after it move with it.
                        {unit?.start && !unit.pinned_start ? ` It now starts ${fmtDate(unit.start)}.` : ''}
                    </p>
                    <FormField
                        control={form.control}
                        name="date"
                        render={({ field }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        inputType="date"
                                        label="Starts on"
                                        required
                                        input={field.value}
                                        onChangeFunction={(e) => field.onChange(e.target.value)}
                                    />
                                </FormControl>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                </form>
            </Form>
        </MyDialog>
    );
}
