import {
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
    type ChangeEvent,
    type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import { useRouter } from '@tanstack/react-router';
import { toast } from 'sonner';
import { CaretDown, Copy, Play, Strategy, UploadSimple } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { UploadFileInS3 } from '@/services/upload_file';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getUserId } from '@/utils/userDetails';
import { useSlidesMutations, type Slide } from '../../-hooks/use-slides';
import { useContentStore } from '../../-stores/chapter-sidebar-store';
import {
    SIMULATION_DOC_TYPE,
    SIMULATION_LIMITS,
    hasCharset,
    isSimulationFileId,
    pageReportsSteps,
    parseSimulation,
    readPackageDescriptor,
    refusalMessage,
    serializeSimulation,
    simulationEditKey,
    simulationProblems,
    simulationReviewState,
    withPackage,
    withStoredRecord,
    type SimulationManifest,
    type SimulationMode,
    type SimulationReview,
} from './activity-types';
import { ActivityShell } from './activity-shell';
import { SIMULATION_PAGE_GUIDE } from './simulation-page-guide';
import { SimulationPreview, simulationPageUrl } from './simulation-preview';
import { SimulationRecordPanel } from './simulation-record-panel';
import { storedActivityJson, useSyncActivityDraft } from './use-sync-activity-draft';

const MODES: SimulationMode[] = ['PRACTICE', 'ASSESSMENT'];

/**
 * Simulation slide: a page made elsewhere and uploaded here, how learners use it (practice
 * or assessment), and who signed it off. The header saves it like the other JSON kinds; only
 * recording a sign-off saves by itself, because the server stamps it at that moment.
 */
