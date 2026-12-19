/**
 * "New ticket" in Doubt Management: a staff member opens an internal ticket and assigns it to a
 * teammate. It is raised as the staff member (source INTERNAL), so learners never see it; only the
 * teammate picked is notified (never the creator), and no learner workflow fires.
 */
import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Plus } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ADD_DOUBT } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getInstituteId } from '@/constants/helper';
import { useInstituteAssignees } from '@/routes/dashboard/-hooks/useInstituteAssignees';
import { useDoubtQueryTypes } from '../-services/use-doubt-query-types';

const NONE = '__none__';
const MAX_CHARS = 4000;

export const NewTicketDialog = () => {
    const { t } = useTranslation('studyLibraryNewTicket');
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    const [text, setText] = useState('');
    const [type, setType] = useState('DOUBT');
    const [assignee, setAssignee] = useState<string>(NONE);
    const { enabledTypes } = useDoubtQueryTypes();
    const { assignees } = useInstituteAssignees(getInstituteId());

    const reset = () => {
        setText('');
        setType('DOUBT');
        setAssignee(NONE);
    };

    const create = useMutation({
        mutationFn: async () => {
            await authenticatedAxiosInstance.post(ADD_DOUBT, {
                source: 'INTERNAL',
                institute_id: getCurrentInstituteId(),
                type,
                html_text: text.trim(),
                doubt_assignee_request_user_ids: assignee === NONE ? [] : [assignee],
            });
        },
        onSuccess: () => {
            toast.success(t('created'));
            queryClient.invalidateQueries({ queryKey: ['GET_DOUBTS'] });
            reset();
            setOpen(false);
        },
        onError: () => toast.error(t('failed')),
    });

    return (
        <MyDialog
            open={open}
            onOpenChange={(v) => {
                setOpen(v);
                if (!v) reset();
            }}
            heading={t('heading')}
            dialogWidth="max-w-lg"
            trigger={
                <MyButton type="button" buttonType="secondary" scale="small">
                    <Plus className="me-1 size-4" />
                    {t('button')}
                </MyButton>
            }
            footer={
                <div className="flex justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => setOpen(false)}
                    >
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={!text.trim() || create.isPending}
                        onClick={() => create.mutate()}
                    >
                        {create.isPending ? t('creating') : t('create')}
                    </MyButton>
                </div>
            }
        >
            <div className="space-y-4 p-6">
                <p className="text-caption text-neutral-500">{t('hint')}</p>
                <div className="space-y-1">
                    <Label htmlFor="new-ticket-text">{t('description')}</Label>
                    <Textarea
                        id="new-ticket-text"
                        value={text}
                        rows={5}
                        maxLength={MAX_CHARS}
                        placeholder={t('descriptionPlaceholder')}
                        onChange={(e) => setText(e.target.value)}
                    />
                </div>
                <div className="space-y-1">
                    <Label htmlFor="new-ticket-type">{t('category')}</Label>
                    <Select value={type} onValueChange={setType}>
                        <SelectTrigger id="new-ticket-type" className="w-full">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            {enabledTypes.map((q) => (
                                <SelectItem key={q.key} value={q.key}>
                                    {q.label}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>
                <div className="space-y-1">
                    <Label htmlFor="new-ticket-assignee">{t('assignee')}</Label>
                    <Select value={assignee} onValueChange={setAssignee}>
                        <SelectTrigger id="new-ticket-assignee" className="w-full">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            <SelectItem value={NONE}>{t('unassigned')}</SelectItem>
                            {assignees.map((a) => (
                                <SelectItem key={a.id} value={a.id}>
                                    {a.subtitle ? `${a.name} · ${a.subtitle}` : a.name}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                    <p className="text-caption text-neutral-500">{t('assigneeHint')}</p>
                </div>
            </div>
        </MyDialog>
    );
};
