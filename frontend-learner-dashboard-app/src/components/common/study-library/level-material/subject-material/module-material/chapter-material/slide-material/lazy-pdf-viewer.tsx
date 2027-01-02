import { ComponentProps, forwardRef, lazy, Suspense } from "react";
import type { PdfViewerComponentRef } from "./pdf-viewer-component";

/**
 * Same component, same props and ref, but its code (pdf.js and the PDF viewer, ~0.5 MB) is
 * fetched when a viewer is first shown instead of with the first bundle. Use this where a PDF
 * appears only after a click or in a dialog (terms, report, a question's attachment).
 *
 * Not for the main slide reader (pdf-viewer.tsx), which calls `jumpToPage` through the ref a
 * moment after it mounts; that has to import the real component so the ref is there at once.
 */
const PdfViewerInner = lazy(() =>
    import("./pdf-viewer-component").then((m) => ({ default: m.PdfViewerComponent }))
);

type PdfViewerProps = ComponentProps<typeof PdfViewerInner>;

export const PdfViewerComponent = forwardRef<PdfViewerComponentRef, Omit<PdfViewerProps, "ref">>(
    (props, ref) => (
        <Suspense
            fallback={
                <div className="flex h-full min-h-48 w-full items-center justify-center">
                    <div className="size-8 animate-spin rounded-full border-2 border-primary-500 border-t-transparent" />
                </div>
            }
        >
            <PdfViewerInner {...props} ref={ref} />
        </Suspense>
    )
);
PdfViewerComponent.displayName = "PdfViewerComponent";
