/**
 * The small dialogs behind the fee control lists: approve or reject a request (with an
 * optional or required note), and record how an approved refund was paid out.
 */
import { useMemo } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import SelectField from '@/components/design-system/select-field';
import {
    Form,
    FormControl,
    FormDescription,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Textarea } from '@/components/ui/textarea';
import { FEE_CONTROLS_NS, modeText } from '@/components/fee-controls/parts';
import { useOfflinePaymentModes } from '@/services/offline-payment-modes';
import { todayIso } from '@/services/fee-controls';

/** Offered when the institute has not set up its own payment modes. */
const FALLBACK_MODES = ['CASH', 'UPI', 'BANK_TRANSFER', 'CHEQUE', 'CARD'];

interface NoteDialogProps {
    open: boolean;
    heading: string;
    body: string;
    noteLabel: string;
    /** A note must be given (reopening a day); otherwise it is optional. */
    noteRequired?: boolean;
    confirmLabel: string;
    onClose: () => void;
    /** Resolves when the action is done; the dialog stays open if it throws. */
    onConfirm: (note: string) => Promise<void>;
}

/** Confirms a decision and takes a note with it. */
export function NoteDialog(props: NoteDialogProps) {
    return (
        <MyDialog
            open={props.open}
            onOpenChange={(next) => {
                if (!next) props.onClose();
            }}
            heading={props.heading}
            dialogWidth="max-w-lg"
        >
            {props.open && <NoteForm {...props} />}
        </MyDialog>
    );
}

function NoteForm({
    body,
    noteLabel,
    noteRequired = false,
    confirmLabel,
    onClose,
    onConfirm,
}: NoteDialogProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const schema = useMemo(
        () =>
            z.object({
                note: noteRequired
                    ? z
                          .string()
                          .trim()
                          .min(1, t('dialogs.noteRequired'))
                          .max(1000, t('dialogs.noteTooLong'))
                    : z.string().max(1000, t('dialogs.noteTooLong')),
            }),
        [t, noteRequired]
    );
    const form = useForm<{ note: string }>({
        resolver: zodResolver(schema),
        defaultValues: { note: '' },
    });

    const submit = form.handleSubmit(async ({ note }) => {
        try {
            await onConfirm(note.trim());
            onClose();
        } catch {
            // The caller has already said why; the dialog stays open for another try.
        }
    });

    return (
        <Form {...form}>
            <form onSubmit={submit} className="flex flex-col gap-4" noValidate>
                <p className="text-body text-neutral-600">{body}</p>
                <FormField
                    control={form.control}
                    name="note"
                    render={({ field }) => (
                        <FormItem>
                            <FormLabel>{noteLabel}</FormLabel>
                            <FormControl>
                                <Textarea {...field} rows={3} />
                            </FormControl>
                            <FormMessage />
                        </FormItem>
                    )}
                />
                <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
                    <MyButton type="button" buttonType="secondary" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        disable={form.formState.isSubmitting}
                    >
                        {confirmLabel}
                    </MyButton>
                </div>
            </form>
        </Form>
    );
}

export interface RefundPayout {
    refundMode: string;
    refundReference: string;
    refundDate: string;
}

interface CompleteRefundDialogProps {
    open: boolean;
    instituteId: string;
    amountLabel: string;
    onClose: () => void;
    onConfirm: (payout: RefundPayout) => Promise<void>;
}

/** How an approved refund went back: mode, reference, date. This is what reopens the bills. */
export function CompleteRefundDialog(props: CompleteRefundDialogProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    return (
        <MyDialog
            open={props.open}
            onOpenChange={(next) => {
                if (!next) props.onClose();
            }}
            heading={t('complete.title', { amount: props.amountLabel })}
            dialogWidth="max-w-lg"
        >
            {props.open && <CompleteRefundForm {...props} />}
        </MyDialog>
    );
}

function CompleteRefundForm({ instituteId, onClose, onConfirm }: CompleteRefundDialogProps) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { data: modes } = useOfflinePaymentModes(instituteId);

    const options = useMemo(() => {
        const own = (modes?.modes ?? [])
            .filter((mode) => mode.active)
            .map((mode) => ({
                value: (mode.code || mode.label || '').trim(),
                label: (mode.label || mode.code || '').trim(),
            }))
            .filter((mode) => mode.value);
        const list = own.length
            ? own
            : FALLBACK_MODES.map((code) => ({ value: code, label: modeText(code, code) }));
        return list.map((mode) => ({ _id: mode.value, value: mode.value, label: mode.label }));
    }, [modes]);

    const today = todayIso();
    const schema = useMemo(
        () =>
            z.object({
                refundMode: z.string().min(1, t('complete.errors.mode')),
                refundReference: z.string().max(200, t('complete.errors.referenceTooLong')),
                refundDate: z.string().min(1, t('complete.errors.date')),
            }),
        [t]
    );
    const form = useForm<RefundPayout>({
        resolver: zodResolver(schema),
        defaultValues: { refundMode: '', refundReference: '', refundDate: today },
    });

    const submit = form.handleSubmit(async (values) => {
        try {
            await onConfirm(values);
            onClose();
        } catch {
            // The caller has already said why; the dialog stays open for another try.
        }
    });

    return (
        <Form {...form}>
            <form onSubmit={submit} className="flex flex-col gap-4" noValidate>
                <p className="text-body text-neutral-600">{t('complete.body')}</p>
                <SelectField
                    control={form.control}
                    name="refundMode"
                    label={t('complete.mode')}
                    labelStyle="w-full"
                    className="w-full sm:w-full"
                    options={options}
                    required
                />
                <FormField
                    control={form.control}
                    name="refundReference"
                    render={({ field: { value, onChange, ...field } }) => (
                        <FormItem>
                            <FormLabel>{t('complete.reference')}</FormLabel>
                            <FormControl>
                                <MyInput
                                    {...field}
                                    inputType="text"
                                    input={value}
                                    onChangeFunction={onChange}
                                />
                            </FormControl>
                            <FormDescription>{t('complete.referenceHelp')}</FormDescription>
                            <FormMessage />
                        </FormItem>
                    )}
                />
                <FormField
                    control={form.control}
                    name="refundDate"
                    render={({ field: { value, onChange, ...field } }) => (
                        <FormItem>
                            <FormLabel>{t('complete.date')}</FormLabel>
                            <FormControl>
                                <MyInput
                                    {...field}
                                    inputType="date"
                                    input={value}
                                    onChangeFunction={onChange}
                                    required
                                />
                            </FormControl>
                            <FormDescription>{t('complete.dateHelp')}</FormDescription>
                            <FormMessage />
                        </FormItem>
                    )}
                />
                <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
                    <MyButton type="button" buttonType="secondary" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        disable={form.formState.isSubmitting}
                    >
                        {form.formState.isSubmitting
                            ? t('complete.submitting')
                            : t('complete.submit')}
                    </MyButton>
                </div>
            </form>
        </Form>
    );
}
