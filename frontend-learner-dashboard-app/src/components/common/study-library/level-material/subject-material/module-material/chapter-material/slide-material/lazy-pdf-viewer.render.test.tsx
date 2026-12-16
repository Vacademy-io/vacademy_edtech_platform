// @vitest-environment jsdom
import { act, createRef, forwardRef, useImperativeHandle } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const jump = vi.hoisted(() => vi.fn());
const seen = vi.hoisted(() => ({ props: null as null | Record<string, unknown> }));

// Stands in for the real viewer (pdf.js is too heavy for a unit test): same props + ref shape.
vi.mock("./pdf-viewer-component", () => ({
    PdfViewerComponent: forwardRef<{ jumpToPage: (n: number) => void }, Record<string, unknown>>((props, ref) => {
        seen.props = props;
        useImperativeHandle(ref, () => ({ jumpToPage: jump }), []);
        return <div data-testid="real-viewer">{String(props.pdfUrl)}</div>;
    }),
}));

import { PdfViewerComponent } from "./lazy-pdf-viewer";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

describe("lazy PdfViewerComponent", () => {
    let host: HTMLDivElement;
    let root: Root;
    beforeEach(() => {
        host = document.createElement("div");
        document.body.appendChild(host);
        root = createRoot(host);
        jump.mockReset();
        seen.props = null;
    });
    afterEach(() => {
        act(() => root.unmount());
        host.remove();
    });

    it("shows a spinner first, then the real viewer with every prop passed through", async () => {
        const onLoad = vi.fn();
        const onPage = vi.fn();
        act(() => {
            root.render(
                <PdfViewerComponent
                    pdfUrl="https://x/y.pdf"
                    handleDocumentLoad={onLoad}
                    handlePageChange={onPage}
                    initialPage={3}
                    classNotesSlideId="s1"
                />
            );
        });
        expect(host.querySelector('[data-testid="real-viewer"]')).toBeNull();
        expect(host.querySelector(".animate-spin")).not.toBeNull();

        await act(async () => {
            await new Promise((r) => setTimeout(r, 0));
        });

        expect(host.querySelector('[data-testid="real-viewer"]')?.textContent).toBe("https://x/y.pdf");
        expect(host.querySelector(".animate-spin")).toBeNull();
        expect(seen.props).toMatchObject({
            pdfUrl: "https://x/y.pdf",
            handleDocumentLoad: onLoad,
            handlePageChange: onPage,
            initialPage: 3,
            classNotesSlideId: "s1",
        });
    });

    it("hands the caller's ref to the real viewer once it has loaded", async () => {
        const ref = createRef<{ jumpToPage: (n: number) => void }>();
        act(() => {
            root.render(
                <PdfViewerComponent ref={ref} pdfUrl="u" handleDocumentLoad={() => {}} handlePageChange={() => {}} />
            );
        });
        await act(async () => {
            await new Promise((r) => setTimeout(r, 0));
        });
        ref.current?.jumpToPage(7);
        expect(jump).toHaveBeenCalledWith(7);
    });
});
