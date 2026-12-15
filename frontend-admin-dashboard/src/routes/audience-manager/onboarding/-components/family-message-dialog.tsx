/** Write one message to families: when it goes, how, and the words, with what they will look like. */
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    BLANKS,
    MAX_BODY,
    fill,
    problemOf,
    type Blank,
    type DraftMessage,
} from '../-services/admission-messages';

const HAS_DAYS = ['STEP', 'OFFER_EXPIRING'];

export function FamilyMessageDialog({
    message,
    when,
    onDone,
    onClose,
}: {
    message: DraftMessage;
    /** What the message is about, such as the step's name. */
    when: string;
    onDone: (message: DraftMessage) => void;
    onClose: () => void;
}) {
    const { t } = useTranslation('admissionMessages');
    const institute = useInstituteDetailsStore((s) => s.instituteDetails?.institute_name);
    const [draft, setDraft] = useState(message);
    const [days, setDays] = useState(String(message.after_days));
    const field = useRef<'subject' | 'body'>('body');
    const subjectRef = useRef<HTMLInputElement>(null);
    const bodyRef = useRef<HTMLTextAreaElement>(null);
    const set = (patch: Partial<DraftMessage>) => setDraft((d) => ({ ...d, ...patch }));

    const values = Object.fromEntries(
        BLANKS.map((blank) => [
            blank,
            blank === 'institute' && institute ? institute : t(`sample.${blank}`),
        ])
    ) as Record<Blank, string>;

    const insert = (blank: Blank) => {
        const name = field.current;
        const element = name === 'subject' ? subjectRef.current : bodyRef.current;
        const text = draft[name];
        const from = element?.selectionStart ?? text.length;
        const to = element?.selectionEnd ?? from;
        const token = `{{${blank}}}`;
        set({ [name]: text.slice(0, from) + token + text.slice(to) });
        requestAnimationFrame(() => {
            element?.focus();
            element?.setSelectionRange(from + token.length, from + token.length);
        });
    };

    const hasDays = HAS_DAYS.includes(draft.moment);
    const badDays = hasDays && !(/^\d{1,2}$/.test(days) && Number(days) <= 90);
    const problem = problemOf(draft);

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={when}
            dialogWidth="w-full max-w-4xl"
            footer={
                <div className="flex w-full items-center justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('editor.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={!!problem || badDays}
                        onClick={() =>
                            onDone({
                                ...draft,
                                after_days: hasDays ? Number(days) : draft.after_days,
                            })
                        }
                    >
                        {t('editor.done')}
                    </MyButton>
                </div>
            }
        >
            <div className="grid grid-cols-1 gap-6 p-6 md:grid-cols-2">
                <div className="flex min-w-0 flex-col gap-4">
                    {hasDays && (
                        <div className="flex flex-col gap-1.5">
                            <Label htmlFor="message-days">
                                {t(
                                    draft.moment === 'STEP'
                                        ? 'editor.daysAfter'
                                        : 'editor.daysBefore'
                                )}
                            </Label>
                            <MyInput
                                id="message-days"
                                inputType="number"
                                input={days}
                                onChangeFunction={(e) => setDays(e.target.value)}
                                className="w-24 sm:w-24"
                            />
                            {draft.moment === 'STEP' && (
                                <p className="text-caption text-neutral-500">
                                    {t('editor.daysHint')}
                                </p>
                            )}
                        </div>
                    )}
                    <div className="flex flex-col gap-2">
                        <div className="flex flex-wrap gap-x-6 gap-y-2">
                            <div className="flex items-center gap-2">
                                <Checkbox
                                    id="message-whatsapp"
                                    checked={draft.by_whatsapp}
                                    onCheckedChange={(on) => set({ by_whatsapp: on === true })}
                                />
                                <Label htmlFor="message-whatsapp">{t('whatsapp')}</Label>
                            </div>
                            <div className="flex items-center gap-2">
                                <Checkbox
                                    id="message-email"
                                    checked={draft.by_email}
                                    onCheckedChange={(on) => set({ by_email: on === true })}
                                />
                                <Label htmlFor="message-email">{t('email')}</Label>
                            </div>
                        </div>
                        {draft.by_whatsapp && draft.by_email && (
                            <p className="text-caption text-neutral-500">{t('editor.bothHint')}</p>
                        )}
                    </div>
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="message-subject">{t('editor.subject')}</Label>
                        <MyInput
                            id="message-subject"
                            inputType="text"
                            ref={subjectRef}
                            input={draft.subject}
                            onFocus={() => (field.current = 'subject')}
                            onChangeFunction={(e) => set({ subject: e.target.value })}
                            className="w-full sm:w-full"
                        />
                    </div>
                    <div className="flex flex-col gap-1.5">
                        <div className="flex items-baseline justify-between gap-2">
                            <Label htmlFor="message-body">{t('editor.body')}</Label>
                            <span className="text-caption tabular-nums text-neutral-500">
                                {draft.body.length}/{MAX_BODY}
                            </span>
                        </div>
                        <Textarea
                            id="message-body"
                            ref={bodyRef}
                            rows={9}
                            value={draft.body}
                            onFocus={() => (field.current = 'body')}
                            onChange={(e) => set({ body: e.target.value })}
                        />
                        <p className="text-caption text-neutral-500">{t('editor.insert')}</p>
                        <div className="flex flex-wrap gap-1.5">
                            {BLANKS.map((blank) => (
                                <button
                                    key={blank}
                                    type="button"
                                    onMouseDown={(e) => e.preventDefault()}
                                    onClick={() => insert(blank)}
                                    className="rounded-full border border-neutral-200 px-2.5 py-1 text-caption text-neutral-700 transition-colors hover:border-primary-300 hover:bg-primary-50"
                                >
                                    {t(`blank.${blank}`)}
                                </button>
                            ))}
                        </div>
                    </div>
                    {problem && (
                        <p role="alert" className="text-caption text-danger-600">
                            {t(`problem.${problem}`)}
                        </p>
                    )}
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                    <p className="text-caption text-neutral-500">{t('editor.preview')}</p>
                    <div className="rounded-lg bg-neutral-100 p-4">
                        <div className="max-w-sm rounded-lg bg-white p-3 shadow-sm">
                            {draft.by_email && (
                                <p className="mb-2 border-b border-neutral-100 pb-2 text-caption text-neutral-500">
                                    {t('editor.emailSubject')}{' '}
                                    <span className="font-medium text-neutral-800">
                                        {fill(draft.subject, values)}
                                    </span>
                                </p>
                            )}
                            <p className="whitespace-pre-wrap break-words text-body text-neutral-900">
                                {fill(draft.body, values)}
                            </p>
                        </div>
                    </div>
                    {draft.by_whatsapp && (
                        <p className="text-caption text-neutral-500">{t('editor.approvalHint')}</p>
                    )}
                </div>
            </div>
        </MyDialog>
    );
}
