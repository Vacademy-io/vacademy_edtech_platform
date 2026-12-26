import { describe, expect, it } from 'vitest';
import type { Slide } from '../../-hooks/use-slides';
import {
    applyReplacementLocally,
    buildAudioReplacePayload,
    buildPdfReplacePayload,
    buildScormReplacePayload,
    buildVideoReplacePayload,
    getReplaceableFileKind,
    goesLiveImmediately,
    isAcceptedReplacement,
} from './replace-slide-file';

const slide = (over: Partial<Slide>): Slide =>
    ({
        id: 'slide-1',
        source_id: 'src-1',
        source_type: 'DOCUMENT',
        title: 'Leçon 1',
        image_file_id: '',
        description: 'desc',
        status: 'PUBLISHED',
        slide_order: 3,
        is_loaded: true,
        new_slide: false,
        ...over,
    }) as Slide;

const pdf = (status: string) =>
    slide({
        status,
        document_slide: {
            id: 'doc-1',
            type: 'PDF',
            data: 'old-file',
            title: 'Leçon 1',
            cover_file_id: '',
            total_pages: 4,
            published_data: 'old-file',
            published_document_total_pages: 4,
        },
    });

const file = (name: string, type = '') => new File(['x'], name, { type });

describe('getReplaceableFileKind', () => {
    it('offers the four single-file slide kinds', () => {
        expect(
            getReplaceableFileKind(slide({ source_type: 'SCORM', scorm_slide: { id: 'p1' } }))
        ).toBe('SCORM');
        expect(getReplaceableFileKind(pdf('PUBLISHED'))).toBe('PDF');
        expect(
            getReplaceableFileKind(
                slide({
                    source_type: 'VIDEO',
                    video_slide: { source_type: 'FILE_ID' } as Slide['video_slide'],
                })
            )
        ).toBe('VIDEO');
        expect(
            getReplaceableFileKind(
                slide({
                    source_type: 'AUDIO',
                    audio_slide: { source_type: 'FILE' } as Slide['audio_slide'],
                })
            )
        ).toBe('AUDIO');
    });

    it('leaves out links, split screens, edited-in-place documents and deleted slides', () => {
        const youtube = slide({
            source_type: 'VIDEO',
            video_slide: { source_type: 'VIDEO' } as Slide['video_slide'],
        });
        const split = slide({
            source_type: 'VIDEO',
            video_slide: { source_type: 'FILE_ID' } as Slide['video_slide'],
            splitScreenMode: true,
        });
        const audioLink = slide({
            source_type: 'AUDIO',
            audio_slide: { source_type: 'URL' } as Slide['audio_slide'],
        });
        const doc = slide({ document_slide: { ...pdf('PUBLISHED').document_slide!, type: 'DOC' } });
        expect(getReplaceableFileKind(youtube)).toBeNull();
        expect(getReplaceableFileKind(split)).toBeNull();
        expect(getReplaceableFileKind(audioLink)).toBeNull();
        expect(getReplaceableFileKind(doc)).toBeNull();
        expect(getReplaceableFileKind({ ...pdf('DELETED') })).toBeNull();
        expect(getReplaceableFileKind(null)).toBeNull();
    });
});

describe('isAcceptedReplacement', () => {
    it('checks the name first and the MIME type as a fallback', () => {
        expect(isAcceptedReplacement('SCORM', file('lesson.ZIP'))).toBe(true);
        expect(isAcceptedReplacement('SCORM', file('lesson', 'application/x-zip-compressed'))).toBe(
            true
        );
        expect(isAcceptedReplacement('SCORM', file('lesson.pdf', 'application/pdf'))).toBe(false);
        expect(isAcceptedReplacement('PDF', file('notes.pdf'))).toBe(true);
        expect(isAcceptedReplacement('VIDEO', file('clip', 'video/mp4'))).toBe(true);
        expect(isAcceptedReplacement('AUDIO', file('voice.m4a'))).toBe(true);
        expect(isAcceptedReplacement('AUDIO', file('clip.mp4', 'video/mp4'))).toBe(false);
    });
});

