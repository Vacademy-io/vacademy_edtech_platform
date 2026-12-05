import { getPublicUrl } from '@/services/upload_file';
import { containRect, exportImageSize } from '@/components/common/class-board/board-export';
import type { ExportImage } from '@/components/common/class-board/board-export';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';

/**
 * A still picture of what a placed lecture shows right now, for "Save to
 * lecture": the deck's current step as it rests, the PDF's current page, a
 * frame of the video. Each is drawn whole inside a picture shaped like the
 * element (as the player shows it), long side about 1600 px.
 *
 * A picture that cannot be made (the file is unreachable, the browser may not
 * read a cross-origin video frame, or the item is of a kind with no still
 * picture: a page, a question, a linked or AI video, audio, a card) becomes a
 * neutral card with its type and title — never a failure of the whole export.
 */

/** The dark backdrop the players use around their content (picture content, not UI). */
const BACKDROP = '#171717'; // design-lint-ignore: exported picture colour
const CARD_TEXT = '#f5f5f5'; // design-lint-ignore: exported picture colour
const CARD_MUTED = '#a3a3a3'; // design-lint-ignore: exported picture colour
/** A PNG bigger than this is re-encoded as JPEG (photos, scanned pages). */
const PNG_MAX_CHARS = 1400000;
const VIDEO_TIMEOUT_MS = 5000;

function newCanvas(box: { width: number; height: number }): {
    canvas: HTMLCanvasElement;
    context: CanvasRenderingContext2D;
} {
    const size = exportImageSize(box.width, box.height);
    const canvas = document.createElement('canvas');
    canvas.width = size.width;
    canvas.height = size.height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('no 2d context');
    context.fillStyle = BACKDROP;
    context.fillRect(0, 0, canvas.width, canvas.height);
    return { canvas, context };
}

function encode(canvas: HTMLCanvasElement, prefer: 'png' | 'jpeg'): ExportImage {
    if (prefer === 'png') {
        const png = canvas.toDataURL('image/png');
        if (png.length <= PNG_MAX_CHARS) return { dataURL: png, mimeType: 'image/png' };
    }
    return { dataURL: canvas.toDataURL('image/jpeg', 0.88), mimeType: 'image/jpeg' };
}

/** The neutral card: what kind of lecture it was and its title. */
export function placeholderImage(
    box: { width: number; height: number },
    label: string,
    title: string
): ExportImage {
    const { canvas, context } = newCanvas(box);
    const unit = Math.max(12, Math.round(Math.min(canvas.width, canvas.height) / 14));
    context.textAlign = 'center';
    context.textBaseline = 'middle';
    context.fillStyle = CARD_MUTED;
    context.font = `${unit}px sans-serif`;
    context.fillText(label, canvas.width / 2, canvas.height / 2 - unit, canvas.width * 0.9);
    context.fillStyle = CARD_TEXT;
    context.font = `600 ${Math.round(unit * 1.3)}px sans-serif`;
    context.fillText(title, canvas.width / 2, canvas.height / 2 + unit, canvas.width * 0.9);
    return encode(canvas, 'png');
}

function loadImage(src: string): Promise<HTMLImageElement> {
    return new Promise((resolve, reject) => {
        const image = new Image();
        image.onload = () => resolve(image);
        image.onerror = () => reject(new Error('image failed'));
        image.src = src;
    });
}

