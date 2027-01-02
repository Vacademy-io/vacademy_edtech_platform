import { useState } from 'react';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    Buildings,
    ChalkboardTeacher,
    CheckCircle,
    Circle,
    GraduationCap,
} from '@phosphor-icons/react';
import type { Icon } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import {
    useIntakes,
    NO_INTAKE,
    intakeState,
    localToday,
} from '@/components/shared/intakes/intakes';
import { useNamingSettings } from '@/hooks/useNamingSettings';
import { defaultNamingSettings, type NamingSettingsType } from '@/routes/settings/-constants/terms';
import { rememberSuggestedWords, suggestedWordChanges } from './words';
import {
    LEAD_STATUSES_QUERY_KEY,
    applyLeadStatusStarterPack,
    fetchLeadStatusStarterPacks,
} from '@/hooks/use-lead-statuses';
import {
    fetchOnboardingFlows,
    onboardingFlowsKey,
} from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import {
    fetchMessages,
    messagesKey,
} from '@/routes/audience-manager/onboarding/-services/admission-messages';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    ADMISSION_KINDS,
    NO_ADMISSION_SETUP,
    PROCESS_TEMPLATE,
    STAGE_PACK,
    admissionSetupKey,
    fetchLeadsToAsk,
    leadsToAskKey,
    saveAdmissionSetup,
    suggestedKind,
    useAdmissionSetup,
    type AdmissionKind,
    type AdmissionSetup,
} from './admission-setup';

/** Stages, an intake, the words, a process, and asking every lead. */
const STEPS = 5;

const KIND_ICON: Record<AdmissionKind, Icon> = {
    SCHOOL: Buildings,
    UNIVERSITY: GraduationCap,
    COACHING: ChalkboardTeacher,
};

/**
 * Sets admissions up for the kind of institute this is: the usual lead stages, an intake, the admission
 * process, and asking every lead which session and course they want. Each step uses a feature that
 * exists on its own, so nothing here is the only way to do it.
 */
export function AdmissionSetupCard({
    instituteId,
    instituteType,
}: {
    instituteId: string;
    instituteType?: string | null;
}) {
    const { t } = useTranslation('admissionSetup');
    const queryClient = useQueryClient();
    const { data: saved } = useAdmissionSetup();
    const setup = saved ?? NO_ADMISSION_SETUP;

    const save = useMutation({
        mutationFn: (next: AdmissionSetup) => saveAdmissionSetup(next),
        onMutate: (next) => queryClient.setQueryData(admissionSetupKey, next),
        onError: (error) => {
            toast.error(serverMessage(error, t('failed')));
            void queryClient.invalidateQueries({ queryKey: admissionSetupKey });
        },
    });
    const set = (patch: Partial<AdmissionSetup>) => save.mutate({ ...setup, ...patch });

    if (!saved) return null;

    if (!setup.kind) {
        if (setup.collapsed) return null;
        const suggested = suggestedKind(instituteType);
        return (
            <section className="rounded-lg border border-neutral-200 bg-card p-4">
                <h2 className="text-title text-neutral-900">{t('choose.title')}</h2>
                <p className="mt-0.5 max-w-3xl text-caption text-neutral-600">{t('choose.text')}</p>
                <div className="mt-3 flex flex-wrap items-center gap-2">
                    {ADMISSION_KINDS.map((kind) => {
                        const KindIcon = KIND_ICON[kind];
                        return (
                            <MyButton
                                key={kind}
                                type="button"
                                buttonType={kind === suggested ? 'primary' : 'secondary'}
                                scale="medium"
                                onClick={() => set({ kind })}
                            >
                                <KindIcon size={16} /> {t(`kind.${kind}`)}
                            </MyButton>
                        );
                    })}
                    <button
                        type="button"
                        onClick={() => set({ collapsed: true })}
                        className="px-2 text-caption text-neutral-600 underline-offset-2 hover:underline"
                    >
                        {t('choose.notNow')}
                    </button>
                </div>
            </section>
        );
    }

    return <Checklist instituteId={instituteId} setup={setup} kind={setup.kind} onChange={set} />;
}

