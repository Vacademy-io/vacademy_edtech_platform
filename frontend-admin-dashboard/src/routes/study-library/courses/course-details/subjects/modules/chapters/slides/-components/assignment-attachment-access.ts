const PDF_PATTERN = /\.pdf(\?|#|$)/i;

/** True when a link in an assignment's task description is the homework PDF. */
export const isPdfAttachment = (link: { href: string; name: string; mimeType?: string }): boolean =>
    link.mimeType === 'application/pdf' ||
    PDF_PATTERN.test(link.name) ||
    PDF_PATTERN.test(link.href);
