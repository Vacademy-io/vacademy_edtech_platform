import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Warning } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { cn } from '@/lib/utils';
import {
    previewRescheduleClashes,
    rescheduleCancelledClass,
    rescheduleClassDate,
    type RescheduleClashPreview,
} from '../-services/reschedule-date';
import {
    buildMoveBody,
    cancelledDefaultsFor,
    checkMove,
    clashingClasses,
    defaultsFor,
    type CurrentSlot,
    type MoveChoice,
    type MoveForm,
} from '../-utils/rescheduleDate';

/** The clash step's "keep a separate room" answer (any other value is the id of a class to join). */
const SEPARATE_ROOM = 'separate';

interface RescheduleDateDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    scheduleId: string;
    current: CurrentSlot;
    onSuccess?: () => void;
    /**
     * A date that was cancelled: saving brings it back at the new date and time.
     * `past` = its own start time has gone by, so a new date must be picked.
     */
    cancelled?: { past: boolean };
}

/**
 * Moves one date of a recurring class to another date or time. The rest of the series stays.
 * With `cancelled`, the same form brings a cancelled date back.
 */
export default function RescheduleDateDialog({
    open,
    onOpenChange,
    scheduleId,
    current,
    onSuccess,
    cancelled,
}: RescheduleDateDialogProps) {
    const { t } = useTranslation('studyLibraryLiveSessionCard');
    const queryClient = useQueryClient();
    const startFrom = () =>
        cancelled ? cancelledDefaultsFor(current, cancelled.past) : defaultsFor(current);
    const [form, setForm] = useState<MoveForm>(startFrom);
    const [saving, setSaving] = useState(false);
    // Set when the new time runs into another class of the same teacher or batches: the dialog then
    // asks what to do before saving. Cleared on Back and whenever the dialog opens.
    const [clashStep, setClashStep] = useState<RescheduleClashPreview | null>(null);
    const [roomChoice, setRoomChoice] = useState('');
    const [reason, setReason] = useState('');

    useEffect(() => {
        if (open) {
            setForm(startFrom());
            setSaving(false);
            setClashStep(null);
            setRoomChoice('');
            setReason('');
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open, current.meeting_date, current.start_time, current.last_entry_time, cancelled?.past]);

    const problem = checkMove(form, current, { allowSame: !!cancelled });
    const problemText =
        problem === 'length'
            ? t('reschedule.problem.length')
            : problem === 'same'
              ? t('reschedule.problem.same')
              : null;

    const persist = async (choice: MoveChoice) => {
        setSaving(true);
        try {
            const send = cancelled ? rescheduleCancelledClass : rescheduleClassDate;
            await send(buildMoveBody(scheduleId, form, choice));
            await Promise.all(
                [
                    'liveSessions',
                    'upcomingSessions',
                    'pastSessions',
                    'draftSessions',
                    'sessionSearch',
                    'live-class-dashboard',
                ].map((key) => queryClient.invalidateQueries({ queryKey: [key] }))
            );
            toast.success(cancelled ? t('reschedule.cancelled.saved') : t('reschedule.saved'));
            onOpenChange(false);
            onSuccess?.();
        } catch (error) {
            const message = (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex;
            toast.error(
                message || (cancelled ? t('reschedule.cancelled.failed') : t('reschedule.failed'))
            );
        } finally {
            setSaving(false);
        }
    };

    // First asks what the new time runs into. Nothing in the way: saved straight away, as before.
    // A failed check never stops the move.
    const save = async () => {
        if (problem) return;
        setSaving(true);
        let preview: RescheduleClashPreview | null = null;
        try {
            preview = await previewRescheduleClashes(buildMoveBody(scheduleId, form));
        } catch {
            preview = null;
        }
        if (preview && preview.clashes.length > 0) {
            setClashStep(preview);
            setRoomChoice('');
            setReason('');
            setSaving(false);
            return;
        }
        await persist({});
    };

    const clashes = clashStep
        ? clashingClasses(clashStep.clashes, clashStep.shareableScheduleIds ?? [])
        : [];
    // Where the institute stops double bookings, an admin's reason is needed for every clash that
    // stays: all of them with a separate room, the others when joining one class's room.
    const needsReason =
        !!clashStep?.blocked &&
        !!roomChoice &&
        (roomChoice === SEPARATE_ROOM || clashes.some((c) => c.scheduleId !== roomChoice));
    const confirmClash = () => {
        if (!roomChoice || (needsReason && !reason.trim())) return;
        void persist({
            joinScheduleId: roomChoice === SEPARATE_ROOM ? undefined : roomChoice,
            clashOverrideReason: needsReason ? reason : undefined,
        });
    };
    const saveLabel = saving
        ? t('reschedule.saving')
        : cancelled
          ? t('reschedule.cancelled.save')
          : t('reschedule.save');

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={cancelled ? t('reschedule.cancelled.title') : t('reschedule.title')}
            className="w-fit max-w-md"
        >
            {clashStep ? (
                <div className="flex flex-col gap-4 p-4">
                    <div
                        role="status"
                        className={cn(
                            'flex flex-col gap-2 rounded-md border p-3',
                            clashStep.blocked
                                ? 'border-danger-200 bg-danger-50'
                                : 'border-warning-200 bg-warning-50'
                        )}
                    >
                        <p className="flex items-center gap-2 text-sm font-medium text-neutral-800">
                            <Warning /> {t('reschedule.clash.title')}
                        </p>
                        <ul className="list-disc ps-5 text-sm text-neutral-700">
                            {clashes.map((c) => (
                                <li key={c.scheduleId}>
                                    {t('reschedule.clash.line', {
                                        title: c.title,
                                        time: c.end ? `${c.start}–${c.end}` : c.start,
                                        shared: c.shared.join(', '),
                                    })}
                                </li>
                            ))}
                        </ul>
                    </div>
                    <RadioGroup
                        value={roomChoice}
                        onValueChange={setRoomChoice}
                        className="flex flex-col gap-2"
                        disabled={saving}
                    >
                        {clashes
                            .filter((c) => c.canShareRoom)
                            .map((c) => (
                                <label
                                    key={c.scheduleId}
                                    htmlFor={`share-room-${c.scheduleId}`}
                                    className="flex cursor-pointer items-start gap-2 rounded-md border border-neutral-200 px-3 py-2 text-sm"
                                >
                                    <RadioGroupItem
                                        id={`share-room-${c.scheduleId}`}
                                        value={c.scheduleId}
                                        className="mt-0.5"
                                    />
                                    <span>
                                        <span className="font-medium text-neutral-800">
                                            {t('reschedule.clash.useRoom', { title: c.title })}
                                        </span>
                                        <span className="block text-xs text-neutral-500">
                                            {t('reschedule.clash.useRoomHint')}
                                        </span>
                                    </span>
                                </label>
                            ))}
                        <label
                            htmlFor="share-room-separate"
                            className="flex cursor-pointer items-start gap-2 rounded-md border border-neutral-200 px-3 py-2 text-sm"
                        >
                            <RadioGroupItem
                                id="share-room-separate"
                                value={SEPARATE_ROOM}
                                className="mt-0.5"
                            />
                            <span>
                                <span className="font-medium text-neutral-800">
                                    {t('reschedule.clash.separate')}
                                </span>
                                <span className="block text-xs text-neutral-500">
                                    {t('reschedule.clash.separateHint')}
                                </span>
                            </span>
                        </label>
                    </RadioGroup>
                    {needsReason && (
                        <MyInput
                            inputType="text"
                            label={t('reschedule.clash.reason')}
                            input={reason}
                            onChangeFunction={(e) => setReason(e.target.value)}
                        />
                    )}
                    <div className="flex justify-end gap-4 border-t pt-4">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            onClick={() => !saving && setClashStep(null)}
                            disable={saving}
                        >
                            {t('reschedule.clash.back')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            onClick={confirmClash}
                            disable={saving || !roomChoice || (needsReason && !reason.trim())}
                        >
                            {saveLabel}
                        </MyButton>
                    </div>
                </div>
            ) : (
                <div className="flex flex-col gap-4 p-4">
                    <p className="text-sm text-neutral-600">
                        {cancelled ? t('reschedule.cancelled.hint') : t('reschedule.onlyThisDate')}
                    </p>
                    <div className="flex flex-col gap-1">
                        <Label htmlFor="reschedule-date">{t('reschedule.date')}</Label>
                        <Input
                            id="reschedule-date"
                            type="date"
                            value={form.date}
                            onChange={(e) => setForm({ ...form, date: e.target.value })}
                            disabled={saving}
                        />
                    </div>
                    <div className="flex gap-3">
                        <div className="flex flex-1 flex-col gap-1">
                            <Label htmlFor="reschedule-time">{t('reschedule.startTime')}</Label>
                            <Input
                                id="reschedule-time"
                                type="time"
                                value={form.time}
                                onChange={(e) => setForm({ ...form, time: e.target.value })}
                                disabled={saving}
                            />
                        </div>
                        <div className="flex flex-1 flex-col gap-1">
                            <Label htmlFor="reschedule-minutes">{t('reschedule.minutes')}</Label>
                            <Input
                                id="reschedule-minutes"
                                type="number"
                                min={1}
                                value={form.minutes}
                                onChange={(e) => setForm({ ...form, minutes: e.target.value })}
                                disabled={saving}
                            />
                        </div>
                    </div>
                    <label className="flex items-start gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 py-2 text-sm">
                        <Checkbox
                            checked={form.notify}
                            onCheckedChange={(v) => setForm({ ...form, notify: !!v })}
                            disabled={saving}
                            className={`mt-0.5 size-4 rounded-sm border-2 shadow-none ${
                                form.notify ? 'border-none bg-primary-500 text-white' : ''
                            }`}
                        />
                        <span>
                            <span className="font-medium text-neutral-800">
                                {t('reschedule.notify')}
                            </span>
                            <span className="block text-xs text-neutral-500">
                                {t('reschedule.notifyHint')}
                            </span>
                        </span>
                    </label>
                    {problemText && <p className="text-xs text-danger-600">{problemText}</p>}
                    <div className="flex justify-end gap-4 border-t pt-4">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            onClick={() => !saving && onOpenChange(false)}
                            disable={saving}
                        >
                            {t('reschedule.cancel')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            onClick={save}
                            disable={saving || !!problem}
                        >
                            {saveLabel}
                        </MyButton>
                    </div>
                </div>
            )}
        </MyDialog>
    );
}
