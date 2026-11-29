import { Suspense, lazy, useCallback, useEffect, useRef, useState } from 'react';
import { Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { getPublicUrl } from '@/services/upload_file';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { PdfEmbedData } from '@/components/common/class-board/board-scene';
import type {
    TeachStageControls,
    TeachStep,
} from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-stage';
import { useBoardRuntime } from '../board-context';

// The Teach PDF stage (and pdf.js with it) loads only when a PDF is on a board.
const PdfTeachStage = lazy(
    () =>
        import(
            '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/pdf/pdf-teach-stage'
        )
);

/**
 * How much bigger than the element the page is laid out (then scaled back
 * down), so it stays sharp when the teacher zooms in on it. The Teach stage
 * renders at the size of its box × device pixels.
 */
const SHARPNESS = 2;
// Dynamic by nature (a transform), so it rides an inline style.
const SHARP_BOX = {
    width: `${SHARPNESS * 100}%`,
    height: `${SHARPNESS * 100}%`,
    transform: `scale(${1 / SHARPNESS})`,
    transformOrigin: 'top left',
} as const;

const noInk = () => null;

/**
 * A PDF on the board, one page at a time: the same stage Teach mode uses
 * (pdf.js on a canvas, whole page, neighbours rendered ahead), without ink —
 * on a board the ink is the canvas above.
 */
export function PdfEmbed({ id, data }: { id: string; data: PdfEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const controlsRef = useRef<TeachStageControls | null>(null);
    const dataRef = useRef(data);
    dataRef.current = data;
    const [url, setUrl] = useState<string | null>(null);
    const [failed, setFailed] = useState(false);
    const fileId = data.source.file_id;

    // The file id becomes a signed URL (they expire, so it is asked for on every open).
    useEffect(() => {
        let cancelled = false;
        setUrl(null);
        setFailed(false);
        getPublicUrl(fileId).then(
            (resolved) => {
                if (cancelled) return;
                if (resolved) setUrl(resolved);
                else setFailed(true);
            },
            () => {
                if (!cancelled) setFailed(true);
            }
        );
        return () => {
            cancelled = true;
        };
    }, [fileId]);

    const onStep = useCallback(
        (step: TeachStep) => {
            runtime.publish(
                id,
                {
                    kind: 'pdf',
                    ready: true,
                    failed: false,
                    current: step.index + 1,
                    total: step.stepCount,
                    atStart: step.index <= 0,
                    atEnd: step.index >= step.stepCount - 1,
                    playing: false,
                    time: 0,
                    duration: 0,
                },
                withEmbedState(dataRef.current, { page: step.index }),
                true
            );
        },
        [id, runtime]
    );

    useEffect(() => {
        runtime.setControls(id, { step: (delta) => controlsRef.current?.go(delta) });
        return () => runtime.setControls(id, null);
    }, [id, runtime]);

    if (failed) {
        return (
            <div className="flex size-full flex-col items-center justify-center gap-2 bg-neutral-900 p-4 text-center text-neutral-300">
                <WarningCircle size={32} className="text-danger-500" />
                <p className="text-body">{t('embed.pdfFailed')}</p>
            </div>
        );
    }

    const loading = (
        <div
            className="flex size-full items-center justify-center bg-neutral-900 text-neutral-400"
            role="status"
            aria-label={t('embed.loading')}
        >
            <Spinner size={28} className="animate-spin" />
        </div>
    );
    if (!url) return loading;

    return (
        <div className="size-full overflow-hidden bg-neutral-900">
            <div style={SHARP_BOX}>
                <Suspense fallback={loading}>
                    <PdfTeachStage
                        source={url}
                        initialIndex={data.state.page}
                        controlsRef={controlsRef}
                        onStep={onStep}
                        renderInk={noInk}
                    />
                </Suspense>
            </div>
        </div>
    );
}
