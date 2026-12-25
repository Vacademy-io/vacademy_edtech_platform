import type {
    AudioSlidePayload,
    DocumentSlidePayload,
    ScormSlide,
    ScormSlidePayload,
    Slide,
    VideoSlidePayload,
} from '../../-hooks/use-slides';
import type { FileType } from '@/types/common/file-upload';

/**
 * "Replace file": swap the uploaded file behind a slide without deleting the slide, so it keeps
 * its id, place in the chapter, drip rules, copies and learner history.
 *
 * Only slides whose content IS one uploaded file are offered. Not offered: YouTube / Vimeo
 * (they have "Edit Link"), split-screen videos, AI videos, audio from a link, and every slide
 * that is edited in place (documents, decks, quizzes, assignments...).
 */
export type ReplaceableFileKind = 'SCORM' | 'PDF' | 'VIDEO' | 'AUDIO';

export const getReplaceableFileKind = (
    slide: Slide | null | undefined
): ReplaceableFileKind | null => {
    if (!slide || slide.status === 'DELETED') return null;
    const sourceType = slide.source_type?.toUpperCase();
    if (sourceType === 'SCORM' && slide.scorm_slide?.id) return 'SCORM';
    if (sourceType === 'DOCUMENT' && slide.document_slide?.type === 'PDF') return 'PDF';
    if (
        sourceType === 'VIDEO' &&
        slide.video_slide?.source_type === 'FILE_ID' &&
        !slide.splitScreenMode
    ) {
        return 'VIDEO';
    }
    if (sourceType === 'AUDIO' && slide.audio_slide && slide.audio_slide.source_type !== 'URL') {
        return 'AUDIO';
    }
    return null;
};

/** For the dropzone (MIME types) and a name check after it (browsers disagree on zip MIME types). */
export const REPLACE_ACCEPT: Record<ReplaceableFileKind, { mime: FileType[]; extensions: RegExp }> =
    {
        SCORM: { mime: ['application/zip', 'application/x-zip-compressed'], extensions: /\.zip$/i },
        PDF: { mime: ['application/pdf'], extensions: /\.pdf$/i },
        VIDEO: { mime: ['video/*'], extensions: /\.(mp4|m4v|mov|webm|mkv|avi|ogv)$/i },
        AUDIO: { mime: ['audio/*'], extensions: /\.(mp3|m4a|aac|wav|ogg|oga|opus|flac|webm)$/i },
    };

export const isAcceptedReplacement = (kind: ReplaceableFileKind, file: File): boolean => {
    const { mime, extensions } = REPLACE_ACCEPT[kind];
    if (extensions.test(file.name)) return true;
    return mime.some((type) =>
        type.endsWith('/*') ? file.type.startsWith(type.slice(0, -1)) : file.type === type
    );
};

const isPublished = (slide: Slide) => slide.status === 'PUBLISHED';

/**
 * PDF / video / audio: published → learners get the new file at once (the published columns move
 * with it); draft or unpublished changes (UNSYNC) → only the draft columns change, as with any
 * other edit, so learners keep the old file until the slide is published.
 * SCORM has no draft copy: the package is swapped for learners on any non-draft slide.
 */
export const goesLiveImmediately = (kind: ReplaceableFileKind, slide: Slide): boolean =>
    kind === 'SCORM' ? slide.status !== 'DRAFT' : isPublished(slide);

export const buildScormReplacePayload = (
    slide: Slide,
    newScormSlideId: string
): ScormSlidePayload => ({
    id: slide.id,
    title: slide.title,
    description: slide.description ?? null,
    image_file_id: slide.image_file_id ?? null,
    status: slide.status as ScormSlidePayload['status'],
    slide_order: slide.slide_order ?? null,
    new_slide: false,
    notify: false,
    replace_package: true,
    scorm_slide: { id: newScormSlideId },
});

export const buildPdfReplacePayload = (
    slide: Slide,
    fileId: string,
    totalPages: number
): DocumentSlidePayload => {
    const doc = slide.document_slide!;
    const live = isPublished(slide);
    return {
        id: slide.id,
        title: slide.title,
        image_file_id: slide.image_file_id ?? '',
        description: slide.description ?? null,
        slide_order: slide.slide_order ?? null,
        document_slide: {
            id: doc.id,
            type: 'PDF',
            data: fileId,
            title: doc.title || slide.title,
            cover_file_id: doc.cover_file_id ?? '',
            total_pages: totalPages,
            published_data: live ? fileId : doc.published_data ?? null,
            published_document_total_pages: live
                ? totalPages
                : doc.published_document_total_pages ?? 1,
        },
        status: slide.status,
        new_slide: false,
        notify: false,
    };
};

