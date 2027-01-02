import type { TFunction } from 'i18next';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

import { toast } from 'sonner';
import type { Slide } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-hooks/use-slides';
import { createAutosaveFailureNotice } from '../autosave-failure-notice';
import { autosavePresentationSlide } from '../autosave-presentation';

const PUBLISHED_TEXT = 'slideEditor:presentation.autoPublished';
const GENERAL_ERROR = 'slideEditor:presentation.saveError';
const REFUSED = 'You can edit only the slides of your own batches.';
const APPROVAL_TRIGGER = 'triggerApprovalButton';

const t = ((key: string) => key) as unknown as TFunction;

const refused = (data: unknown) =>
    Object.assign(new Error('Request failed with status code 403'), {
        response: { status: 403, data },
    });

const slide = (status: string): Slide =>
    ({
        id: 'slide-1',
        source_id: 'doc-1',
        source_type: 'DOCUMENT',
        title: 'Forces',
        image_file_id: '',
        description: 'Week 2',
        status,
        slide_order: 3,
        document_slide: {
            id: 'doc-1',
            type: 'PRESENTATION',
            data: 'file-old',
            title: 'Forces',
            cover_file_id: '',
            total_pages: 1,
            published_data: 'file-published',
            published_document_total_pages: 1,
        },
        is_loaded: true,
        new_slide: false,
    }) as Slide;

beforeEach(() => {
    vi.mocked(toast.success).mockClear();
    vi.mocked(toast.error).mockClear();
    localStorage.removeItem(APPROVAL_TRIGGER);
});

describe('presentation autosave where every save publishes for review', () => {
    it('does not say published when the save is refused, and shows the reason', async () => {
        const save = vi.fn().mockRejectedValue(refused({ ex: REFUSED }));

        const result = await autosavePresentationSlide({
            slide: slide('DRAFT'),
            fileId: 'file-new',
            autoPublish: true,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(save).toHaveBeenCalledTimes(1);
        expect(toast.success).not.toHaveBeenCalled();
        expect(localStorage.getItem(APPROVAL_TRIGGER)).toBeNull();
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(toast.error).toHaveBeenCalledWith(REFUSED);
        // Nothing to put into the local slide: it keeps its draft status and old file.
        expect(result).toBeNull();
    });

    it('shows the general save error when the failure carries no sentence', async () => {
        const save = vi.fn().mockRejectedValue(new Error('Network Error'));

        await autosavePresentationSlide({
            slide: slide('DRAFT'),
            fileId: 'file-new',
            autoPublish: true,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(toast.success).not.toHaveBeenCalled();
        expect(toast.error).toHaveBeenCalledWith(GENERAL_ERROR);
    });

    it('says published only after the save has gone through', async () => {
        const seenWhileSaving: Array<string | null> = [];
        const save = vi.fn(async () => {
            seenWhileSaving.push(
                vi.mocked(toast.success).mock.calls.length ? 'toast shown' : null,
                localStorage.getItem(APPROVAL_TRIGGER)
            );
        });

        const result = await autosavePresentationSlide({
            slide: slide('DRAFT'),
            fileId: 'file-new',
            autoPublish: true,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(seenWhileSaving).toEqual([null, null]);
        expect(toast.success).toHaveBeenCalledTimes(1);
        expect(toast.success).toHaveBeenCalledWith(PUBLISHED_TEXT);
        expect(localStorage.getItem(APPROVAL_TRIGGER)).not.toBeNull();
        expect(toast.error).not.toHaveBeenCalled();

        expect(save).toHaveBeenCalledWith({
            id: 'slide-1',
            title: 'Forces',
            image_file_id: '',
            description: 'Week 2',
            slide_order: null,
            document_slide: {
                id: 'doc-1',
                type: 'PRESENTATION',
                data: 'file-new',
                title: 'Forces',
                cover_file_id: '',
                total_pages: 1,
                published_data: 'file-new',
                published_document_total_pages: 1,
            },
            status: 'PUBLISHED',
            new_slide: false,
            notify: false,
        });
        expect(result?.status).toBe('PUBLISHED');
        expect(result?.document_slide?.data).toBe('file-new');
        expect(result?.document_slide?.published_data).toBe('file-new');
    });

    it('says nothing more for a slide that is already published', async () => {
        const save = vi.fn().mockResolvedValue(undefined);

        const result = await autosavePresentationSlide({
            slide: slide('PUBLISHED'),
            fileId: 'file-new',
            autoPublish: true,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(toast.success).not.toHaveBeenCalled();
        expect(localStorage.getItem(APPROVAL_TRIGGER)).toBeNull();
        expect(result?.status).toBe('PUBLISHED');
    });

    it('shows a refusal once while the autosave keeps failing, and again after a save', async () => {
        const notice = createAutosaveFailureNotice();
        const save = vi.fn().mockRejectedValue(refused({ ex: REFUSED }));
        const attempt = (fileId: string) =>
            autosavePresentationSlide({
                slide: slide('DRAFT'),
                fileId,
                autoPublish: true,
                save,
                notice,
                t,
            });

        await attempt('file-2');
        await attempt('file-3');
        await attempt('file-4');
        expect(save).toHaveBeenCalledTimes(3);
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(toast.success).not.toHaveBeenCalled();

        save.mockResolvedValueOnce(undefined);
        await attempt('file-5');
        expect(toast.success).toHaveBeenCalledTimes(1);

        await attempt('file-6');
        expect(toast.error).toHaveBeenCalledTimes(2);
    });
});

describe('presentation autosave where publishing is a separate step', () => {
    it('keeps a draft a draft and never says published', async () => {
        const save = vi.fn().mockResolvedValue(undefined);

        const result = await autosavePresentationSlide({
            slide: slide('DRAFT'),
            fileId: 'file-new',
            autoPublish: false,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(save.mock.calls[0]?.[0]).toMatchObject({
            status: 'DRAFT',
            document_slide: { data: 'file-new', published_data: 'file-published' },
        });
        expect(result?.status).toBe('DRAFT');
        expect(result?.document_slide?.published_data).toBe('file-published');
        expect(toast.success).not.toHaveBeenCalled();
        expect(localStorage.getItem(APPROVAL_TRIGGER)).toBeNull();
    });

    it('marks an edited published slide as out of sync and keeps its published file', async () => {
        const save = vi.fn().mockResolvedValue(undefined);

        const result = await autosavePresentationSlide({
            slide: slide('PUBLISHED'),
            fileId: 'file-new',
            autoPublish: false,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(save.mock.calls[0]?.[0]).toMatchObject({
            status: 'UNSYNC',
            document_slide: { data: 'file-new', published_data: 'file-published' },
        });
        expect(result?.status).toBe('UNSYNC');
        expect(toast.success).not.toHaveBeenCalled();
    });

    it('shows the reason when the save is refused', async () => {
        const save = vi.fn().mockRejectedValue(refused({ ex: REFUSED }));

        const result = await autosavePresentationSlide({
            slide: slide('DRAFT'),
            fileId: 'file-new',
            autoPublish: false,
            save,
            notice: createAutosaveFailureNotice(),
            t,
        });

        expect(result).toBeNull();
        expect(toast.error).toHaveBeenCalledWith(REFUSED);
    });
});
