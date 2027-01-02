import { useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { CheckCircle, CircleNotch, Hammer, Info, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import {
    newCompileRunId,
    recompileTutorSlide,
    type TutorCompileEvent,
    type TutorLanguage,
} from '@/services/tutor';
import { aiSessionReportKey, useAiSessionReport } from './use-ai-session-report';

type Tone = 'neutral' | 'success' | 'warning' | 'danger';

/**
 * Build status of an AI session slide and the Build / Rebuild button. Building turns the
 * published config into the session plan learners run (the same compile a tutor lesson
 * uses), so it needs a published slide and spends AI credits.
 */
export function AiSessionBuildStrip({
    slideId,
    slideStatus,
    hasUnpublishedChanges,
    language,
}: {
    slideId: string;
    /** Slide status from the chapter store: DRAFT, PUBLISHED or UNSYNC. */
    slideStatus: string | undefined;
    /** Edits not saved, or saved but not published: the build would not include them. */
    hasUnpublishedChanges: boolean;
    language: TutorLanguage;
}) {
    const { t } = useTranslation('slideAiSession');
    const queryClient = useQueryClient();
    const report = useAiSessionReport(slideId);
    const [building, setBuilding] = useState(false);
    const [progress, setProgress] = useState('');
    const [buildError, setBuildError] = useState('');
    const abortRef = useRef<AbortController | null>(null);

    // Leaving the slide stops watching the stream; the server finishes the build itself.
    useEffect(() => () => abortRef.current?.abort(), []);

    const published = slideStatus === 'PUBLISHED' || slideStatus === 'UNSYNC';
    const planStatus = report.data?.plan_status ?? null;

    const onEvent = (ev: TutorCompileEvent) => {
        switch (ev.type) {
            case 'PLAN_STARTED':
                setProgress(t('build.progress.started'));
                break;
            case 'PLAN_NEEDS_DETAILS':
                setBuildError(t('build.progress.needsDetails'));
                break;
            case 'PLAN_IN_PROGRESS':
                setProgress(t('build.progress.inProgress'));
                break;
            case 'PLAN_ERROR':
            case 'ERROR':
                setBuildError(ev.error || ev.message || t('build.error'));
                break;
            case 'INFO':
                setProgress(ev.message || t('build.progress.working'));
                break;
            default:
                break;
        }
    };

    const build = async () => {
        if (building || !published) return;
        setBuilding(true);
        setBuildError('');
        setProgress(t('build.progress.working'));
        const controller = new AbortController();
        abortRef.current = controller;
        let failed = false;
        try {
            await recompileTutorSlide(
                slideId,
                { language, compile_run_id: newCompileRunId() },
                (ev) => {
                    if (
                        ev.type === 'PLAN_ERROR' ||
                        ev.type === 'ERROR' ||
                        ev.type === 'PLAN_NEEDS_DETAILS'
                    ) {
                        failed = true;
                    }
                    onEvent(ev);
                },
                controller.signal
            );
        } catch (e: unknown) {
            if (e instanceof DOMException && e.name === 'AbortError') return;
            failed = true;
            const message = e instanceof Error && e.message ? e.message : t('build.error');
            setBuildError(message);
            toast.error(message);
        } finally {
            if (abortRef.current === controller) abortRef.current = null;
            if (!controller.signal.aborted) {
                setBuilding(false);
                setProgress('');
                // The report is the source of truth for the outcome.
                await queryClient
                    .invalidateQueries({ queryKey: aiSessionReportKey(slideId) })
                    .catch(() => undefined);
                if (!failed) toast.success(t('build.done'));
            }
        }
    };

    let tone: Tone = 'neutral';
    let text = t('build.notBuilt');
    if (!published) {
        text = t('build.publishFirst');
    } else if (building) {
        text = progress || t('build.building');
    } else if (buildError) {
        tone = 'danger';
        text = buildError;
    } else if (report.isError) {
        tone = 'warning';
        text = t('build.statusError');
    } else if (planStatus === 'READY') {
        tone = 'success';
        text = t('build.ready');
    } else if (planStatus === 'FAILED') {
        tone = 'danger';
        text = report.data?.plan_error || t('build.failed');
    } else if (planStatus === 'STALE') {
        tone = 'warning';
        text = t('build.stale');
    } else if (planStatus === 'COMPILING') {
        text = t('build.compiling');
    }

    const Icon = building
        ? CircleNotch
        : tone === 'success'
          ? CheckCircle
          : tone === 'danger' || tone === 'warning'
            ? WarningCircle
            : Info;

    return (
        <section
            aria-label={t('build.heading')}
            className={cn(
                'flex flex-col gap-3 rounded-lg border p-3 sm:flex-row sm:items-center sm:justify-between',
                tone === 'neutral' && 'border-neutral-200 bg-neutral-50',
                tone === 'success' && 'border-success-200 bg-success-50',
                tone === 'warning' && 'border-warning-200 bg-warning-50',
                tone === 'danger' && 'border-danger-200 bg-danger-50'
            )}
        >
            <div className="flex min-w-0 items-start gap-2" role="status" aria-live="polite">
                <Icon
                    size={18}
                    aria-hidden
                    className={cn(
                        'mt-0.5 shrink-0',
                        building && 'animate-spin',
                        tone === 'neutral' && 'text-neutral-500',
                        tone === 'success' && 'text-success-600',
                        tone === 'warning' && 'text-warning-600',
                        tone === 'danger' && 'text-danger-600'
                    )}
                />
                <div className="min-w-0 space-y-0.5">
                    <p
                        className={cn(
                            'break-words text-body',
                            tone === 'neutral' && 'text-neutral-700',
                            tone === 'success' && 'text-success-700',
                            tone === 'warning' && 'text-warning-700',
                            tone === 'danger' && 'text-danger-700'
                        )}
                    >
                        {text}
                    </p>
                    {published && hasUnpublishedChanges && !building && (
                        <p className="text-caption text-neutral-600">{t('build.unsaved')}</p>
                    )}
                </div>
            </div>
            <div className="flex shrink-0 flex-col items-start gap-1 sm:items-end">
                <MyButton
                    type="button"
                    buttonType={planStatus ? 'secondary' : 'primary'}
                    scale="small"
                    disabled={!published || building || report.isPending}
                    onClick={() => void build()}
                >
                    <Hammer size={14} aria-hidden />
                    {building
                        ? t('build.building')
                        : planStatus
                          ? t('build.rebuild')
                          : t('build.build')}
                </MyButton>
                <span className="text-caption text-neutral-500">{t('build.cost')}</span>
            </div>
        </section>
    );
}
