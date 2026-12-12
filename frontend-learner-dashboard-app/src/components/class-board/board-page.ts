/**
 * The document a page item (an HTML or rich-text slide) is shown as inside its
 * sandboxed frame. The frame has an opaque origin, so it reports its own
 * height by message; the board then scrolls the whole frame inside its box.
 * Pure — see the tests.
 */

export const PAGE_HEIGHT_MESSAGE = 'vboard-page-height';
/** A page taller than this is cut off (a runaway layout must not make a giant frame). */
export const PAGE_MAX_HEIGHT = 30000;

// Reports the document height, opens links in a new tab, and shows content
// that only fades in on scroll (the frame itself never scrolls).
const PAGE_SCRIPT = `<script>(function(){
function post(){try{var b=document.body;var h=Math.max(document.documentElement.scrollHeight,b?b.scrollHeight:0);parent.postMessage({type:'${PAGE_HEIGHT_MESSAGE}',height:h},'*');}catch(e){}}
window.addEventListener('load',post);window.addEventListener('resize',post);
try{new ResizeObserver(post).observe(document.documentElement);}catch(e){}
setTimeout(post,300);setTimeout(post,1200);
document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[href]'):null;if(a){a.setAttribute('target','_blank');a.setAttribute('rel','noopener');}},true);
function reveal(){try{var els=document.querySelectorAll('body *');for(var i=0;i<els.length;i++){var el=els[i];if(el.offsetParent===null)continue;var cs=getComputedStyle(el);if(cs.visibility==='hidden')continue;if(parseFloat(cs.opacity)<0.05&&cs.transition&&cs.transition.indexOf('opacity')>-1){el.style.setProperty('opacity','1','important');el.style.setProperty('transform','none','important');}}post();}catch(e){}}
setTimeout(reveal,700);setTimeout(reveal,1800);
})();</script>`;

// Plain defaults for rich text that brings no styling of its own. Content of
// the frame's document, not app UI.
const PAGE_BASE_STYLE =
    '<style>html,body{margin:0;overflow:hidden}body{font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;font-size:18px;line-height:1.55;padding:24px;word-wrap:break-word}img,video,svg,canvas{max-width:100%;height:auto}table{border-collapse:collapse;max-width:100%}td,th{border:1px solid #d4d4d4;padding:6px 10px}pre{white-space:pre-wrap}</style>'; // design-lint-ignore: styles of the embedded document

function isFullDocument(html: string): boolean {
    return /<html[\s>]/i.test(html) || /<body[\s>]/i.test(html);
}

/**
 * The frame's srcdoc. A full document (creative HTML) is kept as written, with
 * the reporter added; a fragment (rich text) is wrapped with plain defaults.
 */
export function pageDocument(html: string | null | undefined): string {
    const content = html || '';
    if (isFullDocument(content)) {
        // The frame is shown whole and scrolled from outside: it must not scroll itself.
        const noScroll = '<style>html,body{overflow:hidden !important}</style>';
        const withStyle = /<\/head>/i.test(content)
            ? content.replace(/<\/head>/i, `${noScroll}</head>`)
            : `${noScroll}${content}`;
        return /<\/body>/i.test(withStyle)
            ? withStyle.replace(/<\/body>/i, `${PAGE_SCRIPT}</body>`)
            : `${withStyle}${PAGE_SCRIPT}`;
    }
    return `<!DOCTYPE html><html><head><meta charset="utf-8">${PAGE_BASE_STYLE}</head><body>${content}${PAGE_SCRIPT}</body></html>`;
}

/** The height a frame's message reports, or null when the message is not one of ours. */
export function readPageHeight(data: unknown): number | null {
    if (!data || typeof data !== 'object') return null;
    const message = data as { type?: unknown; height?: unknown };
    if (message.type !== PAGE_HEIGHT_MESSAGE) return null;
    const height = message.height;
    if (typeof height !== 'number' || !isFinite(height) || height <= 0) return null;
    return Math.min(PAGE_MAX_HEIGHT, Math.ceil(height));
}

/** Where a page may be scrolled to: inside its content. */
export function clampScroll(y: number, contentHeight: number, boxHeight: number): number {
    const max = Math.max(0, Math.floor(contentHeight - boxHeight));
    const value = typeof y === 'number' && isFinite(y) ? Math.floor(y) : 0;
    return Math.min(max, Math.max(0, value));
}

/** One tap on the strip's arrows moves most of a screenful. */
export function scrollStep(boxHeight: number): number {
    return Math.max(40, Math.round(boxHeight * 0.7));
}
