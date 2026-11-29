import { describe, expect, it } from 'vitest';
import {
    boardItemForSlide,
    boardItemsForSlides,
    isPlaceholderName,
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
        expect(draft?.data.source).toEqual({ file_id: 'draft-file' });
        const unsynced = boardItemForSlide(
            {
                id: 's',
                status: 'UNSYNC',
                source_type: 'DOCUMENT',
                document_slide: { type: 'PDF', data: null, published_data: 'pub-file' },
            },
            null
        );
        expect(unsynced?.data.source).toEqual({ file_id: 'pub-file' });
    });

    it('takes uploaded videos only', () => {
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
        expect(
            boardItemForSlide(
                {
                    id: 'yt',
                    source_type: 'VIDEO',
                    video_slide: { url: 'https://youtu.be/abc', source_type: 'VIDEO' },
                },
                'c'
            )
        ).toBeNull();
        expect(
            boardItemForSlide(
                {
                    id: 'vm',
                    source_type: 'VIDEO',
                    video_slide: { url: 'https://vimeo.com/12345', source_type: 'VIMEO' },
                },
                'c'
            )
        ).toBeNull();
    });

    it('leaves out everything else', () => {
        const doc = (type: string, extra = {}) => ({
            id: 'x',
            source_type: 'DOCUMENT',
            document_slide: { type, data: 'd' },
            ...extra,
        });
        expect(boardItemForSlide(doc('DOC'), null)).toBeNull();
        expect(boardItemForSlide(doc('PRESENTATION'), null)).toBeNull();
        expect(boardItemForSlide(doc('PDF', { status: 'DELETED' }), null)).toBeNull();
        expect(boardItemForSlide({ id: 'q', source_type: 'QUIZ' }, null)).toBeNull();
        expect(boardItemForSlide({ id: 'h', source_type: 'HTML_VIDEO' }, null)).toBeNull();
        expect(
            boardItemForSlide(
                { id: 'e', source_type: 'DOCUMENT', document_slide: { type: 'PDF', data: ' ' } },
                null
            )
        ).toBeNull();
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
                {
                    id: 'a',
                    slide_order: 0,
                    source_type: 'DOCUMENT',
                    document_slide: { type: 'PPT_ANIM', data: 'u/' },
                },
            ],
            'c'
        );
        expect(items.map((item) => item.slideId)).toEqual(['a', 'b']);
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
