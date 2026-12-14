import { useEffect } from 'react';
import { toast } from 'sonner';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { buildFromChapters, syllabusError, syllabusKeys } from '@/services/syllabus-tracking';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageSessionId: string;
}

/** Dry run first: shows what the course's chapters would become, then builds it on confirm. */
export function FromChaptersDialog({ open, onOpenChange, packageSessionId }: Props) {
    const queryClient = useQueryClient();
    const preview = useMutation({ mutationFn: () => buildFromChapters(packageSessionId, true) });
    const build = useMutation({
        mutationFn: () => buildFromChapters(packageSessionId, false),
        onSuccess: (r) => {
            if (r.errors.length) {
                toast.error(r.errors[0]?.message ?? 'Could not build the syllabus');
                return;
            }
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            toast.success('Syllabus built from the chapters. Edit it to set lengths.');
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not build the syllabus')),
    });

    useEffect(() => {
        if (open) preview.mutate();
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open]);

    const result = preview.data;
    const level = result?.levels[0];
    const errors = result?.errors ?? [];

    return (
        <MyDialog
            heading="Build the syllabus from chapters"
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-md"
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        disable={!level || errors.length > 0 || build.isPending}
                        onClick={() => build.mutate()}
                    >
                        {build.isPending ? 'Building…' : 'Build'}
                    </MyButton>
                </div>
            }
        >
            <div className="space-y-3 text-body text-neutral-700">
                {preview.isPending && <p className="text-neutral-500">Reading the chapters…</p>}
                {preview.isError && (
                    <p className="text-danger-600">{syllabusError(preview.error, 'Could not read the chapters')}</p>
                )}
                {errors.length > 0 && <p className="text-danger-600">{errors[0]?.message}</p>}
                {level && errors.length === 0 && (
                    <>
                        <p>
                            Each chapter becomes a unit of one class, and each of its slides a portion:{' '}
                            <span className="font-semibold">
                                {level.lowest_units} units, {level.portions} portions
                            </span>{' '}
                            for {level.level_name}.
                        </p>
                        <p className="text-neutral-500">
                            The course chapters are not changed. You can edit lengths and wording afterwards.
                        </p>
                    </>
                )}
            </div>
        </MyDialog>
    );
}
