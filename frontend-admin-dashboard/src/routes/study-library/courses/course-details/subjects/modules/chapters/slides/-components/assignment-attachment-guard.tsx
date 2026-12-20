import { lazy, Suspense, useState, type ReactNode, type SyntheticEvent } from 'react';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { useSlideDownloadAccess } from '@/hooks/useSlideDownloadAccess';
import { isPdfAttachment } from './assignment-attachment-access';

const PDFViewer = lazy(() => import('./pdf-viewer'));

/**
 * Wraps the assignment's task description. For a role whose "Assignment PDF"
 * downloads are off, the homework PDF opens in the app without Download / Print
 * instead of in a browser tab, where it can be saved. Other links are untouched.
 * Like the rest of Content Protection this is a deterrent, not a lock.
 */
export function AssignmentAttachmentGuard({ children }: { children: ReactNode }) {
    const { canDownload, isResolved } = useSlideDownloadAccess();
    const [preview, setPreview] = useState<{ url: string; name: string } | null>(null);

    // Capture phase: runs before the editor's own handler, which opens links itself.
    const guard = (event: SyntheticEvent) => {
        const target = event.target as HTMLElement;
        const anchor = target.closest?.('a[href]') as HTMLAnchorElement | null;
        if (!anchor) return;
        const name = anchor.getAttribute('name') || anchor.textContent?.trim() || '';
        const mimeType = anchor.getAttribute('type') || undefined;
        if (!isPdfAttachment({ href: anchor.href, name, mimeType })) return;
        // Until the setting has loaded, hold the link back rather than leak the file.
        if (isResolved && canDownload('ASSIGNMENT_PDF')) return;
        event.preventDefault();
        event.stopPropagation();
        if (event.type === 'click' && isResolved) setPreview({ url: anchor.href, name });
    };

    return (
        <>
            <div
                onMouseDownCapture={guard}
                onClickCapture={guard}
                onAuxClickCapture={guard}
                onContextMenuCapture={guard}
                onDragStartCapture={guard}
            >
                {children}
            </div>
            <Dialog open={!!preview} onOpenChange={(open) => !open && setPreview(null)}>
                <DialogContent className="flex h-[85vh] w-[80vw] max-w-[80vw] flex-col gap-0 overflow-hidden p-0">
                    <DialogTitle className="truncate border-b border-neutral-200 px-4 py-3 pe-12 text-subtitle font-semibold">
                        {preview?.name}
                    </DialogTitle>
                    <div className="min-h-0 flex-1">
                        <Suspense fallback={null}>
                            {preview && <PDFViewer pdfUrl={preview.url} readOnly />}
                        </Suspense>
                    </div>
                </DialogContent>
            </Dialog>
        </>
    );
}