async function captureDeck(
    baseUrl: string,
    index: number,
    box: { width: number; height: number }
): Promise<ExportImage> {
    const base = baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`;
    const response = await fetch(`${base}manifest.json`);
    if (!response.ok) throw new Error('manifest');
    const manifest = (await response.json()) as { slides?: string[][] };
    const steps: string[] = [];
    (manifest.slides || []).forEach((group) => group.forEach((path) => steps.push(base + path)));
    const url = steps[Math.min(steps.length - 1, Math.max(0, index))];
    if (!url) throw new Error('no step');
    // Through a blob, so the canvas is never tainted by a cross-origin image.
    const blob = await (await fetch(url)).blob();
    const objectUrl = URL.createObjectURL(blob);
    try {
        const image = await loadImage(objectUrl);
        const { canvas, context } = newCanvas(box);
        const aspect =
            image.naturalWidth > 0 && image.naturalHeight > 0
                ? image.naturalWidth / image.naturalHeight
                : box.width / box.height;
        const rect = containRect(canvas, aspect);
        context.drawImage(image, rect.x, rect.y, rect.width, rect.height);
        return encode(canvas, 'png');
    } finally {
        URL.revokeObjectURL(objectUrl);
    }
}

async function capturePdf(
    fileId: string,
    page: number,
    box: { width: number; height: number }
): Promise<ExportImage> {
    const url = await getPublicUrl(fileId);
    if (!url) throw new Error('no url');
    const pdf = await import(
        '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/pdf/pdf-document'
    );
    const doc = await pdf.openPdf(url);
    const pageIndex = Math.min(doc.numPages - 1, Math.max(0, page));
    const size = await pdf.pdfPageSize(doc, pageIndex);
    const { canvas, context } = newCanvas(box);
    const rect = containRect(canvas, size.width / size.height);
    const rendered = await pdf.renderPdfPage(doc, pageIndex, rect.width, rect.height);
    context.drawImage(rendered, rect.x, rect.y);
    return encode(canvas, 'png');
}

function frameOf(video: HTMLVideoElement, box: { width: number; height: number }): ExportImage {
    const { canvas, context } = newCanvas(box);
    const aspect =
        video.videoWidth > 0 && video.videoHeight > 0
            ? video.videoWidth / video.videoHeight
            : 16 / 9;
    const rect = containRect(canvas, aspect);
    context.drawImage(video, rect.x, rect.y, rect.width, rect.height);
    // Throws SecurityError when the frame came from another origin without CORS.
    return encode(canvas, 'jpeg');
}

/** A frame from a second, CORS-enabled copy of the video (the player's own element may not be readable). */
function corsFrame(
    url: string,
    time: number,
    box: { width: number; height: number }
): Promise<ExportImage> {
    return new Promise((resolve, reject) => {
        const video = document.createElement('video');
        let done = false;
        const finish = (run: () => void) => {
            if (done) return;
            done = true;
            window.clearTimeout(timer);
            run();
            video.removeAttribute('src');
            video.load();
        };
        const timer = window.setTimeout(
            () => finish(() => reject(new Error('timeout'))),
            VIDEO_TIMEOUT_MS
        );
        video.crossOrigin = 'anonymous';
        video.muted = true;
        video.preload = 'auto';
        video.playsInline = true;
        video.onerror = () => finish(() => reject(new Error('video failed')));
        video.onloadeddata = () => {
            const duration = isFinite(video.duration) ? video.duration : 0;
            const target = Math.min(Math.max(0, time), Math.max(0, duration - 0.05));
            if (Math.abs(video.currentTime - target) < 0.05) {
                finish(() => {
                    try {
                        resolve(frameOf(video, box));
                    } catch (error) {
                        reject(error as Error);
                    }
                });
                return;
            }
            video.onseeked = () =>
                finish(() => {
                    try {
                        resolve(frameOf(video, box));
                    } catch (error) {
                        reject(error as Error);
                    }
                });
            video.currentTime = target;
        };
        video.src = url;
    });
}

async function captureVideo(
    elementId: string,
    fileId: string,
    time: number,
    box: { width: number; height: number }
): Promise<ExportImage> {
    // The player's own <video>, when it is on the board and readable (same origin).
    const live = document.querySelector<HTMLVideoElement>(
        `[data-board-embed="${elementId}"] video`
    );
    if (live && live.readyState >= 2) {
        try {
            return frameOf(live, box);
        } catch (error) {
            // Cross-origin without CORS on that element: try a CORS copy below.
        }
    }
    const url = await getPublicUrl(fileId);
    if (!url) throw new Error('no url');
    return corsFrame(url, time, box);
}

/** Never rejects: a lecture that cannot be pictured gets the neutral card. */
export async function captureEmbed(
    elementId: string,
    data: BoardEmbedData,
    box: { width: number; height: number },
    kindLabel: string
): Promise<{ image: ExportImage; placeholder: boolean }> {
    try {
        if (data.kind === 'deck') {
            return {
                image: await captureDeck(data.source.base_url, data.state.index, box),
                placeholder: false,
            };
        }
        if (data.kind === 'pdf') {
            return {
                image: await capturePdf(data.source.file_id, data.state.page, box),
                placeholder: false,
            };
        }
        if (data.kind === 'video') {
            return {
                image: await captureVideo(elementId, data.source.url, data.state.t, box),
                placeholder: false,
            };
        }
        // Pages, questions, linked / AI videos, audio and cards have no still
        // picture the browser may read: they become the titled card.
        return { image: placeholderImage(box, kindLabel, data.title), placeholder: true };
    } catch (error) {
        return { image: placeholderImage(box, kindLabel, data.title), placeholder: true };
    }
}