export function SimulationSlideEditor({
    slide,
    isEditable,
    canGiveBack = isEditable,
}: {
    slide: Slide;
    isEditable: boolean;
    /** Whether an attempt can be given back to a learner in Results. Not an edit of the slide. */
    canGiveBack?: boolean;
}) {
    const { t, i18n } = useTranslation('slideActivity');
    const lang = i18n.resolvedLanguage || 'en';
    const [initialJson] = useState(() =>
        isEditable
            ? storedActivityJson(slide)
            : slide.document_slide?.published_data || storedActivityJson(slide)
    );
    const [data, setData] = useState<SimulationManifest>(() => parseSimulation(initialJson));
    const [userEdited, setUserEdited] = useState(false);
    const [uploading, setUploading] = useState(false);
    const [uploadNotes, setUploadNotes] = useState<string[]>([]);
    const [previewing, setPreviewing] = useState(false);
    const [saving, setSaving] = useState(false);
    const fileRef = useRef<HTMLInputElement>(null);
    const mounted = useRef(true);
    useEffect(() => {
        mounted.current = true;
        return () => {
            mounted.current = false;
        };
    }, []);

    // The server keeps its own copy of the manifest and owns the sign-off record in it, so
    // the record shown here always comes from the last copy the server sent back.
    const storedJson = useContentStore(
        (s) => storedActivityJson(s.items.find((i) => i.id === slide.id)) || initialJson
    );
    const manifest = useMemo(
        () => (isEditable ? withStoredRecord(data, parseSimulation(storedJson)) : data),
        [data, storedJson, isEditable]
    );
    const json = useMemo(() => serializeSimulation(manifest), [manifest]);
    const unsaved = userEdited && simulationEditKey(storedJson) !== simulationEditKey(json);
    useSyncActivityDraft(slide.id, json, userEdited, initialJson, simulationEditKey);
    const recordSignOff = useRecordSignOff(slide);

    const edit = (patch: Partial<SimulationManifest>) => {
        setUserEdited(true);
        setData((d) => ({ ...d, ...patch }));
    };
    const editReview = (patch: Partial<SimulationReview>) => {
        setUserEdited(true);
        setData((d) => ({ ...d, review: { ...d.review, ...patch } }));
    };

    const onFile = async (e: ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        e.target.value = '';
        if (!file) return;
        if (!/\.html?$/i.test(file.name)) {
            toast.error(t('simulation.package.notHtml'));
            return;
        }
        if (file.size > SIMULATION_LIMITS.maxBytes) {
            toast.error(t('simulation.package.tooBig'));
            return;
        }
        setUploading(true);
        try {
            const text = await file.text();
            const descriptor = readPackageDescriptor(text);
            const fileId = await uploadPage(file);
            if (!mounted.current) {
                // The teacher moved to another slide meanwhile: the page has nowhere to go.
                toast.warning(t('simulation.package.leftDuringUpload'));
                return;
            }
            setUserEdited(true);
            setData((d) =>
                withPackage(
                    d,
                    descriptor,
                    {
                        file_id: fileId,
                        file_name: file.name,
                        bytes: file.size,
                        reports_steps: pageReportsSteps(text),
                    },
                    new Date().toISOString()
                )
            );
            const notes: string[] = [];
            if (descriptor.found !== 'ok')
                notes.push(t(`simulation.package.description.${descriptor.found}`));
            if (descriptor.skippedParts > 0)
                notes.push(t('simulation.package.skipped', { n: descriptor.skippedParts }));
            if (!hasCharset(text)) notes.push(t('simulation.package.noCharset'));
            setUploadNotes(notes);
        } catch (error) {
            console.error('Error uploading a simulation page:', error);
            toast.error(t('simulation.package.uploadFailed'));
        } finally {
            if (mounted.current) setUploading(false);
        }
    };

    const onRecord = async () => {
        setSaving(true);
        try {
            await recordSignOff(serializeSimulation(manifest, { confirm: true }));
            toast.success(t('simulation.review.saved'));
        } catch (error) {
            console.error('Error recording a simulation sign-off:', error);
            toast.error(refusalMessage(error) ?? t('simulation.review.failed'));
        } finally {
            setSaving(false);
        }
    };

    const onCopyGuide = async () => {
        try {
            await navigator.clipboard.writeText(SIMULATION_PAGE_GUIDE);
            toast.success(t('simulation.guide.copied'));
        } catch {
            toast.error(t('simulation.guide.copyFailed'));
        }
    };

    const closePreview = useCallback(() => setPreviewing(false), []);

    const pkg = manifest.package;
    const review = manifest.review;
    const reviewState = simulationReviewState(manifest);
    const slow = !!pkg && pkg.bytes > SIMULATION_LIMITS.slowBytes;
    const warnings = [
        ...simulationProblems(manifest).map((key) => t(key)),
        ...(slow ? [t('simulation.package.slow')] : []),
        ...uploadNotes,
    ];
    const recordedOn = new Date(review.recorded_at);
    const recordedText = Number.isNaN(recordedOn.getTime())
        ? ''
        : recordedOn.toLocaleString(lang, { dateStyle: 'medium', timeStyle: 'short' });
    const sizeText = (pkg ? Math.max(0.1, pkg.bytes / (1024 * 1024)) : 0).toLocaleString(lang, {
        maximumFractionDigits: 1,
    });

    const setup = (
        <div className="space-y-4">
            <Section title={t('simulation.package.heading')}>
                {pkg ? (
                    <div className="space-y-2">
                        <p className="break-words text-body font-semibold text-neutral-900">
                            {manifest.name}
                        </p>
                        {manifest.summary && (
                            <p className="break-words text-body text-neutral-700">
                                {manifest.summary}
                            </p>
                        )}
                        <p className="break-words text-caption text-neutral-600">
                            {[
                                pkg.file_name,
                                t('simulation.package.version', { version: pkg.version }),
                                t('simulation.package.size', { n: sizeText }),
                                manifest.minutes
                                    ? t('simulation.package.minutes', { n: manifest.minutes })
                                    : '',
                                pkg.reports_steps
                                    ? t('simulation.package.reports')
                                    : t('simulation.package.silent'),
                            ]
                                .filter(Boolean)
                                .join(' · ')}
                        </p>
                        <p className="text-caption text-neutral-600">
                            {manifest.parts.length > 0
                                ? t('simulation.package.parts', { n: manifest.parts.length })
                                : t('simulation.package.noParts')}
                        </p>
                        {manifest.parts.length > 0 && (
                            <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                                {manifest.parts.map((p) => (
                                    <li
                                        key={p.id}
                                        className="break-words px-3 py-2 text-body text-neutral-900"
                                    >
                                        {p.label || p.id}
                                    </li>
                                ))}
                            </ul>
                        )}
                    </div>
                ) : (
                    <p className="text-body text-neutral-600">{t('simulation.package.empty')}</p>
                )}
                {isEditable && warnings.length > 0 && (
                    <ul className="space-y-1 rounded-md border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                        {warnings.map((w) => (
                            <li key={w}>{w}</li>
                        ))}
                    </ul>
                )}
                <div className="flex flex-wrap items-center gap-2">
                    {isEditable && (
                        <>
                            <MyButton
                                type="button"
                                buttonType={pkg ? 'secondary' : 'primary'}
                                scale="medium"
                                disabled={uploading || saving}
                                onClick={() => fileRef.current?.click()}
                            >
                                <UploadSimple size={16} aria-hidden />
                                {uploading
                                    ? t('simulation.package.uploading')
                                    : pkg
                                      ? t('simulation.package.replace')
                                      : t('simulation.package.choose')}
                            </MyButton>
                            <input
                                ref={fileRef}
                                type="file"
                                accept=".html,.htm,text/html"
                                aria-label={t('simulation.package.choose')}
                                className="hidden"
                                onChange={(e) => void onFile(e)}
                            />
                        </>
                    )}
                    {pkg && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            disabled={uploading}
                            onClick={() => setPreviewing(true)}
                        >
                            <Play size={16} aria-hidden /> {t('simulation.preview.open')}
                        </MyButton>
                    )}
                </div>
                {isEditable && (
                    <p className="text-caption text-neutral-500">{t('simulation.package.hint')}</p>
                )}
            </Section>

            <Section title={t('simulation.use.heading')} disabled={!isEditable}>
                <RadioGroup
                    aria-label={t('simulation.use.heading')}
                    value={manifest.mode}
                    onValueChange={(mode) => edit({ mode: mode as SimulationMode })}
                    className="gap-3"
                >
                    {MODES.map((mode) => (
                        <div key={mode} className="flex items-start gap-3">
                            <RadioGroupItem
                                value={mode}
                                id={`simulation-mode-${mode}`}
                                className="mt-1"
                            />
                            <Label
                                htmlFor={`simulation-mode-${mode}`}
                                className="flex flex-col gap-1 font-normal"
                            >
                                <span className="text-body font-semibold text-neutral-900">
                                    {t(`simulation.use.mode.${mode}`)}
                                </span>
                                <span className="text-caption text-neutral-600">
                                    {t(`simulation.use.modeHint.${mode}`)}
                                </span>
                            </Label>
                        </div>
                    ))}
                </RadioGroup>
                {manifest.mode === 'ASSESSMENT' && (
                    <div className="space-y-2">
                        <Label htmlFor="simulation-attempts">
                            {manifest.parts.length > 0
                                ? t('simulation.use.attemptsPerPart')
                                : t('simulation.use.attemptsWhole')}
                        </Label>
                        <Select
                            value={String(manifest.max_attempts)}
                            onValueChange={(v) => edit({ max_attempts: Number(v) })}
                        >
                            <SelectTrigger id="simulation-attempts" className="h-9 w-full sm:w-64">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="0">{t('simulation.use.noLimit')}</SelectItem>
                                {Array.from({ length: SIMULATION_LIMITS.maxAttempts }, (_, i) => (
                                    <SelectItem key={i + 1} value={String(i + 1)}>
                                        {(i + 1).toLocaleString(lang)}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                        <p className="text-caption text-neutral-600">
                            {t('simulation.use.browserNote')}
                        </p>
                        <p className="text-caption text-neutral-600">
                            {t('simulation.use.startNote')}
                        </p>
                    </div>
                )}
            </Section>

            <Section title={t('simulation.review.heading')} disabled={!isEditable || saving}>
                <p className="text-caption text-neutral-600">{t('simulation.review.hint')}</p>
                <div className="grid gap-4 sm:grid-cols-2">
                    <div className="space-y-2">
                        <Label htmlFor="simulation-review-name">
                            {t('simulation.review.name')}
                        </Label>
                        <Input
                            id="simulation-review-name"
                            value={review.name}
                            maxLength={SIMULATION_LIMITS.reviewNameMax}
                            onChange={(e) => editReview({ name: e.target.value })}
                        />
                    </div>
                    <div className="space-y-2">
                        <Label htmlFor="simulation-review-role">
                            {t('simulation.review.role')}
                        </Label>
                        <Input
                            id="simulation-review-role"
                            value={review.role}
                            maxLength={SIMULATION_LIMITS.reviewRoleMax}
                            placeholder={t('simulation.review.rolePlaceholder')}
                            onChange={(e) => editReview({ role: e.target.value })}
                        />
                    </div>
                    <div className="space-y-2">
                        <Label htmlFor="simulation-review-date">
                            {t('simulation.review.date')}
                        </Label>
                        <Input
                            id="simulation-review-date"
                            type="date"
                            value={review.reviewed_on}
                            onChange={(e) => editReview({ reviewed_on: e.target.value })}
                        />
                    </div>
                    <div className="flex items-center gap-3 sm:self-end">
                        <Switch
                            id="simulation-review-show"
                            checked={review.show_to_learners}
                            onCheckedChange={(on) => editReview({ show_to_learners: on })}
                        />
                        <Label htmlFor="simulation-review-show">
                            {t('simulation.review.show')}
                        </Label>
                    </div>
                </div>
                <p
                    role="status"
                    className={`text-body ${
                        reviewState === 'RECORDED'
                            ? 'text-success-700'
                            : reviewState === 'STALE'
                              ? 'text-warning-700'
                              : 'text-neutral-600'
                    }`}
                >
                    {reviewState === 'RECORDED'
                        ? t('simulation.review.recorded', {
                              version: review.version,
                              by: review.recorded_by_name || t('simulation.review.staff'),
                              when: recordedText,
                          })
                        : reviewState === 'STALE'
                          ? t('simulation.review.stale', { version: review.version })
                          : t('simulation.review.none')}
                </p>
                {isEditable && pkg && reviewState !== 'RECORDED' && (
                    <div className="space-y-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            disabled={!review.name.trim() || uploading || saving}
                            onClick={() => void onRecord()}
                        >
                            {saving
                                ? t('simulation.review.saving')
                                : t('simulation.review.record', { version: pkg.version })}
                        </MyButton>
                        <p className="text-caption text-neutral-500">
                            {t('simulation.review.recordHint')}
                        </p>
                    </div>
                )}
            </Section>

            {isEditable && (
                <Collapsible className="rounded-lg border border-border bg-card p-4">
                    <CollapsibleTrigger className="group flex w-full items-center justify-between gap-2 text-start text-subtitle font-semibold text-neutral-700">
                        {t('simulation.guide.heading')}
                        <CaretDown
                            size={16}
                            aria-hidden
                            className="shrink-0 transition-transform group-data-[state=open]:rotate-180"
                        />
                    </CollapsibleTrigger>
                    <CollapsibleContent className="space-y-3 pt-3">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <p className="text-caption text-neutral-600">
                                {t('simulation.guide.hint')}
                            </p>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => void onCopyGuide()}
                            >
                                <Copy size={14} aria-hidden /> {t('simulation.guide.copy')}
                            </MyButton>
                        </div>
                        <pre
                            dir="ltr"
                            className="max-h-96 overflow-auto whitespace-pre-wrap break-words rounded-md border border-neutral-200 bg-neutral-50 p-3 text-caption text-neutral-700"
                        >
                            {SIMULATION_PAGE_GUIDE}
                        </pre>
                    </CollapsibleContent>
                </Collapsible>
            )}
        </div>
    );

    return (
        <>
            <ActivityShell
                slideId={slide.id}
                icon={<Strategy size={20} weight="duotone" aria-hidden />}
                title={t('simulation.title')}
                json={json}
                userEdited={unsaved}
                isEditable={isEditable}
                setup={setup}
                results={
                    <SimulationRecordPanel
                        slideId={slide.id}
                        defaultOpen
                        canGiveBack={canGiveBack}
                    />
                }
                resultsLabel={t('tabs.results')}
                resultsInView
            />
            {previewing && pkg && <SimulationPreview manifest={manifest} onClose={closePreview} />}
        </>
    );
}

