/**
 * Off-screen rendering of an HTML page that brings its own CSS (AI-designed
 * document slides), for PDF capture.
 *
 * Such a page must never be injected into the app's own document: its
 * `body`, `h1`, `*` … rules would restyle the whole admin screen for as long as
 * the export runs. It gets its own document inside a hidden iframe instead.
 */

const FRAME_WIDTH_PX = 794; // A4 width at 96 dpi
const FRAME_HEIGHT_PX = 1123; // A4 height — what `vh` units resolve against
const ASSET_TIMEOUT_MS = 8000;

// Jump CSS animations straight to their end state, so entrance effects aren't
// captured half-faded. The `summary` rule stops html2canvas drawing the
// disclosure marker as a list number.
const CAPTURE_CSS = `*, *::before, *::after {
    animation-duration: 0s !important;
    animation-delay: 0s !important;
    transition: none !important;
}
summary { display: block !important; }`;

export const hasOwnStyles = (html: string): boolean =>
    /<style[\s>]|<link\b[^>]*rel=["']?stylesheet/i.test(html);

const withTimeout = (promise: Promise<unknown>) =>
    Promise.race([promise, new Promise((resolve) => setTimeout(resolve, ASSET_TIMEOUT_MS))]);

const prepareSource = (html: string): string => {
    // A DOMParser document is inert: nothing loads or runs while we edit it.
    const doc = new DOMParser().parseFromString(html, 'text/html');
    doc.querySelectorAll('script').forEach((script) => script.remove());
    doc.querySelectorAll('img').forEach((img) => {
        img.setAttribute('crossorigin', 'anonymous');
        img.setAttribute('loading', 'eager');
    });
    // Nobody can click a PDF open, so hints and answers are printed expanded.
    doc.querySelectorAll('details').forEach((details) => details.setAttribute('open', ''));
    const captureStyle = doc.createElement('style');
    captureStyle.textContent = CAPTURE_CSS;
    doc.head.appendChild(captureStyle);
    return `<!DOCTYPE html>${doc.documentElement.outerHTML}`;
};

/**
 * Tops (px from the page start) of the blocks a PDF page may break before. Only
 * blocks too tall to move to the next page whole are opened up.
 */
const collectBreakTops = (parent: Element, scrollY: number, tops: number[] = []): number[] => {
    for (const child of Array.from(parent.children)) {
        const rect = child.getBoundingClientRect();
        if (rect.height === 0) continue;
        tops.push(rect.top + scrollY);
        if (rect.height > FRAME_HEIGHT_PX / 3) collectBreakTops(child, scrollY, tops);
    }
    return tops;
};

export const mountHtmlPageFrame = async (html: string) => {
    const frame = document.createElement('iframe');
    // No allow-scripts: the page's scripts and inline handlers stay off.
    // allow-same-origin lets us read its document for the capture.
    frame.setAttribute('sandbox', 'allow-same-origin');
    frame.setAttribute('aria-hidden', 'true');
    frame.tabIndex = -1;
    frame.style.position = 'fixed';
    frame.style.top = '0';
    frame.style.left = '-10000px';
    frame.style.width = `${FRAME_WIDTH_PX}px`;
    frame.style.height = `${FRAME_HEIGHT_PX}px`;
    frame.style.border = '0';

    const remove = () => frame.remove();

    try {
        const loaded = new Promise((resolve) => frame.addEventListener('load', resolve));
        frame.srcdoc = prepareSource(html);
        document.body.appendChild(frame);
        await withTimeout(loaded);

        const doc = frame.contentDocument;
        if (!doc?.body) throw new Error('Could not render the page for PDF export');

        await withTimeout(
            Promise.all([
                doc.fonts?.ready,
                ...Array.from(doc.images).map((img) => img.decode().catch(() => undefined)),
            ])
        );

        const root = doc.documentElement;
        return {
            element: root,
            width: root.scrollWidth,
            height: root.scrollHeight,
            windowHeight: FRAME_HEIGHT_PX,
            blockTops: collectBreakTops(doc.body, frame.contentWindow?.scrollY ?? 0),
            remove,
        };
    } catch (error) {
        remove();
        throw error;
    }
};