function Checklist({
    instituteId,
    setup,
    kind,
    onChange,
}: {
    instituteId: string;
    setup: AdmissionSetup;
    kind: AdmissionKind;
    onChange: (patch: Partial<AdmissionSetup>) => void;
}) {
    const { t } = useTranslation('admissionSetup');
    const queryClient = useQueryClient();
    const packs = useQuery({
        queryKey: [...LEAD_STATUSES_QUERY_KEY, 'starter-packs'],
        queryFn: fetchLeadStatusStarterPacks,
    });
    const { intakes, isLoading: intakesLoading } = useIntakes(instituteId);
    const [opened, setOpened] = useState(false);
    const flows = useQuery({
        queryKey: onboardingFlowsKey(instituteId),
        queryFn: () => fetchOnboardingFlows(instituteId),
        enabled: !!instituteId,
    });
    const liveFlows = (flows.data ?? []).filter((flow) => flow.status === 'ACTIVE');
    const messages = useQueries({
        queries: liveFlows.slice(0, 5).map((flow) => ({
            queryKey: messagesKey(flow.id),
            queryFn: () => fetchMessages(flow.id),
            enabled: !setup.collapsed,
            retry: false,
        })),
    });
    const toAsk = useQuery({
        queryKey: leadsToAskKey(instituteId),
        queryFn: () => fetchLeadsToAsk(instituteId),
        enabled: !!instituteId && !setup.collapsed,
    });

    const pack = (packs.data ?? []).find((p) => p.code === STAGE_PACK[kind]);
    const addStages = useMutation({
        mutationFn: () => applyLeadStatusStarterPack(STAGE_PACK[kind]),
        onSuccess: () => {
            toast.success(t('stages.added'));
            void queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    // The institute's words as this browser has them, on top of the full list of terms.
    const naming = useNamingSettings().settings;
    // Only the institute's own word is taken from what was saved; the system's word is ours.
    const savedTerms = Array.isArray(naming) ? naming : [];
    const words = suggestedWordChanges(
        kind,
        defaultNamingSettings.map((item) => {
            const saved = savedTerms.find((term: NamingSettingsType) => term?.key === item.key);
            return {
                ...item,
                customValue: saved?.customValue ?? item.customValue,
                customPluralValue: saved?.customPluralValue ?? item.customPluralValue,
            };
        })
    );
    const today = localToday();
    const liveIntakes = intakes.filter((intake) => intake.status === 'ACTIVE');
    // An intake that has closed is not one people can be taken into any more.
    const allClosed =
        liveIntakes.length > 0 &&
        liveIntakes.every((intake) => intakeState(intake, today) === 'closed');
    const done = {
        stages: !!pack && pack.missing_count === 0,
        intake: liveIntakes.length > 0 && !allClosed,
        words: words.length === 0,
        process: liveFlows.length > 0,
        ask: setup.ask_every_lead,
    };
    const messagesOn = messages.some(({ data }) => data?.messages.some((m) => m.on));
    const finished = Object.values(done).filter(Boolean).length;

    const leadsToAsk = (toAsk.data ?? 0) > 0 && (
        <p className="text-caption text-neutral-600">
            {t('toAsk', { count: toAsk.data })}{' '}
            <Link
                to="/audience-manager/recent-leads"
                search={{ interest: NO_INTAKE } as never}
                className="font-medium text-primary-500 hover:underline"
            >
                {t('toAskOpen')}
            </Link>
        </p>
    );

    // Until the steps are read nobody knows whether to show the list or the one line.
    if (!setup.collapsed && !opened && (packs.isLoading || flows.isLoading || intakesLoading)) {
        return <Skeleton className="h-10 w-full rounded-lg" />;
    }

    if (setup.collapsed || (finished === STEPS && !opened)) {
        return (
            <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-1 rounded-lg border border-neutral-200 bg-white px-4 py-2.5">
                <p className="text-caption text-neutral-600">
                    {t('collapsed', { kind: t(`kind.${kind}`), done: finished, of: STEPS })}{' '}
                    <button
                        type="button"
                        onClick={() => {
                            setOpened(true);
                            if (setup.collapsed) onChange({ collapsed: false });
                        }}
                        className="font-medium text-primary-500 hover:underline"
                    >
                        {t('show')}
                    </button>
                </p>
                {!setup.collapsed && leadsToAsk}
            </div>
        );
    }

    return (
        <section className="rounded-xl border border-neutral-200 bg-white">
            <div className="flex flex-wrap items-start justify-between gap-2 border-b border-neutral-100 px-4 py-3">
                <div className="min-w-0">
                    <h2 className="text-title text-neutral-900">
                        {t('title', { kind: t(`kind.${kind}`) })}
                    </h2>
                    <p className="text-caption text-neutral-500">{t('subtitle')}</p>
                </div>
                <div className="flex shrink-0 items-center gap-3">
                    <button
                        type="button"
                        onClick={() => onChange({ kind: null })}
                        className="text-caption text-neutral-600 underline-offset-2 hover:underline"
                    >
                        {t('changeKind')}
                    </button>
                    <button
                        type="button"
                        onClick={() => {
                            setOpened(false);
                            onChange({ collapsed: true });
                        }}
                        className="text-caption font-medium text-primary-500 hover:underline"
                    >
                        {t('hide')}
                    </button>
                </div>
            </div>
            <ul className="divide-y divide-neutral-100">
                <Step
                    done={done.stages}
                    title={t('stages.title')}
                    text={pack?.labels.join(', ') ?? ''}
                >
                    {!done.stages && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={!pack || addStages.isPending}
                            onClick={() => addStages.mutate()}
                        >
                            {t('stages.add')}
                        </MyButton>
                    )}
                </Step>
                <Step
                    done={done.intake}
                    title={t('intake.title')}
                    text={t(allClosed ? 'intake.closed' : 'intake.text')}
                >
                    {!done.intake && (
                        <Link
                            to="/audience-manager/onboarding"
                            search={{ tab: 'intakes' }}
                            className="text-caption font-medium text-primary-500 hover:underline"
                        >
                            {t(allClosed ? 'intake.openNext' : 'intake.open')}
                        </Link>
                    )}
                </Step>
                <Step done={done.process} title={t('process.title')} text={t('process.text')}>
                    {!done.process && (
                        <Link
                            to="/audience-manager/onboarding"
                            search={{ tab: 'flows', template: PROCESS_TEMPLATE[kind] }}
                            className="text-caption font-medium text-primary-500 hover:underline"
                        >
                            {t('process.open')}
                        </Link>
                    )}
                </Step>
                {liveFlows[0] && (
                    <Step
                        done={messagesOn}
                        title={t('messages.title')}
                        text={t(messagesOn ? 'messages.done' : 'messages.text')}
                    >
                        {!messagesOn && (
                            <Link
                                to="/audience-manager/onboarding/$flowId"
                                params={{ flowId: liveFlows[0].id }}
                                className="text-caption font-medium text-primary-500 hover:underline"
                            >
                                {t('messages.open')}
                            </Link>
                        )}
                    </Step>
                )}
                <Step
                    done={done.words}
                    title={t('words.title')}
                    text={
                        done.words
                            ? t('words.done')
                            : words.map((word) => `${word.from} → ${word.singular}`).join(' · ')
                    }
                >
                    {!done.words && (
                        <Link
                            to="/settings"
                            search={{ selectedTab: 'naming' } as never}
                            onClick={() => rememberSuggestedWords(kind)}
                            className="text-caption font-medium text-primary-500 hover:underline"
                        >
                            {t('words.open')}
                        </Link>
                    )}
                </Step>
                <Step done={done.ask} title={t('ask.title')} text={t('ask.text')}>
                    <div className="flex items-center gap-2">
                        <Label htmlFor="admission-setup-ask" className="sr-only">
                            {t('ask.title')}
                        </Label>
                        <Switch
                            id="admission-setup-ask"
                            checked={setup.ask_every_lead}
                            onCheckedChange={(ask_every_lead) => onChange({ ask_every_lead })}
                        />
                    </div>
                </Step>
            </ul>
            {leadsToAsk && (
                <div className="border-t border-neutral-100 px-4 py-2">{leadsToAsk}</div>
            )}
        </section>
    );
}

function Step({
    done,
    title,
    text,
    children,
}: {
    done: boolean;
    title: string;
    text: string;
    children?: React.ReactNode;
}) {
    return (
        <li className="flex flex-wrap items-center gap-3 px-4 py-3">
            {done ? (
                <CheckCircle size={20} weight="fill" className="shrink-0 text-success-500" />
            ) : (
                <Circle size={20} className="shrink-0 text-neutral-300" />
            )}
            <div className="min-w-0 flex-1">
                <p className="text-body font-medium text-neutral-900">{title}</p>
                {text && <p className="text-caption text-neutral-500">{text}</p>}
            </div>
            <div className="shrink-0">{children}</div>
        </li>
    );
}
