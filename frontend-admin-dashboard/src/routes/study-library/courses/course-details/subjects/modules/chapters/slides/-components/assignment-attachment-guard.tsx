import { lazy, Suspense, useState, type ReactNode, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { useSlideDownloadAccess } from '@/hooks/useSlideDownloadAccess';
import { attachmentActionFor } from './assignment-attachment-access';

const PDFViewer = lazy(() => import('./pdf-viewer'));

/**
 * Wraps the assignment's task description. For a role whose downloads are off,
 * the homework file no longer opens in a browser tab (where it can be saved):
 * a PDF opens in the app without Download / Print, any other file is blocked.
 * Like the rest of Content Protection this is a deterrent, not a lock.
 */
export function AssignmentAttachmentGuard({ children }: { children: ReactNode }) {
    const { t } = useTranslation('studyLibraryAssignmentPreview');
    const { canDownload, isResolved } = useSlideDownloadAccess();
    const [preview, setPreview] = useState<{ url: string; name: string } | null>(null);

    // Capture phase: runs before the editor's own handler, which opens links itself.
    const guard = (event: SyntheticEvent) => {
        const target = event.target as HTMLElement;
        const anchor = target.closest?.('a[href]') as HTMLAnchorElement | null;
        if (!anchor) return;
        const name = anchor.getAttribute('name') || anchor.textContent?.trim() || '';
        const action = attachmentActionFor(
            {
                href: anchor.href,
                name,
                isAttachment: anchor.getAttribute('data-attachment') === 'true',
                mimeType: anchor.getAttribute('type') || undefined,
            },
            // Until the setting has loaded, hold file links back rather than leak one.
            (typeKey) => isResolved && canDownload(typeKey)
        );
        if (action === 'allow') return;
        event.preventDefault();
        event.stopPropagation();
        if (event.type !== 'click' || !isResolved) return;
        if (action === 'preview') setPreview({ url: anchor.href, name });
        else toast.info(t('taskDescription.fileDownloadOff'));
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
