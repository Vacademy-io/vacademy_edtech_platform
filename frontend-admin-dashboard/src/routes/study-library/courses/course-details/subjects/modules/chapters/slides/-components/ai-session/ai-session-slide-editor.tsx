import { useMemo, useRef, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
    CaretDown,
    CaretUp,
    ChalkboardTeacher,
    ChatText,
    Lightbulb,
    MaskHappy,
    Microphone,
    Briefcase,
    SealQuestion,
    UserFocus,
    type Icon,
} from '@phosphor-icons/react';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { Input } from '@/components/ui/input';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { cn } from '@/lib/utils';
import { getTutorOptions, type TutorLanguage } from '@/services/tutor';
import { SpokenField, appendSpoken } from '@/components/shared/SpokenField';
import type { Slide } from '../../-hooks/use-slides';
import { useContentStore } from '../../-stores/chapter-sidebar-store';
import { ActivityShell } from '../activity/activity-shell';
import { storedActivityJson, useSyncActivityDraft } from '../activity/use-sync-activity-draft';
import {
    AI_SESSION_ATTEMPT_CHOICES,
    AI_SESSION_EXPERIENCES,
    AI_SESSION_LIMITS,
    AI_SESSION_MINUTE_CHOICES,
    AI_SESSION_MODES,
    TUTOR_LANGUAGES,
    aiSessionCreditEstimate,
    aiSessionMinuteRate,
    aiSessionProblems,
    formatCredits,
    parseAiSessionConfig,
    serializeAiSessionConfig,
    type AiSessionConfig,
    type AiSessionExperience,
    type AiSessionMode,
} from './ai-session-types';
import { AiSessionBuildStrip } from './ai-session-build-strip';
import { AiSessionResultsPanel } from './ai-session-results';

const MODE_ICONS: Record<AiSessionMode, Icon> = {
    teach: ChalkboardTeacher,
    quiz: SealQuestion,
    interview: Briefcase,
    roleplay: MaskHappy,
    explain: Lightbulb,
};

const EXPERIENCE_ICONS: Record<AiSessionExperience, Icon> = {
    text: ChatText,
    voice: Microphone,
    avatar: UserFocus,
};

/**
 * AI session slide: the teacher describes a session (lesson, oral quiz, mock interview,
 * role-play or explain-it-back) and the AI tutor runs it with each learner. The config is
 * JSON in `document_slide.data`; the slide header's Save Draft / Publish persist it.
 */
/** The spoken fields' label, matching the `Label` used by the fields around them. */
const SPOKEN_LABEL = 'text-sm font-medium leading-none';
/** Radix Select cannot carry an empty value: this means "pick one for me". */
const AUTO_AVATAR = '__auto__';

