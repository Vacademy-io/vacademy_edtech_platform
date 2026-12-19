/**
 * "Messages to families" of one process: the invitations to apply that follow an enquiry, and what is sent
 * at each step. Starts from a ready-made set; nothing is sent until it is saved.
 */
import { useEffect, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    Buildings,
    ChatCircleText,
    EnvelopeSimple,
    GraduationCap,
    PaperPlaneTilt,
    PencilSimple,
    Plus,
    TrashSimple,
    WhatsappLogo,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import {
    PROCESS_TEMPLATE,
    useAdmissionSetup,
} from '@/components/shared/admission-setup/admission-setup';
import { Checkbox } from '@/components/ui/checkbox';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { SectionCard } from '@/routes/study-library/live-session/-components/dashboard/dashboard-charts';
import {
    BLANKS,
    FAMILY_STEP_TYPES,
    anotherMessage,
    draftOf,
    fetchMessages,
    fill,
    inOrder,
    inviteDays,
    isChanged,
    messagesKey,
    saveMessages,
    startFrom,
    testMessage,
    type Blank,
    type Channel,
    type DraftMessage,
    type MessageDraft,
    type MessagePlan,
    type Moment,
} from '../-services/admission-messages';
import {
    MESSAGE_LANGUAGES,
    MESSAGE_SETS,
    type MessageLanguage,
    type MessageSetId,
} from '../-services/message-sets';
import type { FlowRuleOptions } from '../-services/flow-rules';
import type { OnboardingStepDTO } from '../-services/onboarding-service';
import { serverMessage } from '../-services/step-types';
import { FamilyMessageDialog } from './family-message-dialog';

const SET_ICON = { school: Buildings, college: GraduationCap };

export function FamilyMessagesCard({
    flowId,
    steps,
    stages,
    isLive,
    intakes,
}: {
    flowId: string;
    steps: OnboardingStepDTO[];
    stages: FlowRuleOptions['statuses'];
    isLive: boolean;
    /** The intakes people apply to through this process. */
    intakes: { name: string; closes_on: string | null }[];
}) {
    const { t } = useTranslation('admissionMessages');
    const queryClient = useQueryClient();
    const { data: setup } = useAdmissionSetup();
    const institute = useInstituteDetailsStore((s) => s.instituteDetails?.institute_name);
    const settings = useQuery({
        queryKey: messagesKey(flowId),
        queryFn: () => fetchMessages(flowId),
        retry: 1,
        refetchOnWindowFocus: false,
    });
    const saved = settings.data;
    const [draft, setDraft] = useState<MessageDraft | null>(null);
    const [choosing, setChoosing] = useState(false);
    const [editing, setEditing] = useState<DraftMessage | null>(null);
    useEffect(() => {
        if (saved) setDraft(draftOf(saved));
    }, [saved]);

    const save = useMutation({
        mutationFn: (next: MessageDraft) => saveMessages(flowId, saved?.version ?? 0, next),
        onSuccess: (fresh) => {
            queryClient.setQueryData(messagesKey(flowId), fresh);
            toast.success(t('saved'));
        },
        onError: (error) => toast.error(serverMessage(error, t('saveFailed'))),
    });
    const test = useMutation({
        mutationFn: ({ id, channel }: { id: string; channel: Channel }) =>
            testMessage(flowId, id, channel),
        onSuccess: (result) =>
            result.sent
                ? toast.success(t('test.sent', { to: result.sent_to ?? '' }))
                : toast.error(result.error ?? t('test.failed')),
        onError: (error) => toast.error(serverMessage(error, t('test.failed'))),
    });

    const card = (children: ReactNode, right?: ReactNode) => (
        <SectionCard
            icon={ChatCircleText}
            title={t('title')}
            subtitle={t('subtitle')}
            right={right}
        >
            {children}
        </SectionCard>
    );

    if (settings.isError) {
        return card(
            <div className="flex items-center justify-between gap-2">
                <p className="text-body text-danger-600">{t('loadFailed')}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => settings.refetch()}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }
    if (!saved || !draft) {
        return card(<div className="h-24 animate-pulse rounded-lg bg-neutral-100" />);
    }

    const suggested: MessageSetId =
        setup?.kind && PROCESS_TEMPLATE[setup.kind] === 'school' ? 'school' : 'college';
    const { plan } = draft;
    const messages = inOrder(draft.messages, steps);
    const changed = isChanged(draft, draftOf(saved));
    const setPlan = (patch: Partial<MessagePlan>) =>
        setDraft({ ...draft, plan: { ...plan, ...patch } });
    const put = (message: DraftMessage) =>
        setDraft({
            ...draft,
            messages: draft.messages.some((m) => m.key === message.key)
                ? draft.messages.map((m) => (m.key === message.key ? message : m))
                : [...draft.messages, message],
        });
    const remove = (key: string) =>
        setDraft({ ...draft, messages: draft.messages.filter((m) => m.key !== key) });

    if (choosing || (messages.length === 0 && !changed)) {
        return card(
            <ChooseSet
                suggested={suggested}
                replacing={messages.length > 0}
                onChoose={(set, language) => {
                    setDraft(startFrom(set, language, steps, plan));
                    setChoosing(false);
                }}
                onCancel={messages.length > 0 ? () => setChoosing(false) : undefined}
            />
        );
    }

    const invites = messages.filter((m) => m.moment === 'INVITE');
    const others = messages.filter((m) => m.moment !== 'INVITE');
    const days = inviteDays(messages, plan);
    const stepName = (id: string | null) => steps.find((s) => s.id === id)?.step_name ?? '';
    const whenOf = (m: DraftMessage): string => {
        if (m.moment === 'INVITE') {
            const day = days.get(m.key);
            return day === undefined ? t('when.inviteOff') : t('when.invite', { count: day });
        }
        if (m.moment === 'STEP') {
            return m.after_days === 0
                ? t('when.step', { step: stepName(m.step_id) })
                : t('when.stepLater', { step: stepName(m.step_id), count: m.after_days });
        }
        return t(`when.${m.moment}`, { count: m.after_days });
    };
    // What is known is filled in; the rest, such as the course, differs per family.
    const readable = (m: DraftMessage) =>
        fill(m.subject, {
            ...(Object.fromEntries(BLANKS.map((b) => [b, `[${t(`blank.${b}`)}]`])) as Record<
                Blank,
                string
            >),
            ...(institute ? { institute } : {}),
            ...(m.moment === 'STEP' ? { step: stepName(m.step_id) } : {}),
        });
    const addable: { label: string; moment: Moment; step?: OnboardingStepDTO }[] = [
        ...steps
            .filter((s) => FAMILY_STEP_TYPES.includes(s.step_type))
            .map((step) => ({ label: step.step_name, moment: 'STEP' as const, step })),
        ...(['OFFER', 'OFFER_EXPIRING', 'ADMITTED'] as const)
            .filter((moment) => !messages.some((m) => m.moment === moment))
            .filter(
                (moment) =>
                    moment === 'ADMITTED' || steps.some((step) => step.step_type === 'SELECTION')
            )
            .map((moment) => ({ label: t(`moment.${moment}`), moment })),
    ];
    const noLastDay = intakes.filter((i) => !i.closes_on);
    const saysLastDay = invites.some(
        (m) => m.on && `${m.subject}${m.body}`.includes('{{last_date}}')
    );
    const badPace =
        !(plan.invite_after_days >= 0 && plan.invite_after_days <= 90) ||
        !(plan.invite_every_days >= 1 && plan.invite_every_days <= 90);

    const row = (m: DraftMessage) => (
        <MessageRow
            key={m.key}
            message={m}
            subject={readable(m)}
            when={whenOf(m)}
            whatsapp={saved.whatsapp}
            canTest={!!m.id && !changed}
            testing={test.isPending}
            onSwitch={(on) => put({ ...m, on })}
            onEdit={() => setEditing(m)}
            onRemove={() => remove(m.key)}
            onTest={(channel) => m.id && test.mutate({ id: m.id, channel })}
        />
    );

    return card(
        <div className="flex flex-col gap-6">
            {!isLive && <Note>{t('notLive')}</Note>}
            {!saved.whatsapp && messages.some((m) => m.by_whatsapp) && (
                <Note>{t('noWhatsapp')}</Note>
            )}
            {saved.whatsapp && saved.whatsapp !== 'META' && <Note>{t('otherProvider')}</Note>}

            <section className="flex flex-col gap-4">
                <div className="flex items-start justify-between gap-4">
                    <div>
                        <h3 className="text-subtitle font-semibold text-neutral-900">
                            {t('invite.title')}
                        </h3>
                        <p className="text-caption text-neutral-500">{t('invite.text')}</p>
                    </div>
                    <Switch
                        checked={plan.invite_on}
                        onCheckedChange={(invite_on) => setPlan({ invite_on })}
                        aria-label={t('invite.title')}
                    />
                </div>
                {plan.invite_on && (
                    <>
                        {intakes.length === 0 ? (
                            <Note>{t('invite.noIntake')}</Note>
                        ) : (
                            <p className="text-caption text-neutral-600">
                                {t('invite.intakes', {
                                    intakes: intakes.map((i) => i.name).join(', '),
                                })}
                            </p>
                        )}
                        {saysLastDay && noLastDay.length > 0 && (
                            <Note>
                                {t('invite.noLastDay', {
                                    intakes: noLastDay.map((i) => i.name).join(', '),
                                })}
                            </Note>
                        )}
                        <div className="flex flex-wrap items-end gap-4">
                            <Days
                                id="invite-after"
                                label={t('invite.after')}
                                value={plan.invite_after_days}
                                onChange={(invite_after_days) => setPlan({ invite_after_days })}
                            />
                            <Days
                                id="invite-every"
                                label={t('invite.every')}
                                value={plan.invite_every_days}
                                onChange={(invite_every_days) => setPlan({ invite_every_days })}
                            />
                            <div className="flex min-w-56 flex-col gap-1.5">
                                <Label className="text-caption text-neutral-600">
                                    {t('invite.stopStages')}
                                </Label>
                                <MultiSelectFilter
                                    label={t('invite.chooseStages')}
                                    options={stages.filter((s) => !s.parent)}
                                    selected={plan.invite_stop_stages}
                                    onChange={(invite_stop_stages) =>
                                        setPlan({ invite_stop_stages })
                                    }
                                    widthClass="w-full"
                                    showSelectedLabel
                                />
                            </div>
                        </div>
                        {badPace && (
                            <p role="alert" className="text-caption text-danger-600">
                                {t('invite.badPace')}
                            </p>
                        )}
                        <p className="text-caption text-neutral-500">{t('invite.stopHint')}</p>
                        <div className="flex flex-col divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                            {invites.map(row)}
                            <div className="p-2">
                                <MyButton
                                    buttonType="text"
                                    scale="small"
                                    onClick={() =>
                                        setEditing(
                                            anotherMessage(
                                                'INVITE',
                                                undefined,
                                                suggested,
                                                plan.language
                                            )
                                        )
                                    }
                                >
                                    <Plus size={14} /> {t('add')}
                                </MyButton>
                            </div>
                        </div>
                        <Tick
                            id="invite-staff"
                            checked={plan.invite_then_staff}
                            onChange={(invite_then_staff) => setPlan({ invite_then_staff })}
                        >
                            {t('invite.thenStaff')}
                        </Tick>
                        <Tick
                            id="invite-everybody"
                            checked={plan.invite_everybody}
                            onChange={(invite_everybody) => setPlan({ invite_everybody })}
                        >
                            {t('invite.everybody', { count: saved.open_enquiries })}
                        </Tick>
                    </>
                )}
            </section>

            <section className="flex flex-col gap-3">
                <div>
                    <h3 className="text-subtitle font-semibold text-neutral-900">
                        {t('steps.title')}
                    </h3>
                    <p className="text-caption text-neutral-500">{t('steps.text')}</p>
                </div>
                <div className="flex flex-col divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                    {others.map(row)}
                    {addable.length > 0 && (
                        <div className="p-2">
                            <DropdownMenu>
                                <DropdownMenuTrigger asChild>
                                    <MyButton buttonType="text" scale="small">
                                        <Plus size={14} /> {t('add')}
                                    </MyButton>
                                </DropdownMenuTrigger>
                                <DropdownMenuContent align="start">
                                    {addable.map(({ label, moment, step }) => (
                                        <DropdownMenuItem
                                            key={step?.id ?? moment}
                                            onSelect={() =>
                                                setEditing(
                                                    anotherMessage(
                                                        moment,
                                                        step,
                                                        suggested,
                                                        plan.language
                                                    )
                                                )
                                            }
                                        >
                                            {label}
                                        </DropdownMenuItem>
                                    ))}
                                </DropdownMenuContent>
                            </DropdownMenu>
                        </div>
                    )}
                </div>
            </section>

            <p className="text-caption text-neutral-500">{t('rules')}</p>

            {changed && (
                <div className="sticky bottom-0 z-10 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-primary-200 bg-primary-50 px-4 py-3">
                    <p className="text-body text-neutral-800">
                        {t(saved.saved ? 'unsaved' : 'unsavedFirst')}
                    </p>
                    <div className="flex items-center gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            disable={save.isPending}
                            onClick={() => setDraft(draftOf(saved))}
                        >
                            {t('discard')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={save.isPending || (plan.invite_on && badPace)}
                            onClick={() => save.mutate({ plan, messages })}
                        >
                            {save.isPending ? t('saving') : t('save')}
                        </MyButton>
                    </div>
                </div>
            )}

            {editing && (
                <FamilyMessageDialog
                    key={editing.key}
                    message={editing}
                    when={
                        editing.moment === 'STEP'
                            ? stepName(editing.step_id)
                            : t(`moment.${editing.moment}`)
                    }
                    onDone={(message) => {
                        put(message);
                        setEditing(null);
                    }}
                    onClose={() => setEditing(null)}
                />
            )}
        </div>,
        <MyButton buttonType="text" scale="small" onClick={() => setChoosing(true)}>
            {t('startAgain')}
        </MyButton>
    );
}

function ChooseSet({
    suggested,
    replacing,
    onChoose,
    onCancel,
}: {
    suggested: MessageSetId;
    replacing: boolean;
    onChoose: (set: MessageSetId, language: MessageLanguage) => void;
    onCancel?: () => void;
}) {
    const { t, i18n } = useTranslation('admissionMessages');
    const [language, setLanguage] = useState<MessageLanguage>(
        i18n.language?.startsWith('hi') ? 'hi' : 'en'
    );
    return (
        <div className="flex flex-col gap-4">
            <p className="text-body text-neutral-700">
                {t(replacing ? 'choose.replace' : 'choose.text')}
            </p>
            <div className="flex flex-col gap-1.5">
                <Label htmlFor="message-language">{t('choose.language')}</Label>
                <Select value={language} onValueChange={(v) => setLanguage(v as MessageLanguage)}>
                    <SelectTrigger id="message-language" className="w-48">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        {MESSAGE_LANGUAGES.map((code) => (
                            <SelectItem key={code} value={code}>
                                {t(`language.${code}`)}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            </div>
            <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
                {MESSAGE_SETS.map((set) => {
                    const SetIcon = SET_ICON[set];
                    return (
                        <button
                            key={set}
                            type="button"
                            onClick={() => onChoose(set, language)}
                            className={cn(
                                'flex items-start gap-3 rounded-lg border p-4 text-start transition-colors hover:border-primary-300 hover:bg-primary-50',
                                set === suggested ? 'border-primary-300' : 'border-neutral-200'
                            )}
                        >
                            <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                                <SetIcon size={22} weight="duotone" />
                            </span>
                            <span className="min-w-0">
                                <span className="block text-body font-medium text-neutral-900">
                                    {t(`choose.${set}.title`)}
                                </span>
                                <span className="block text-caption text-neutral-500">
                                    {t(`choose.${set}.text`)}
                                </span>
                            </span>
                        </button>
                    );
                })}
            </div>
            <div className="flex items-center justify-between gap-2">
                <p className="text-caption text-neutral-500">{t('choose.nothingSent')}</p>
                {onCancel && (
                    <MyButton buttonType="secondary" scale="small" onClick={onCancel}>
                        {t('editor.cancel')}
                    </MyButton>
                )}
            </div>
        </div>
    );
}

function MessageRow({
    message: m,
    subject,
    when,
    whatsapp,
    canTest,
    testing,
    onSwitch,
    onEdit,
    onRemove,
    onTest,
}: {
    message: DraftMessage;
    subject: string;
    when: string;
    whatsapp: string | null;
    canTest: boolean;
    testing: boolean;
    onSwitch: (on: boolean) => void;
    onEdit: () => void;
    onRemove: () => void;
    onTest: (channel: Channel) => void;
}) {
    const { t } = useTranslation('admissionMessages');
    const approval =
        m.whatsapp_status === 'APPROVED'
            ? 'approved'
            : m.whatsapp_status === 'REJECTED'
              ? 'rejected'
              : 'waiting';
    const showApproval = m.on && m.by_whatsapp && whatsapp === 'META' && !!m.id;
    return (
        <div className="flex flex-wrap items-center gap-3 px-3 py-2.5">
            <Switch checked={m.on} onCheckedChange={onSwitch} aria-label={`${when}: ${subject}`} />
            <div className={cn('min-w-0 flex-1 basis-52', !m.on && 'opacity-60')}>
                <p className="text-caption text-neutral-500">{when}</p>
                <p className="break-words text-body font-medium text-neutral-900">{subject}</p>
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 pt-0.5 text-caption text-neutral-500">
                    {m.by_whatsapp && (
                        <span className="inline-flex items-center gap-1">
                            <WhatsappLogo size={14} /> {t('whatsapp')}
                            {showApproval && (
                                <span
                                    className={
                                        approval === 'approved'
                                            ? 'text-success-700'
                                            : approval === 'rejected'
                                              ? 'text-danger-600'
                                              : 'text-warning-700'
                                    }
                                >
                                    {t(`approval.${approval}`)}
                                </span>
                            )}
                        </span>
                    )}
                    {m.by_email && (
                        <span className="inline-flex items-center gap-1">
                            <EnvelopeSimple size={14} /> {t('email')}
                        </span>
                    )}
                    {!!m.sent && <span>{t('sentCount', { count: m.sent })}</span>}
                    {!!m.failed && (
                        <span className="text-danger-600">
                            {t('failedCount', { count: m.failed })}
                        </span>
                    )}
                </div>
                {showApproval && approval !== 'approved' && (
                    <p className="pt-0.5 text-caption text-neutral-500">
                        {t(
                            m.older_wording_in_use
                                ? 'approval.older'
                                : m.by_email
                                  ? 'approval.emailMeanwhile'
                                  : 'approval.nothingMeanwhile'
                        )}
                    </p>
                )}
            </div>
            <div className="flex items-center gap-1">
                {canTest && (
                    <DropdownMenu>
                        <DropdownMenuTrigger asChild>
                            <MyButton buttonType="text" scale="small" disable={testing}>
                                <PaperPlaneTilt size={14} /> {t('test.open')}
                            </MyButton>
                        </DropdownMenuTrigger>
                        <DropdownMenuContent align="end">
                            {m.by_whatsapp && whatsapp && (
                                <DropdownMenuItem onSelect={() => onTest('WHATSAPP')}>
                                    {t('test.whatsapp')}
                                </DropdownMenuItem>
                            )}
                            <DropdownMenuItem onSelect={() => onTest('EMAIL')}>
                                {t('test.email')}
                            </DropdownMenuItem>
                        </DropdownMenuContent>
                    </DropdownMenu>
                )}
                <MyButton buttonType="secondary" scale="small" onClick={onEdit}>
                    <PencilSimple size={14} /> {t('edit')}
                </MyButton>
                <MyButton
                    buttonType="text"
                    scale="small"
                    layoutVariant="icon"
                    aria-label={t('remove')}
                    onClick={onRemove}
                >
                    <TrashSimple size={16} />
                </MyButton>
            </div>
        </div>
    );
}

function Note({ children }: { children: ReactNode }) {
    return (
        <p className="rounded-lg border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
            {children}
        </p>
    );
}

function Days({
    id,
    label,
    value,
    onChange,
}: {
    id: string;
    label: string;
    value: number;
    onChange: (days: number) => void;
}) {
    return (
        <div className="flex flex-col gap-1.5">
            <Label htmlFor={id} className="text-caption text-neutral-600">
                {label}
            </Label>
            <MyInput
                id={id}
                inputType="number"
                input={Number.isNaN(value) ? '' : String(value)}
                onChangeFunction={(e) => onChange(parseInt(e.target.value, 10))}
                className="w-24 sm:w-24"
            />
        </div>
    );
}

function Tick({
    id,
    checked,
    onChange,
    children,
}: {
    id: string;
    checked: boolean;
    onChange: (on: boolean) => void;
    children: ReactNode;
}) {
    return (
        <div className="flex items-center gap-2">
            <Checkbox id={id} checked={checked} onCheckedChange={(on) => onChange(on === true)} />
            <Label htmlFor={id} className="text-body font-regular text-neutral-700">
                {children}
            </Label>
        </div>
    );
}
