/**
 * MeetingOutcomeDialog — N2: after a demo, the person who held it says what happened in one step.
 *
 * One save moves the booking (held, no-show, cancelled or rescheduled), sets the lead's status,
 * books the next step as a dated follow-up and writes a MEETING entry on the lead's timeline.
 * Nothing is sent to the lead, except the new booking when it is moved. Until this is saved the host gets a reminder (see
 * DemoUpdateReminderJob) and the engagement engines leave the lead alone.
 */

import { useMemo, useState } from 'react';
import { addDays, format, setHours, setMinutes } from 'date-fns';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Label } from '@/components/ui/label';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import {
    Select,
    SelectContent,
    SelectGroup,
    SelectItem,
    SelectLabel,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { useLeadStatuses } from '@/hooks/use-lead-statuses';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { useRecordMeetingOutcome } from '@/routes/meetings/-hooks/use-meetings';
import type { MeetingOutcomeRequest } from '@/routes/meetings/-services/meetings-services';
import { BookingInstanceDTO } from '@/routes/meetings/-types/meetings-types';
import { groupedStatusRows } from './lead-status-tree';

type Happened = MeetingOutcomeRequest['happened'];
type Result = NonNullable<MeetingOutcomeRequest['result']>;

const HAPPENED: { value: Happened; label: string }[] = [
    { value: 'HELD', label: 'It happened' },
    { value: 'NO_SHOW', label: "They didn't join" },
    { value: 'RESCHEDULED', label: 'Moved to another time' },
    { value: 'CANCELLED', label: 'Cancelled' },
];

const RESULTS: { value: Result; label: string; nextStep: string }[] = [
    { value: 'POSITIVE', label: 'Ready to join', nextStep: 'Send the enrolment link and confirm' },
    {
        value: 'NEEDS_TIME',
        label: 'Interested, needs time',
        nextStep: 'Call to hear their decision',
    },
    {
        value: 'WANTS_PROPOSAL',
        label: 'Wants a proposal or fee details',
        nextStep: 'Send the proposal',
    },
    {
        value: 'NOT_DECISION_MAKER',
        label: 'Someone else decides',
        nextStep: 'Speak with the person who decides',
    },
    { value: 'NOT_INTERESTED', label: 'Not interested', nextStep: '' },
];

const NO_SHOW_NEXT_STEP = 'Call to book the demo again';
const KEEP_STATUS = '__keep__';

/** `yyyy-MM-ddTHH:mm` in local time, as a datetime-local input wants it. */
const toLocalInput = (d: Date) => format(d, "yyyy-MM-dd'T'HH:mm");
const at11 = (days: number) => toLocalInput(setMinutes(setHours(addDays(new Date(), days), 11), 0));
const toIso = (local: string) => (local ? new Date(local).toISOString() : undefined);

const NEXT_DATE_CHIPS = [
    { label: 'Tomorrow', days: 1 },
    { label: 'In 3 days', days: 3 },
    { label: 'Next week', days: 7 },
];

const suggestedStepFor = (happened: Happened, result?: Result) =>
    happened === 'NO_SHOW'
        ? NO_SHOW_NEXT_STEP
        : happened === 'HELD'
          ? RESULTS.find((r) => r.value === result)?.nextStep ?? ''
          : '';

export const MeetingOutcomeDialog = ({
    booking,
    open,
    onOpenChange,
}: {
    booking: BookingInstanceDTO;
    open: boolean;
    onOpenChange: (open: boolean) => void;
}) => {
    const instituteId = getCurrentInstituteId() ?? undefined;
    const { statuses } = useLeadStatuses({ skip: !open });
    const save = useRecordMeetingOutcome(instituteId);

    const [happened, setHappened] = useState<Happened>('HELD');
    const [result, setResult] = useState<Result | undefined>();
    const [newStart, setNewStart] = useState('');
    const [reason, setReason] = useState('');
    const [statusId, setStatusId] = useState(KEEP_STATUS);
    const [nextStep, setNextStep] = useState('');
    const [nextDate, setNextDate] = useState(at11(1));
    const [note, setNote] = useState('');

    const rows = useMemo(() => groupedStatusRows(statuses.filter((s) => s.is_active)), [statuses]);

    // The suggested next step follows the answers until the person types their own.
    const applySuggestion = (h: Happened, r?: Result) => {
        const before = suggestedStepFor(happened, result);
        if (!nextStep || nextStep === before) setNextStep(suggestedStepFor(h, r));
    };

    const closed = happened === 'CANCELLED' || (happened === 'HELD' && result === 'NOT_INTERESTED');
    const needsNextStep = !closed && happened !== 'RESCHEDULED';
    const missing =
        happened === 'HELD' && !result
            ? 'Choose how it went'
            : happened === 'RESCHEDULED' && !newStart
              ? 'Pick the new time'
              : needsNextStep && (!nextStep.trim() || !nextDate)
                ? 'Set the next step and its date'
                : null;

    const submit = () => {
        if (missing) return;
        const data: MeetingOutcomeRequest = {
            happened,
            result: happened === 'HELD' ? result : undefined,
            newStart: happened === 'RESCHEDULED' ? toIso(newStart) : undefined,
            reason: reason.trim() || undefined,
            statusId: statusId === KEEP_STATUS ? undefined : statusId,
            nextStep: happened === 'RESCHEDULED' ? undefined : nextStep.trim() || undefined,
            nextDate: happened === 'RESCHEDULED' || !nextStep.trim() ? undefined : toIso(nextDate),
            note: note.trim() || undefined,
        };
        save.mutate(
            { bookingId: booking.id, data },
            {
                onSuccess: () => {
                    toast.success('Result saved');
                    onOpenChange(false);
                },
                onError: (e: unknown) => {
                    const msg =
                        (e as { response?: { data?: { ex?: string; message?: string } } })?.response
                            ?.data?.ex ??
                        (e as { response?: { data?: { message?: string } } })?.response?.data
                            ?.message;
                    toast.error(msg || "Couldn't save the result. Try again.");
                },
            }
        );
    };

    return (
        <MyDialog
            heading="Record the meeting result"
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-lg"
            footerLeft={
                missing ? (
                    <span className="text-caption text-neutral-500">{missing}</span>
                ) : undefined
            }
            footer={
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="medium"
                    disable={!!missing || save.isPending}
                    onClick={submit}
                >
                    {save.isPending ? 'Saving…' : 'Save result'}
                </MyButton>
            }
        >
            <div className="flex flex-col gap-5 p-4">
                <p className="text-caption text-neutral-500">
                    {booking.booking_page_title || 'Meeting'}
                    {booking.invitee_name ? ` with ${booking.invitee_name}` : ''}.{' '}
                    {happened === 'RESCHEDULED'
                        ? 'The lead gets the new time, as with any booking.'
                        : 'Nothing is sent to the lead.'}
                </p>

                <section className="flex flex-col gap-2">
                    <p className="text-caption font-medium text-neutral-600">Did it happen?</p>
                    <RadioGroup
                        value={happened}
                        onValueChange={(v) => {
                            applySuggestion(v as Happened, result);
                            setHappened(v as Happened);
                        }}
                        className="grid grid-cols-2 gap-2"
                    >
                        {HAPPENED.map((h) => (
                            <OptionTile
                                key={h.value}
                                id={`happened-${h.value}`}
                                value={h.value}
                                label={h.label}
                                selected={happened === h.value}
                            />
                        ))}
                    </RadioGroup>
                </section>

                {happened === 'HELD' && (
                    <section className="flex flex-col gap-2">
                        <p className="text-caption font-medium text-neutral-600">How did it go?</p>
                        <RadioGroup
                            value={result ?? ''}
                            onValueChange={(v) => {
                                applySuggestion(happened, v as Result);
                                setResult(v as Result);
                            }}
                            className="flex flex-col gap-2"
                        >
                            {RESULTS.map((r) => (
                                <OptionTile
                                    key={r.value}
                                    id={`result-${r.value}`}
                                    value={r.value}
                                    label={r.label}
                                    selected={result === r.value}
                                />
                            ))}
                        </RadioGroup>
                    </section>
                )}

                {happened === 'RESCHEDULED' && (
                    <section className="flex flex-col gap-1.5">
                        <Label
                            htmlFor="outcome-new-start"
                            className="text-caption text-neutral-600"
                        >
                            New time
                        </Label>
                        <Input
                            id="outcome-new-start"
                            type="datetime-local"
                            value={newStart}
                            onChange={(e) => setNewStart(e.target.value)}
                        />
                    </section>
                )}

                {(happened === 'CANCELLED' ||
                    (happened === 'HELD' && result === 'NOT_INTERESTED')) && (
                    <section className="flex flex-col gap-1.5">
                        <Label htmlFor="outcome-reason" className="text-caption text-neutral-600">
                            Reason (optional)
                        </Label>
                        <Input
                            id="outcome-reason"
                            value={reason}
                            placeholder="e.g. fees too high, chose another institute"
                            onChange={(e) => setReason(e.target.value)}
                        />
                    </section>
                )}

                {rows.length > 0 && (
                    <section className="flex flex-col gap-1.5">
                        <Label className="text-caption text-neutral-600">Lead status</Label>
                        <Select value={statusId} onValueChange={setStatusId}>
                            <SelectTrigger aria-label="Lead status">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value={KEEP_STATUS}>Leave as it is</SelectItem>
                                {rows.map(({ status, depth, headerOnly }) =>
                                    headerOnly ? (
                                        <SelectGroup key={status.id}>
                                            <SelectLabel>{status.label}</SelectLabel>
                                        </SelectGroup>
                                    ) : (
                                        <SelectItem
                                            key={status.id}
                                            value={status.id}
                                            className={cn(depth === 1 && 'ps-8')}
                                        >
                                            {status.label}
                                        </SelectItem>
                                    )
                                )}
                            </SelectContent>
                        </Select>
                    </section>
                )}

                {happened !== 'RESCHEDULED' && (
                    <section className="flex flex-col gap-1.5">
                        <Label
                            htmlFor="outcome-next-step"
                            className="text-caption text-neutral-600"
                        >
                            Next step{closed ? ' (optional)' : ''}
                        </Label>
                        <Input
                            id="outcome-next-step"
                            value={nextStep}
                            placeholder="What happens next"
                            onChange={(e) => setNextStep(e.target.value)}
                        />
                        <div className="flex flex-wrap items-center gap-2">
                            <Input
                                type="datetime-local"
                                aria-label="Next step date"
                                className="w-auto"
                                value={nextDate}
                                onChange={(e) => setNextDate(e.target.value)}
                            />
                            {NEXT_DATE_CHIPS.map((c) => (
                                <MyButton
                                    key={c.label}
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => setNextDate(at11(c.days))}
                                >
                                    {c.label}
                                </MyButton>
                            ))}
                        </div>
                        <p className="text-caption text-neutral-500">
                            Saved as a follow-up on this lead, replacing any earlier open one.
                        </p>
                    </section>
                )}

                <section className="flex flex-col gap-1.5">
                    <Label htmlFor="outcome-note" className="text-caption text-neutral-600">
                        Note (optional)
                    </Label>
                    <Textarea
                        id="outcome-note"
                        rows={3}
                        value={note}
                        placeholder="What they asked, what they liked, any concern"
                        onChange={(e) => setNote(e.target.value)}
                    />
                </section>
            </div>
        </MyDialog>
    );
};

const OptionTile = ({
    id,
    value,
    label,
    selected,
}: {
    id: string;
    value: string;
    label: string;
    selected: boolean;
}) => (
    <div
        className={cn(
            'flex items-center gap-3 rounded-md border px-3 py-2.5',
            selected ? 'border-primary-300 bg-primary-50' : 'border-neutral-200'
        )}
    >
        <RadioGroupItem value={value} id={id} />
        <Label htmlFor={id} className="flex-1 cursor-pointer text-body">
            {label}
        </Label>
    </div>
);

export default MeetingOutcomeDialog;
