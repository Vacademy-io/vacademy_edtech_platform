import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
    createTimelineEvent,
    timelineQueryKeys,
    type CreateTimelineEventPayload,
} from '@/routes/admissions/-services/timeline-services';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { toast } from 'sonner';
import { NotePencil, Phone, EnvelopeSimple, Buildings } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Segmented } from '@/components/design-system/segmented';

interface ActivityLogDialogProps {
    isOpen: boolean;
    onOpenChange: (open: boolean) => void;
    enquiryId: string;
}

const buildNoteActionTypes = (t: TFunction) => [
    {
        value: 'NOTE_ADDED',
        label: t('actionTypes.note'),
        icon: <NotePencil className="size-3.5" />,
    },
    {
        value: 'PHONE_CALL',
        label: t('actionTypes.phoneCall'),
        icon: <Phone className="size-3.5" />,
    },
    {
        value: 'EMAIL_SENT',
        label: t('actionTypes.emailSent'),
        icon: <EnvelopeSimple className="size-3.5" />,
    },
    {
        value: 'CAMPUS_VISIT',
        label: t('actionTypes.campusVisit'),
        icon: <Buildings className="size-3.5" />,
    },
];

export const ActivityLogDialog = ({ isOpen, onOpenChange, enquiryId }: ActivityLogDialogProps) => {
    const { t } = useTranslation('admissionsActivityLogDialog');
    const [noteText, setNoteText] = useState('');
    const [actionType, setActionType] = useState('NOTE_ADDED');
    const queryClient = useQueryClient();

    const noteActionTypes = buildNoteActionTypes(t);

    const createMutation = useMutation({
        mutationFn: createTimelineEvent,
        onSuccess: () => {
            toast.success(t('toast.success'));
            setNoteText('');
            setActionType('NOTE_ADDED');
            onOpenChange(false);
            queryClient.invalidateQueries({
                queryKey: timelineQueryKeys.events('ENQUIRY', enquiryId),
            });
        },
        onError: () => {
            toast.error(t('toast.error'));
        },
    });

    const handleSubmit = () => {
        if (!noteText.trim()) {
            toast.warning(t('toast.emptyWarning'));
            return;
        }

        const actionLabel =
            noteActionTypes.find((noteType) => noteType.value === actionType)?.label ||
            t('actionTypes.note');

        const payload: CreateTimelineEventPayload = {
            type: 'ENQUIRY',
            type_id: enquiryId,
            action_type: actionType,
            title: `${actionLabel}`,
            description: noteText.trim(),
        };

        createMutation.mutate(payload);
    };

    return (
        <Dialog open={isOpen} onOpenChange={onOpenChange}>
            <DialogContent className="sm:max-w-lg">
                <DialogHeader className="my-2">
                    <DialogTitle>{t('dialogTitle')}</DialogTitle>
                    <DialogDescription>{t('dialogDescription')}</DialogDescription>
                </DialogHeader>

                <div className="space-y-4">
                    {/* Action type selector */}
                    <Segmented
                        size="small"
                        value={actionType}
                        onChange={setActionType}
                        options={noteActionTypes.map((type) => ({
                            value: type.value,
                            label: (
                                <>
                                    {type.icon}
                                    {type.label}
                                </>
                            ),
                        }))}
                    />

                    {/* Note input */}
                    <textarea
                        value={noteText}
                        onChange={(e) => setNoteText(e.target.value)}
                        placeholder={t('notePlaceholder')}
                        rows={4}
                        autoFocus
                        className="w-full resize-none rounded-lg border border-neutral-200 bg-neutral-50 px-3 py-2 text-sm text-neutral-800 placeholder:text-neutral-400 focus:border-primary-300 focus:bg-white focus:outline-none focus:ring-1 focus:ring-primary-300"
                    />
                </div>

                {/* Dialog actions */}
                <div className="flex items-center justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        onClick={() => {
                            onOpenChange(false);
                            setNoteText('');
                            setActionType('NOTE_ADDED');
                        }}
                        disabled={createMutation.isPending}
                    >
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        onClick={handleSubmit}
                        disabled={createMutation.isPending || !noteText.trim()}
                        className="bg-primary-500 hover:bg-primary-solid-hover"
                    >
                        {createMutation.isPending ? t('submitting') : t('submit')}
                    </MyButton>
                </div>
            </DialogContent>
        </Dialog>
    );
};