describe('payloads', () => {
    it('SCORM: same slide, new package, replace flag on, status kept', () => {
        const p = buildScormReplacePayload(
            slide({ source_type: 'SCORM', status: 'UNSYNC', scorm_slide: { id: 'old' } }),
            'new-pkg'
        );
        expect(p).toMatchObject({
            id: 'slide-1',
            new_slide: false,
            notify: false,
            replace_package: true,
            status: 'UNSYNC',
            slide_order: 3,
            scorm_slide: { id: 'new-pkg' },
        });
    });

    it('PDF published: draft and live copy both move to the new file', () => {
        const p = buildPdfReplacePayload(pdf('PUBLISHED'), 'new-file', 9);
        expect(p.document_slide).toMatchObject({
            id: 'doc-1',
            type: 'PDF',
            data: 'new-file',
            total_pages: 9,
            published_data: 'new-file',
            published_document_total_pages: 9,
        });
        expect(p.new_slide).toBe(false);
    });

    it('PDF with unpublished changes: learners keep the live file until publish', () => {
        const p = buildPdfReplacePayload(pdf('UNSYNC'), 'new-file', 9);
        expect(p.document_slide).toMatchObject({
            data: 'new-file',
            total_pages: 9,
            published_data: 'old-file',
            published_document_total_pages: 4,
        });
    });

    it('video: empty published_url so the server publishes the new url with the new length', () => {
        const p = buildVideoReplacePayload(
            slide({
                source_type: 'VIDEO',
                video_slide: {
                    id: 'v1',
                    title: 'Clip',
                    source_type: 'FILE_ID',
                } as Slide['video_slide'],
            }),
            'new-video',
            61000
        );
        expect(p.video_slide).toMatchObject({
            id: 'v1',
            url: 'new-video',
            video_length_in_millis: 61000,
            published_url: '',
            source_type: 'FILE_ID',
        });
    });

    it('video: passes embedded fields through, since the server overwrites them on every save', () => {
        const p = buildVideoReplacePayload(
            slide({
                source_type: 'VIDEO',
                video_slide: {
                    id: 'v1',
                    title: 'Clip',
                    source_type: 'FILE_ID',
                    embedded_type: 'SCRATCH',
                } as Slide['video_slide'],
            }),
            'new-video',
            61000
        );
        expect(p.video_slide).toMatchObject({ embedded_type: 'SCRATCH' });
    });

    it('audio: keeps thumbnail and transcript, sets the new file and length', () => {
        const p = buildAudioReplacePayload(
            slide({
                source_type: 'AUDIO',
                audio_slide: {
                    id: 'a1',
                    audio_file_id: 'old',
                    thumbnail_file_id: 'thumb',
                    audio_length_in_millis: 1000,
                    source_type: 'FILE',
                    transcript: 'Bonjour',
                },
            }),
            'new-audio',
            5000
        );
        expect(p.audio_slide).toMatchObject({
            id: 'a1',
            audio_file_id: 'new-audio',
            audio_length_in_millis: 5000,
            thumbnail_file_id: 'thumb',
            transcript: 'Bonjour',
            source_type: 'FILE',
        });
    });
});

describe('goesLiveImmediately', () => {
    it('SCORM has no draft copy; files follow the publish state', () => {
        expect(goesLiveImmediately('SCORM', slide({ status: 'UNSYNC' }))).toBe(true);
        expect(goesLiveImmediately('SCORM', slide({ status: 'DRAFT' }))).toBe(false);
        expect(goesLiveImmediately('PDF', slide({ status: 'PUBLISHED' }))).toBe(true);
        expect(goesLiveImmediately('PDF', slide({ status: 'UNSYNC' }))).toBe(false);
    });
});

describe('applyReplacementLocally', () => {
    it('updates the preview fields without touching the rest of the slide', () => {
        const next = applyReplacementLocally(pdf('UNSYNC'), 'PDF', {
            fileId: 'new-file',
            totalPages: 2,
        });
        expect(next.document_slide).toMatchObject({
            data: 'new-file',
            total_pages: 2,
            published_data: 'old-file',
        });
        expect(next.title).toBe('Leçon 1');

        const scorm = applyReplacementLocally(
            slide({ source_type: 'SCORM', scorm_slide: { id: 'old' } }),
            'SCORM',
            { scorm: { id: 'new', launch_url: 'https://cdn/x/index.html' } }
        );
        expect(scorm.scorm_slide).toEqual({ id: 'new', launch_url: 'https://cdn/x/index.html' });
    });
});