/**
 * Saved by VideoSlideService. On a published slide an empty `published_url` makes it publish
 * `url` with `video_length_in_millis` (and the draft follows the new published video); on a draft
 * or unpublished change only the draft url and length change. That service overwrites
 * `embedded_type` / `embedded_data` on every save, so they are passed through unchanged.
 */
export const buildVideoReplacePayload = (
    slide: Slide,
    fileId: string,
    lengthMillis: number
): VideoSlidePayload => {
    const video = slide.video_slide!;
    // The payload type lists every field the editor can send; the update path reads only these.
    return {
        id: slide.id,
        title: slide.title,
        description: slide.description ?? null,
        image_file_id: slide.image_file_id ?? null,
        slide_order: slide.slide_order ?? null,
        status: slide.status,
        new_slide: false,
        notify: false,
        video_slide: {
            id: video.id,
            title: video.title || slide.title,
            description: video.description ?? '',
            url: fileId,
            video_length_in_millis: lengthMillis,
            published_url: '',
            published_video_length_in_millis: lengthMillis,
            source_type: 'FILE_ID',
            embedded_type: video.embedded_type,
            embedded_data: video.embedded_data,
        },
    } as unknown as VideoSlidePayload;
};

export const buildAudioReplacePayload = (
    slide: Slide,
    fileId: string,
    lengthMillis: number
): AudioSlidePayload => {
    const audio = slide.audio_slide!;
    return {
        id: slide.id,
        title: slide.title,
        description: slide.description ?? null,
        image_file_id: slide.image_file_id ?? null,
        status: slide.status as AudioSlidePayload['status'],
        slide_order: slide.slide_order ?? null,
        new_slide: false,
        notify: false,
        audio_slide: {
            id: audio.id,
            audio_file_id: fileId,
            thumbnail_file_id: audio.thumbnail_file_id ?? null,
            audio_length_in_millis: lengthMillis,
            source_type: 'FILE',
            external_url: null,
            transcript: audio.transcript ?? null,
        },
    };
};

/** The slide as the editor should show it right after the save, before the slide list refetches. */
export const applyReplacementLocally = (
    slide: Slide,
    kind: ReplaceableFileKind,
    replacement: { fileId?: string; lengthMillis?: number; totalPages?: number; scorm?: ScormSlide }
): Slide => {
    const live = isPublished(slide);
    switch (kind) {
        case 'SCORM':
            return replacement.scorm ? { ...slide, scorm_slide: replacement.scorm } : slide;
        case 'PDF':
            return {
                ...slide,
                document_slide: {
                    ...slide.document_slide!,
                    data: replacement.fileId!,
                    total_pages: replacement.totalPages ?? slide.document_slide!.total_pages,
                    ...(live
                        ? {
                              published_data: replacement.fileId!,
                              published_document_total_pages:
                                  replacement.totalPages ??
                                  slide.document_slide!.published_document_total_pages,
                          }
                        : {}),
                },
            };
        case 'VIDEO':
            return {
                ...slide,
                video_slide: {
                    ...slide.video_slide!,
                    url: replacement.fileId!,
                    video_length_in_millis: replacement.lengthMillis ?? 0,
                    ...(live
                        ? {
                              published_url: replacement.fileId!,
                              published_video_length_in_millis: replacement.lengthMillis ?? 0,
                          }
                        : {}),
                },
            };
        case 'AUDIO':
            return {
                ...slide,
                audio_slide: {
                    ...slide.audio_slide!,
                    audio_file_id: replacement.fileId!,
                    audio_length_in_millis: replacement.lengthMillis ?? 0,
                    ...(live
                        ? {
                              published_audio_file_id: replacement.fileId!,
                              published_audio_length_in_millis: replacement.lengthMillis ?? 0,
                          }
                        : {}),
                },
            };
        default:
            return slide;
    }
};

/** Same approach as the Add Audio dialog: the browser's own decoder reads the length. */
export const readAudioDurationMillis = (file: File): Promise<number> =>
    new Promise((resolve, reject) => {
        const url = URL.createObjectURL(file);
        const audio = new Audio();
        const done = (fn: () => void) => {
            URL.revokeObjectURL(url);
            fn();
        };
        audio.preload = 'metadata';
        audio.onloadedmetadata = () =>
            done(() =>
                Number.isFinite(audio.duration) && audio.duration > 0
                    ? resolve(Math.floor(audio.duration * 1000))
                    : reject(new Error('Unknown audio length'))
            );
        audio.onerror = () => done(() => reject(new Error('Unreadable audio file')));
        audio.src = url;
    });