export function AiSessionSlideEditor({ slide, isEditable }: { slide: Slide; isEditable: boolean }) {
    const { t } = useTranslation('slideAiSession');
    const [initialJson] = useState(() =>
        isEditable
            ? storedActivityJson(slide)
            : slide.document_slide?.published_data || storedActivityJson(slide)
    );
    const [config, setConfig] = useState<AiSessionConfig>(() => parseAiSessionConfig(initialJson));
    // What is in the boxes NOW: a recording finishes seconds after it starts,
    // and the admin may have typed in between.
    const latest = useRef(config);
    latest.current = config;
    const [userEdited, setUserEdited] = useState(false);
    const [materialOpen, setMaterialOpen] = useState(() => config.material.trim().length > 0);
    const json = useMemo(() => serializeAiSessionConfig(config), [config]);
    useSyncActivityDraft(slide.id, json, userEdited, initialJson);

    const storeSlide = useContentStore((s) => s.items.find((i) => i.id === slide.id));
    const slideStatus = storeSlide?.status ?? slide.status;
    const unsaved = userEdited && storedActivityJson(storeSlide) !== json;
    // The build reads the published copy: use its language, and flag what it would miss.
    const publishedConfig = useMemo(
        () =>
            storeSlide?.document_slide?.published_data
                ? parseAiSessionConfig(storeSlide.document_slide.published_data)
                : null,
        [storeSlide?.document_slide?.published_data]
    );

    const options = useQuery({
        queryKey: ['tutor-options'],
        queryFn: getTutorOptions,
        staleTime: 10 * 60_000,
        retry: false,
    });
    const fees = options.data?.fees ?? null;
    const avatarAvailable = options.data?.avatar_available === true;
    const readyAvatars = (options.data?.avatars ?? []).filter(
        (a) => a.status === 'ready' && !!a.external_id
    );

    const edit = (patch: Partial<AiSessionConfig>) => {
        setUserEdited(true);
        setConfig((c) => ({ ...c, ...patch }));
    };

    const problems = aiSessionProblems(config);
    const estimate = aiSessionCreditEstimate(config, fees);
    // Keep a saved choice visible even when it is no longer on offer.
    const experiences = AI_SESSION_EXPERIENCES.filter(
        (e) => e !== 'avatar' || avatarAvailable || config.experience === 'avatar'
    );
    const minuteChoices = withCurrent(AI_SESSION_MINUTE_CHOICES, config.max_minutes);
    const attemptChoices = withCurrent(AI_SESSION_ATTEMPT_CHOICES, config.max_attempts);

    const setup = (
        <div className="space-y-5">
            {isEditable && (
                <AiSessionBuildStrip
                    slideId={slide.id}
                    slideStatus={slideStatus}
                    hasUnpublishedChanges={unsaved || slideStatus === 'UNSYNC'}
                    language={(publishedConfig ?? config).language}
                />
            )}
            <fieldset disabled={!isEditable} className="space-y-6">
                <Section title={t('mode.heading')}>
                    <div
                        role="radiogroup"
                        aria-label={t('mode.heading')}
                        className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3"
                    >
                        {AI_SESSION_MODES.map((mode) => (
                            <ChoiceCard
                                key={mode}
                                icon={MODE_ICONS[mode]}
                                label={t(`mode.${mode}.label`)}
                                description={t(`mode.${mode}.description`)}
                                selected={config.mode === mode}
                                onSelect={() => edit({ mode })}
                            />
                        ))}
                    </div>
                </Section>

                <div className="space-y-4">
                    {/* Speak the brief: the words are added after what is already typed. */}
                    <SpokenField
                        label={t('brief.label')}
                        htmlFor="ai-session-brief"
                        labelClassName={SPOKEN_LABEL}
                        hint={<span id="ai-session-brief-hint">{t('brief.hint')}</span>}
                        onSpoken={(text) =>
                            edit({
                                brief: appendSpoken(latest.current.brief, text).slice(
                                    0,
                                    AI_SESSION_LIMITS.briefMax
                                ),
                            })
                        }
                    >
                        <Textarea
                            id="ai-session-brief"
                            value={config.brief}
                            maxLength={AI_SESSION_LIMITS.briefMax}
                            rows={5}
                            placeholder={t(`mode.${config.mode}.placeholder`)}
                            aria-describedby="ai-session-brief-hint"
                            onChange={(e) => edit({ brief: e.target.value })}
                        />
                    </SpokenField>
                    <div className="space-y-1.5">
                        <Label htmlFor="ai-session-level">{t('brief.level')}</Label>
                        <Input
                            id="ai-session-level"
                            value={config.level}
                            maxLength={AI_SESSION_LIMITS.levelMax}
                            placeholder={t('brief.levelPlaceholder')}
                            onChange={(e) => edit({ level: e.target.value })}
                        />
                    </div>
                    <Collapsible open={materialOpen} onOpenChange={setMaterialOpen}>
                        <CollapsibleTrigger className="flex items-center gap-1 rounded-sm text-body font-medium text-primary-500 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300">
                            {materialOpen ? (
                                <CaretUp size={14} aria-hidden />
                            ) : (
                                <CaretDown size={14} aria-hidden />
                            )}
                            {materialOpen ? t('brief.materialHide') : t('brief.materialShow')}
                        </CollapsibleTrigger>
                        <CollapsibleContent className="mt-2">
                            <SpokenField
                                label={t('brief.material')}
                                htmlFor="ai-session-material"
                                labelClassName={SPOKEN_LABEL}
                                hint={
                                    <span className="tabular-nums">
                                        {t('brief.materialHint', {
                                            count: config.material.length,
                                            max: AI_SESSION_LIMITS.materialMax,
                                        })}
                                    </span>
                                }
                                onSpoken={(text) =>
                                    edit({
                                        material: appendSpoken(
                                            latest.current.material,
                                            text
                                        ).slice(0, AI_SESSION_LIMITS.materialMax),
                                    })
                                }
                            >
                                <Textarea
                                    id="ai-session-material"
                                    value={config.material}
                                    maxLength={AI_SESSION_LIMITS.materialMax}
                                    rows={8}
                                    placeholder={t('brief.materialPlaceholder')}
                                    onChange={(e) => edit({ material: e.target.value })}
                                />
                            </SpokenField>
                        </CollapsibleContent>
                    </Collapsible>
                </div>

                <div className="space-y-1.5 sm:max-w-xs">
                    <span className="text-sm font-medium text-neutral-900">
                        {t('language.label')}
                    </span>
                    <Select
                        value={config.language}
                        onValueChange={(v) => edit({ language: v as TutorLanguage })}
                    >
                        <SelectTrigger aria-label={t('language.label')}>
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            {TUTOR_LANGUAGES.map((lang) => (
                                <SelectItem key={lang} value={lang}>
                                    {t(`language.${lang}`)}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>

                <Section title={t('experience.heading')}>
                    <div
                        role="radiogroup"
                        aria-label={t('experience.heading')}
                        className="grid gap-2 sm:grid-cols-3"
                    >
                        {experiences.map((experience) => {
                            const rate = aiSessionMinuteRate(experience, fees);
                            return (
                                <ChoiceCard
                                    key={experience}
                                    icon={EXPERIENCE_ICONS[experience]}
                                    label={t(`experience.${experience}.label`)}
                                    description={t(`experience.${experience}.description`)}
                                    note={
                                        experience === 'text'
                                            ? t('experience.noCharge')
                                            : rate > 0
                                              ? t('experience.rate', {
                                                    credits: formatCredits(rate),
                                                })
                                              : undefined
                                    }
                                    selected={config.experience === experience}
                                    onSelect={() => edit({ experience })}
                                />
                            );
                        })}
                    </div>
                    {/* The session's own teacher: without this the animated teacher
                        depended on a course setting most courses never fill in. */}
                    <div className="mt-4 grid gap-4 sm:grid-cols-2">
                        <div className="space-y-1.5">
                            <Label htmlFor="ai-session-teacher">{t('teacher.name')}</Label>
                            <Input
                                id="ai-session-teacher"
                                value={config.teacher_name}
                                maxLength={60}
                                placeholder={t('teacher.namePlaceholder')}
                                onChange={(e) => edit({ teacher_name: e.target.value })}
                            />
                        </div>
                        {config.experience === 'avatar' && (
                            <div className="space-y-1.5">
                                <span className="text-sm font-medium text-neutral-900">
                                    {t('teacher.avatar')}
                                </span>
                                <Select
                                    value={config.avatar_id || AUTO_AVATAR}
                                    onValueChange={(v) =>
                                        edit({ avatar_id: v === AUTO_AVATAR ? '' : v })
                                    }
                                >
                                    <SelectTrigger aria-label={t('teacher.avatar')}>
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value={AUTO_AVATAR}>
                                            {t('teacher.avatarAuto')}
                                        </SelectItem>
                                        {readyAvatars.map((a) => (
                                            <SelectItem key={a.id} value={a.external_id as string}>
                                                {a.display_name}
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                                <p className="text-caption text-neutral-500">
                                    {readyAvatars.length
                                        ? t('teacher.avatarHint')
                                        : t('teacher.avatarNone')}
                                </p>
                            </div>
                        )}
                    </div>
                </Section>

                <Section title={t('limits.heading')}>
                    <div className="grid gap-4 sm:grid-cols-2">
                        <div className="space-y-1.5">
                            <span className="text-sm font-medium text-neutral-900">
                                {t('limits.minutes')}
                            </span>
                            <Select
                                value={String(config.max_minutes)}
                                onValueChange={(v) => edit({ max_minutes: Number(v) })}
                            >
                                <SelectTrigger aria-label={t('limits.minutes')}>
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    {minuteChoices.map((n) => (
                                        <SelectItem key={n} value={String(n)}>
                                            {t('limits.minutesOption', { count: n })}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                        <div className="space-y-1.5">
                            <span className="text-sm font-medium text-neutral-900">
                                {t('limits.attempts')}
                            </span>
                            <Select
                                value={String(config.max_attempts)}
                                onValueChange={(v) => edit({ max_attempts: Number(v) })}
                            >
                                <SelectTrigger aria-label={t('limits.attempts')}>
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    {attemptChoices.map((n) => (
                                        <SelectItem key={n} value={String(n)}>
                                            {n === 0
                                                ? t('limits.unlimited')
                                                : t('limits.attemptsOption', { count: n })}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                    </div>
                    {config.experience === 'text' ? (
                        <p className="text-caption text-neutral-600">{t('limits.estimateNone')}</p>
                    ) : (
                        estimate.credits != null && (
                            <p className="text-caption text-neutral-600">
                                {t(
                                    estimate.per === 'learner'
                                        ? 'limits.estimateLearner'
                                        : 'limits.estimateAttempt',
                                    { credits: formatCredits(estimate.credits) }
                                )}
                            </p>
                        )
                    )}
                </Section>

                <Section title={t('scoring.heading')}>
                    <div className="flex items-center gap-3">
                        <Switch
                            id="ai-session-scored"
                            checked={config.scored}
                            onCheckedChange={(scored) => edit({ scored })}
                        />
                        <Label htmlFor="ai-session-scored">{t('scoring.scored')}</Label>
                    </div>
                    {config.scored ? (
                        <div className="space-y-1.5 sm:max-w-xs">
                            <Label htmlFor="ai-session-pass-mark">{t('scoring.passMark')}</Label>
                            <Input
                                id="ai-session-pass-mark"
                                type="number"
                                inputMode="numeric"
                                min={1}
                                max={100}
                                value={config.pass_mark}
                                onChange={(e) => {
                                    const n = Math.round(Number(e.target.value));
                                    if (!Number.isFinite(n)) return;
                                    edit({ pass_mark: Math.min(100, Math.max(1, n)) });
                                }}
                            />
                        </div>
                    ) : (
                        <p className="text-caption text-neutral-600">{t('scoring.practice')}</p>
                    )}
                    <div className="flex items-center gap-3">
                        <Switch
                            id="ai-session-camera"
                            checked={config.camera}
                            onCheckedChange={(camera) => edit({ camera })}
                        />
                        <Label htmlFor="ai-session-camera">{t('camera.label')}</Label>
                    </div>
                </Section>

                {problems.length > 0 && (
                    <ul className="space-y-1 rounded-md border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                        {problems.map((p) => (
                            <li key={p}>{t(p)}</li>
                        ))}
                    </ul>
                )}
            </fieldset>
        </div>
    );

    return (
        <ActivityShell
            slideId={slide.id}
            icon={<ChalkboardTeacher size={20} weight="duotone" aria-hidden />}
            title={t('title')}
            json={json}
            userEdited={userEdited}
            isEditable={isEditable}
            setup={setup}
            results={<AiSessionResultsPanel slideId={slide.id} />}
            resultsLabel={t('results.tab')}
        />
    );
}

/** The fixed choices plus the saved value when it is not one of them, in order. */
function withCurrent(choices: readonly number[], current: number): number[] {
    return choices.includes(current) ? [...choices] : [...choices, current].sort((a, b) => a - b);
}

function Section({ title, children }: { title: string; children: ReactNode }) {
    return (
        <div className="space-y-3">
            <h3 className="text-sm font-medium text-neutral-900">{title}</h3>
            {children}
        </div>
    );
}

function ChoiceCard({
    icon: IconComponent,
    label,
    description,
    note,
    selected,
    onSelect,
}: {
    icon: Icon;
    label: string;
    description: string;
    note?: string;
    selected: boolean;
    onSelect: () => void;
}) {
    return (
        <button
            type="button"
            role="radio"
            aria-checked={selected}
            onClick={onSelect}
            className={cn(
                'flex items-start gap-3 rounded-lg border p-3 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 disabled:cursor-not-allowed disabled:opacity-70',
                selected
                    ? 'border-primary-500 bg-primary-50'
                    : 'border-neutral-200 bg-white hover:bg-neutral-50'
            )}
        >
            <IconComponent
                size={20}
                aria-hidden
                className={cn('mt-0.5 shrink-0', selected ? 'text-primary-500' : 'text-neutral-500')}
            />
            <span className="min-w-0 space-y-0.5">
                <span className="block text-body font-medium text-neutral-900">{label}</span>
                <span className="block text-caption text-neutral-600">{description}</span>
                {note && (
                    <span className="block text-caption font-medium text-neutral-700">{note}</span>
                )}
            </span>
        </button>
    );
}
