import type { TFunction } from 'i18next';
import { toast } from 'sonner';
import { serverErrorText } from '@/lib/server-error-text';
import type {
    DocumentSlidePayload,
    Slide,
} from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-hooks/use-slides';
import type { AutosaveFailureNotice } from './autosave-failure-notice';

/** Read by the non-admin slides view, which then offers "send for approval". */
const APPROVAL_TRIGGER_KEY = 'triggerApprovalButton';

interface AutosavePresentationArgs {
    slide: Slide;
    /** The file the autosave has just uploaded. */
    fileId: string;
    /** True where every autosave publishes the presentation for review. */
    autoPublish: boolean;
    save: (payload: DocumentSlidePayload) => Promise<unknown>;
    notice: AutosaveFailureNotice;
    t: TFunction;
}

/**
 * Stores the file an autosave of a presentation slide uploaded. Returns the slide as it is after
 * the save, or null when the save failed.
 *
 * The "published for review" toast and the approval prompt come only once the save has gone
 * through. A failed save shows the server's sentence instead, else the general save error.
 */
export const autosavePresentationSlide = async ({
    slide,
    fileId,
    autoPublish,
    save,
    notice,
    t,
}: AutosavePresentationArgs): Promise<Slide | null> => {
    let status = slide.status || 'DRAFT';
    if (autoPublish) {
        status = 'PUBLISHED';
    } else if (slide.status === 'PUBLISHED') {
        // An edited published slide no longer matches its published copy.
        status = 'UNSYNC';
    }

    try {
        await save({
            id: slide.id,
            title: slide.title || '',
            image_file_id: '',
            description: slide.description || '',
            slide_order: null,
            document_slide: {
                id: slide.document_slide?.id || '',
                type: 'PRESENTATION',
                data: fileId,
                title: slide.document_slide?.title || '',
                cover_file_id: '',
                total_pages: 1,
                published_data:
                    status === 'PUBLISHED' ? fileId : slide.document_slide?.published_data || null,
                published_document_total_pages: 1,
            },
            status,
            new_slide: false,
            notify: false,
        });
    } catch (error) {
        console.error('Error auto-saving Excalidraw:', error);
        notice.failed(slide.id, serverErrorText(error) || t('slideEditor:presentation.saveError'));
        return null;
    }

    notice.saved(slide.id);
    if (autoPublish && slide.status !== 'PUBLISHED') {
        localStorage.setItem(APPROVAL_TRIGGER_KEY, Date.now().toString());
        toast.success(t('slideEditor:presentation.autoPublished'));
    }

    return {
        ...slide,
        status,
        document_slide: slide.document_slide
            ? {
                  ...slide.document_slide,
                  data: fileId,
                  published_data:
                      status === 'PUBLISHED' ? fileId : slide.document_slide.published_data,
              }
            : undefined,
    };
};