function Section({
    title,
    disabled = false,
    children,
}: {
    title: string;
    disabled?: boolean;
    children: ReactNode;
}) {
    return (
        <section className="rounded-lg border border-border bg-card p-4">
            <h3 className="mb-3 text-subtitle font-semibold text-neutral-700">{title}</h3>
            <fieldset disabled={disabled} className="space-y-3">
                {children}
            </fieldset>
        </section>
    );
}

/** Stores the page and returns its file id once the page has an address learners can open. */
async function uploadPage(file: File): Promise<string> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) throw new Error('No institute selected');
    // Stored under the type the browser reports, which is empty for .html on some systems;
    // the page would then download instead of opening.
    const page = new File([file], file.name, { type: 'text/html' });
    const fileId = await UploadFileInS3(
        page,
        undefined,
        getUserId(),
        'COURSE_BUILDER',
        instituteId
    );
    if (!isSimulationFileId(fileId)) throw new Error('The upload returned no file id');
    // Asking for the address makes the public copy.
    await simulationPageUrl(fileId);
    return fileId;
}

/** Saves the manifest as a draft, the way the header's Save Draft does. */
function useRecordSignOff(slide: Slide) {
    const router = useRouter();
    const { getPackageSessionId } = useInstituteDetailsStore();
    const { courseId, levelId, chapterId, moduleId, subjectId, sessionId } =
        router.state.location.search;
    const { addUpdateDocumentSlide } = useSlidesMutations(
        chapterId || '',
        moduleId || '',
        subjectId || '',
        getPackageSessionId({
            courseId: courseId || '',
            levelId: levelId || '',
            sessionId: sessionId || '',
        }) || ''
    );
    return async (data: string) => {
        const { activeItem, items } = useContentStore.getState();
        // The slide as it is now: it may have been renamed or published since it was opened.
        const now =
            activeItem?.id === slide.id
                ? activeItem
                : items.find((i) => i.id === slide.id) ?? slide;
        await addUpdateDocumentSlide({
            id: now.id,
            title: now.title || '',
            image_file_id: now.image_file_id || '',
            description: now.description || '',
            slide_order: null,
            document_slide: {
                id: now.document_slide?.id || '',
                type: SIMULATION_DOC_TYPE,
                data,
                title: now.document_slide?.title || '',
                cover_file_id: now.document_slide?.cover_file_id || '',
                total_pages: 1,
                published_data: null,
                published_document_total_pages: 1,
            },
            status: now.status === 'PUBLISHED' || now.status === 'UNSYNC' ? 'UNSYNC' : 'DRAFT',
            new_slide: false,
            notify: false,
        });
    };
}
