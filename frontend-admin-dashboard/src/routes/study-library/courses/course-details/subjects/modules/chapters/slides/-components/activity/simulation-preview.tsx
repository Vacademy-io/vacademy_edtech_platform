import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Spinner, WarningCircle, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { getPublicUrl } from '@/services/upload_file';
import {
    SIMULATION_FRAME_NAME,
    isSimulationFileId,
    reportedStepKeys,
    simulationPreviewConfig,
    type SimulationManifest,
} from './activity-types';

/** The page's address, or an error: getPublicUrl answers '' when it could not get one. */
export async function simulationPageUrl(fileId: string): Promise<string> {
    const url = isSimulationFileId(fileId) ? await getPublicUrl(fileId) : '';
    if (typeof url !== 'string' || !/^https?:\/\//.test(url)) {
        throw new Error('The simulation page has no address');
    }
    return url;
}

/**
 * The page full screen, in the same frame learners get, for staff to try. Nothing is
 * recorded: the steps the page reports are only counted, so its author can see they arrive.
 */
export function SimulationPreview({
    manifest,
    onClose,
}: {
    manifest: SimulationManifest;
    onClose: () => void;
}) {
    const { t } = useTranslation('slideActivity');
    const frameRef = useRef<HTMLIFrameElement>(null);
    const stepKeys = useRef<Set<string>>(new Set());
    const [steps, setSteps] = useState(0);
    const [loaded, setLoaded] = useState(false);
    const fileId = manifest.package?.file_id ?? '';
    const page = useQuery({
        queryKey: ['simulation-page-url', fileId],
        queryFn: () => simulationPageUrl(fileId),
        retry: false,
        // A new address would reload the page in the middle of a run.
        staleTime: Infinity,
    });

    const sendConfig = useCallback(() => {
        frameRef.current?.contentWindow?.postMessage(simulationPreviewConfig(manifest), '*');
    }, [manifest]);

    useEffect(() => {
        const onMessage = (event: MessageEvent) => {
            const frame = frameRef.current?.contentWindow;
            if (!frame || event.source !== frame) return;
            const type = (event.data as { type?: unknown } | null)?.type;
            if (type === 'vacademy:sim:hello') sendConfig();
            else if (type === 'vacademy:sim:exit') onClose();
            else if (type === 'vacademy:sim') {
                // A page may send a step again; it is still one step.
                reportedStepKeys(event.data).forEach((key) => stepKeys.current.add(key));
                setSteps(stepKeys.current.size);
            }
        };
        window.addEventListener('message', onMessage);
        return () => window.removeEventListener('message', onMessage);
    }, [sendConfig, onClose]);

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [onClose]);

    return createPortal(
        <div
            role="dialog"
            aria-modal="true"
            aria-label={t('simulation.preview.title')}
            className="fixed inset-0 z-popover-above-modal flex flex-col bg-neutral-900"
        >
            <div className="flex flex-wrap items-center justify-between gap-3 bg-white px-4 py-2">
                <div className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-body font-semibold text-neutral-900">
                        {manifest.name || t('simulation.title')}
                    </span>
                    <span className="text-caption text-neutral-600">
                        {t('simulation.preview.note')}
                    </span>
                </div>
                <span className="text-caption tabular-nums text-neutral-700" aria-live="polite">
                    {t('simulation.preview.steps', { n: steps })}
                </span>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    autoFocus
                    onClick={onClose}
                >
                    <X size={16} aria-hidden /> {t('simulation.preview.close')}
                </MyButton>
            </div>
            <div className="relative flex min-h-0 flex-1 flex-col">
                {page.data && (
                    <iframe
                        ref={frameRef}
                        name={SIMULATION_FRAME_NAME}
                        title={manifest.name || t('simulation.title')}
                        src={page.data}
                        // Never allow-same-origin: every institute's files share one host.
                        sandbox="allow-scripts allow-popups allow-popups-to-escape-sandbox"
                        allow="autoplay; fullscreen"
                        onLoad={() => {
                            setLoaded(true);
                            sendConfig();
                        }}
                        className="min-h-0 w-full flex-1 border-0 bg-white"
                    />
                )}
                {page.isError ? (
                    <Cover>
                        <WarningCircle size={32} className="text-danger-500" aria-hidden />
                        <p className="text-body text-neutral-900">
                            {t('simulation.preview.failed')}
                        </p>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            disabled={page.isFetching}
                            onClick={() => void page.refetch()}
                        >
                            {t('sim.retry')}
                        </MyButton>
                    </Cover>
                ) : (
                    !loaded && (
                        <Cover>
                            <Spinner
                                size={28}
                                className="animate-spin text-neutral-500"
                                aria-hidden
                            />
                            <p className="text-body text-neutral-700">
                                {t('simulation.preview.loading')}
                            </p>
                        </Cover>
                    )
                )}
            </div>
        </div>,
        document.body
    );
}

function Cover({ children }: { children: ReactNode }) {
    return (
        <div
            role="status"
            className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-white p-6 text-center"
        >
            {children}
        </div>
    );
}
