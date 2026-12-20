/** What a click on a link inside an assignment's task description should do. */
export type AttachmentAction = 'allow' | 'preview' | 'block';

const FILE_PATTERN = /\.(pdf|docx?|xlsx?|csv|pptx?|zip|rar|7z|txt)(\?|#|$)/i;
const PDF_PATTERN = /\.pdf(\?|#|$)/i;

/**
 * Homework files are plain links in the editor, so the per-role download
 * setting has to be applied to the link itself. PDFs follow both the
 * "Assignment" and the "PDF" switch, other files only the "Assignment" one.
 * A blocked PDF is still readable in the app, like a PDF slide. Links that are
 * not files (a website, a video) always open.
 */
export const attachmentActionFor = (
    link: { href: string; name: string; isAttachment: boolean; mimeType?: string },
    canDownload: (typeKey: string) => boolean
): AttachmentAction => {
    const isPdf =
        link.mimeType === 'application/pdf' ||
        PDF_PATTERN.test(link.name) ||
        PDF_PATTERN.test(link.href);
    const isFile =
        isPdf || link.isAttachment || FILE_PATTERN.test(link.name) || FILE_PATTERN.test(link.href);
    if (!isFile) return 'allow';
    const allowed = canDownload('ASSIGNMENT') && (!isPdf || canDownload('DOCUMENT_PDF'));
    if (allowed) return 'allow';
    return isPdf ? 'preview' : 'block';
};
