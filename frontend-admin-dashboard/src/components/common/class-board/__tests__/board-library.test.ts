import { describe, expect, it } from 'vitest';
import {
    boardItemForSlide,
    boardItemsForSlides,
    cardTypeOf,
    isPlaceholderName,
    itemTypeOf,
    matchesSearch,
} from '../board-library';
import { boardToolFromEditor, editorToolFor, strokeStyleFor } from '../board-tools';

const FILE_ID = '0a1b2c3d-1111-2222-3333-444455556666';

describe('what a board can host', () => {
    it('takes an animated deck with the file a staff member sees', () => {
        const item = boardItemForSlide(
            {
                id: 's1',
                title: 'Deck',
                status: 'PUBLISHED',
                source_type: 'DOCUMENT',
                document_slide: {
                    type: 'PPT_ANIM',
                    data: 'draft/',
                    published_data: 'https://cdn/pub/',
                },
            },
            'c1'
        );
        expect(item?.kind).toBe('deck');
        expect(item?.data).toEqual({
            kind: 'deck',
            slide_id: 's1',
            chapter_id: 'c1',
            title: 'Deck',
            source: { base_url: 'https://cdn/pub/' },
            state: { index: 0 },
        });
    });

    it('uses the draft of an unpublished slide, else its published file', () => {
        const draft = boardItemForSlide(
            {
                id: 's',
                status: 'DRAFT',
                source_type: 'DOCUMENT',
                document_slide: { type: 'PDF', data: 'draft-file', published_data: 'pub-file' },
            },
            null
        );
        expect(draft?.data?.source).toEqual({ file_id: 'draft-file' });
        const unsynced = boardItemForSlide(
            {
                id: 's',
                status: 'UNSYNC',
                source_type: 'DOCUMENT',
                document_slide: { type: 'PDF', data: null, published_data: 'pub-file' },
            },
            null
        );
        expect(unsynced?.data?.source).toEqual({ file_id: 'pub-file' });
    });

    it('takes uploaded videos as the board video, linked ones as a linked video', () => {
        const uploaded = boardItemForSlide(
            {
                id: 'v1',
                title: 'Clip',
                status: 'PUBLISHED',
                source_type: 'VIDEO',
                video_slide: { url: FILE_ID, published_url: FILE_ID, source_type: 'FILE_ID' },
            },
            'c'
        );
        expect(uploaded?.data).toMatchObject({
            kind: 'video',
            source: { url: FILE_ID, source_type: 'FILE_ID' },
            state: { t: 0 },
        });
        // A blank source_type with a bare file id is still an upload.
        expect(
            boardItemForSlide(
                { id: 'v2', source_type: 'VIDEO', video_slide: { url: FILE_ID, source_type: '' } },
                'c'
            )?.kind
        ).toBe('video');
        const youtube = boardItemForSlide(
            {
                id: 'yt',
                source_type: 'VIDEO',
                video_slide: { url: 'https://youtu.be/abc', source_type: 'VIDEO' },
            },
            'c'
        );
        expect(youtube).toMatchObject({ kind: 'youtube', type: 'youtube', filter: 'videos' });
        expect(youtube?.data).toMatchObject({
            source: { url: 'https://youtu.be/abc', source_type: 'YOUTUBE' },
            state: { t: 0 },
        });
        expect(
            boardItemForSlide(
                {
                    id: 'vm',
                    source_type: 'VIDEO',
                    video_slide: { url: 'https://vimeo.com/12345', source_type: 'VIMEO' },
                },
                'c'
            )?.data
        ).toMatchObject({ kind: 'youtube', source: { source_type: 'VIMEO' } });
        // A video beside a code editor only works in its own viewer.
        expect(
            boardItemForSlide(
                {
                    id: 'sp',
                    source_type: 'VIDEO',
                    video_slide: { url: FILE_ID, source_type: 'FILE_ID', embedded_type: 'CODE' },
                },
                'c'
            )
        ).toMatchObject({ kind: 'card', type: 'split', filter: 'other' });
    });

    it('takes pages, questions, audio and AI videos as live items', () => {
        const doc = (type: string, data: string, extra = {}) => ({
            id: 'x',
            title: 'T',
            source_type: 'DOCUMENT',
            document_slide: { type, data },
            ...extra,
        });
        const html = boardItemForSlide(doc('HTML', '<html><body>Hi</body></html>'), 'c');
        expect(html).toMatchObject({ kind: 'html', type: 'html', filter: 'pages' });
        // The page itself is never copied into the scene.
        expect(html?.data).toEqual({
            kind: 'html',
            slide_id: 'x',
            chapter_id: 'c',
            title: 'T',
            source: {},
            state: { y: 0 },
        });
        expect(boardItemForSlide(doc('DOC', '<p>Notes</p>'), 'c')?.kind).toBe('doc');
        // A legacy DOC that holds a file id has no page to show: a card.
        expect(boardItemForSlide(doc('DOC', FILE_ID), 'c')).toMatchObject({
            kind: 'card',
            type: 'doc',
        });

        const question = boardItemForSlide(
            { id: 'q', source_type: 'QUESTION', question_slide: { id: 'qs' } },
            'c'
        );
        expect(question?.data).toEqual({
            kind: 'question',
            slide_id: 'q',
            chapter_id: 'c',
            title: '',
            source: {},
            state: { index: 0, revealed: false },
        });
        expect(
            boardItemForSlide({ id: 'z', source_type: 'QUIZ', quiz_slide: { questions: [] } }, 'c')
        ).toMatchObject({ kind: 'quiz', filter: 'questions' });

        expect(
            boardItemForSlide(
                {
                    id: 'a',
                    status: 'PUBLISHED',
                    source_type: 'AUDIO',
                    audio_slide: {
                        source_type: 'FILE',
                        audio_file_id: 'draft-audio',
                        published_audio_file_id: 'pub-audio',
                    },
                },
                'c'
            )?.data
        ).toMatchObject({ kind: 'audio', source: { url: 'pub-audio', source_type: 'FILE' } });
        expect(
            boardItemForSlide(
                {
                    id: 'a2',
                    source_type: 'AUDIO',
                    audio_slide: { source_type: 'URL', external_url: 'https://x.test/a.mp3' },
                },
                'c'
            )?.data
        ).toMatchObject({ source: { url: 'https://x.test/a.mp3', source_type: 'URL' } });

        expect(
            boardItemForSlide(
                { id: 'h', source_type: 'HTML_VIDEO', html_video_slide: { ai_gen_video_id: 'v9' } },
                'c'
            )?.data
        ).toMatchObject({ kind: 'ai_video', source: { video_id: 'v9' }, state: {} });
    });

    it('brings a whiteboard slide in as drawing, never as an embed', () => {
        const item = boardItemForSlide(
            {
                id: 'p',
                title: 'Board work',
                source_type: 'DOCUMENT',
                document_slide: { type: 'PRESENTATION', data: 'file-9' },
            },
            'c'
        );
        expect(item).toMatchObject({
            kind: 'presentation',
            type: 'presentation',
            data: null,
            drawingFileId: 'file-9',
        });
    });

    it('gives everything else a card, so nothing in a lecture is missing', () => {
        const card = (slide: Record<string, unknown>) => boardItemForSlide(slide, 'c');
        expect(card({ id: 'a', title: 'Homework', source_type: 'ASSIGNMENT' })).toMatchObject({
            kind: 'card',
            type: 'assignment',
            filter: 'other',
            data: {
                kind: 'card',
                slide_id: 'a',
                chapter_id: 'c',
                title: 'Homework',
                source: { slide_type: 'ASSIGNMENT', doc_type: '' },
                state: {},
            },
        });
        expect(card({ id: 'b', source_type: 'ASSESSMENT' })?.type).toBe('assessment');
        expect(card({ id: 'c', source_type: 'SCORM' })?.type).toBe('scorm');
        expect(card({ id: 'd', source_type: 'SOMETHING_NEW' })?.type).toBe('other');
        const doc = (type: string) =>
            card({ id: 'x', source_type: 'DOCUMENT', document_slide: { type, data: 'd' } });
        expect(doc('CODE')).toMatchObject({ kind: 'card', type: 'code' });
        expect(doc('JUPYTER')?.type).toBe('jupyter');
        expect(doc('SCRATCH')?.type).toBe('scratch');
        expect(doc('SPREADSHEET')?.type).toBe('spreadsheet');
        expect(doc('FLASHCARDS')?.type).toBe('activity');
        expect(doc('BRAND_NEW')?.type).toBe('other');
        expect(doc('CODE')?.data).toMatchObject({
            source: { slide_type: 'DOCUMENT', doc_type: 'CODE' },
        });
        // A slide with nothing in it yet still shows, as a card of its type.
        expect(
            card({ id: 'e', source_type: 'DOCUMENT', document_slide: { type: 'PDF', data: ' ' } })
        ).toMatchObject({ kind: 'card', type: 'pdf' });
        expect(card({ id: 'q', source_type: 'QUIZ' })).toMatchObject({
            kind: 'card',
            type: 'quiz',
        });
        expect(card({ id: 'h', source_type: 'HTML_VIDEO' })?.type).toBe('ai_video');
        expect(cardTypeOf({ slide_type: 'DOCUMENT', doc_type: 'JUPYTER' })).toBe('jupyter');
        expect(itemTypeOf(doc('CODE')!.data!)).toBe('code');
    });

    it('leaves out only what is gone', () => {
        expect(
            boardItemForSlide(
                {
                    id: 'x',
                    status: 'DELETED',
                    source_type: 'DOCUMENT',
                    document_slide: { type: 'PDF', data: 'd' },
                },
                null
            )
        ).toBeNull();
        expect(boardItemForSlide({ source_type: 'QUIZ' }, null)).toBeNull();
        expect(boardItemForSlide(null, null)).toBeNull();
    });

    it('lists a chapter in lecture order', () => {
        const items = boardItemsForSlides(
            [
                {
                    id: 'b',
                    slide_order: 2,
                    source_type: 'DOCUMENT',
                    document_slide: { type: 'PDF', data: 'f' },
                },
                { id: 'q', slide_order: 1, source_type: 'QUIZ' },
                { id: 'gone', slide_order: 1, status: 'DELETED', source_type: 'QUIZ' },
                {
                    id: 'a',
                    slide_order: 0,
                    source_type: 'DOCUMENT',
                    document_slide: { type: 'PPT_ANIM', data: 'u/' },
                },
            ],
            'c'
        );
        expect(items.map((item) => item.slideId)).toEqual(['a', 'q', 'b']);
        expect(boardItemsForSlides(null, 'c')).toEqual([]);
    });

    it('searches titles by every word typed', () => {
        expect(matchesSearch('Fractions and Decimals', 'frac dec')).toBe(true);
        expect(matchesSearch('Fractions and Decimals', 'DECIMALS')).toBe(true);
        expect(matchesSearch('Fractions', 'frac algebra')).toBe(false);
        expect(matchesSearch('Anything', '  ')).toBe(true);
    });

    it('knows placeholder names', () => {
        expect(isPlaceholderName('DEFAULT')).toBe(true);
        expect(isPlaceholderName(' default ')).toBe(true);
        expect(isPlaceholderName('')).toBe(true);
        expect(isPlaceholderName('Physics')).toBe(false);
    });
});

describe('tools', () => {
    it('maps the toolbar onto the editor and back', () => {
        expect(editorToolFor('select')).toBe('selection');
        expect(editorToolFor('pen')).toBe('freedraw');
        expect(editorToolFor('highlighter')).toBe('freedraw');
        expect(editorToolFor('arrow')).toBe('arrow');
        expect(boardToolFromEditor('freedraw', 'highlighter')).toBe('highlighter');
        expect(boardToolFromEditor('freedraw', 'select')).toBe('pen');
        expect(boardToolFromEditor('selection', 'rectangle')).toBe('select');
        expect(boardToolFromEditor('image', 'pen')).toBeNull();
    });

    it('makes the highlighter see-through and the pen solid', () => {
        expect(strokeStyleFor('highlighter', 'black').currentItemOpacity).toBe(40);
        expect(strokeStyleFor('pen', 'red')).toMatchObject({
            currentItemOpacity: 100,
            currentItemStrokeWidth: 2,
        });
    });
});
