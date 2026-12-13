// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { isWebUrl, sanitizeContentHtml } from './sanitize-content-html';

const parse = (html: string) => {
    const d = document.createElement('div');
    d.innerHTML = html;
    return d;
};

describe('sanitizeContentHtml', () => {
    it('returns an empty string for empty input', () => {
        expect(sanitizeContentHtml(null)).toBe('');
        expect(sanitizeContentHtml(undefined)).toBe('');
        expect(sanitizeContentHtml('')).toBe('');
    });

    it('removes scripts, handler attributes and script URLs', () => {
        const out = sanitizeContentHtml(
            '<p>hi<script>x()</script></p><img src="a.png" onerror="x()"><a href="javascript:x()">l</a>' +
                '<svg onload="x()"><a href="vbscript:x"><text>t</text></a></svg>' +
                '<svg><foreignObject><img src="b.png" onerror="x()"><script>x()</script></foreignObject></svg>' +
                '<iframe src="javascript:x()"></iframe><iframe srcdoc="<script>x()</script>" src="https://a.com"></iframe>' +
                '<object data="data:text/html,x"></object><embed src="javascript:x()">' +
                '<base href="https://evil.example/"><meta http-equiv="refresh" content="0;url=https://evil.example">'
        );
        expect(out).not.toContain('script');
        expect(out).not.toContain('onerror');
        expect(out).not.toContain('onload');
        expect(out).not.toContain('srcdoc');
        expect(out).not.toContain('data:text/html');
        expect(out).not.toContain('<base');
        expect(out).not.toContain('<meta');
        expect(out).toContain('<img src="a.png">');
        // the https iframe stays, without its srcdoc
        expect(parse(out).querySelectorAll('iframe')).toHaveLength(1);
    });

    it('keeps iframes from any https host with their attributes', () => {
        const out = sanitizeContentHtml(
            '<iframe src="https://docs.google.com/forms/d/e/abc/viewform?embedded=true" width="640" height="800" frameborder="0" marginheight="0" marginwidth="0">Loading…</iframe>' +
                '<iframe loading="lazy" style="position:absolute;width:100%;height:100%" src="https://www.canva.com/design/abc/view?embed" allowfullscreen="allowfullscreen" allow="fullscreen"></iframe>' +
                '<iframe src="//www.geogebra.org/material/iframe/id/1"></iframe>'
        );
        const frames = parse(out).querySelectorAll('iframe');
        expect(frames).toHaveLength(3);
        expect(frames[0]!.getAttribute('src')).toContain('docs.google.com/forms');
        expect(frames[0]!.getAttribute('frameborder')).toBe('0');
        expect(frames[1]!.getAttribute('src')).toContain('www.canva.com');
        expect(frames[1]!.hasAttribute('allowfullscreen')).toBe(true);
        expect(frames[1]!.getAttribute('allow')).toBe('fullscreen');
        expect(frames[1]!.getAttribute('style')).toContain('position:absolute');
        expect(frames[0]!.hasAttribute('sandbox')).toBe(false);
    });

    it('keeps MathML including KaTeX semantics and annotation', () => {
        const html =
            '<span class="katex"><span class="katex-mathml"><math xmlns="http://www.w3.org/1998/Math/MathML"><semantics><mrow><msup><mi>x</mi><mn>2</mn></msup></mrow><annotation encoding="application/x-tex">x^2</annotation></semantics></math></span>' +
            '<span class="katex-html" aria-hidden="true"><span class="base"><span class="strut" style="height:0.8141em;"></span><span class="mord mathnormal">x</span></span></span></span>';
        const d = parse(sanitizeContentHtml(html));
        expect(d.querySelector('span.katex')).not.toBeNull();
        expect(d.querySelector('math msup mi')?.textContent).toBe('x');
        expect(d.querySelector('annotation')?.textContent).toBe('x^2');
        expect(d.querySelector('.strut')?.getAttribute('style')).toContain('height');
    });

    it('keeps SVG', () => {
        const d = parse(
            sanitizeContentHtml(
                '<svg width="10" height="10" viewBox="0 0 10 10"><g class="g"><path d="M0 0L10 10" stroke="red"/><circle cx="5" cy="5" r="2"/></g></svg>'
            )
        );
        expect(d.querySelector('svg path')?.getAttribute('d')).toBe('M0 0L10 10');
        expect(d.querySelector('svg circle')).not.toBeNull();
        expect(d.querySelector('svg')?.getAttribute('viewBox')).toBe('0 0 10 10');
    });

    it('keeps mermaid source blocks intact', () => {
        const src = 'graph TD\n  A[Start] --> B{Ok?}\n  B -->|yes| C';
        const html = `<pre class="mermaid" data-id="m1">${src.replace(/>/g, '&gt;')}</pre>`;
        const d = parse(sanitizeContentHtml(html));
        const pre = d.querySelector('pre.mermaid');
        expect(pre).not.toBeNull();
        expect(pre?.getAttribute('data-id')).toBe('m1');
        expect(pre?.textContent).toBe(src);
    });

    it('keeps rendered mermaid SVG with HTML labels', () => {
        const d = parse(
            sanitizeContentHtml(
                '<svg id="m"><style>#m .node rect{fill:#eee}</style><g class="node"><rect width="9" height="9"></rect>' +
                    '<foreignObject width="9" height="9"><div xmlns="http://www.w3.org/1999/xhtml" style="display:inline-block"><span class="nodeLabel">Start<br>here</span></div></foreignObject></g></svg>'
            ),
        );
        expect(d.querySelector('svg style')?.textContent).toContain('fill:#eee');
        expect(d.querySelector('svg span.nodeLabel')?.textContent).toBe('Starthere');
    });

    it('keeps style blocks, inline styles, classes, data attributes, media and tables', () => {
        const out = sanitizeContentHtml(
            '<style>.a{color:red}</style><div class="a" data-latex="x^2" style="color:blue">t</div>' +
                '<video controls src="https://cdn.example/v.mp4"></video><audio controls><source src="https://cdn.example/a.mp3"></audio>' +
                '<table><tr><td colspan="2">c</td></tr></table>'
        );
        expect(out).toContain('<style>.a{color:red}</style>');
        expect(out).toContain('data-latex="x^2"');
        expect(out).toContain('style="color:blue"');
        expect(out).toContain('<video');
        expect(out).toContain('<audio');
        expect(out).toContain('colspan="2"');
    });

    it('adds rel to links with a target', () => {
        const out = sanitizeContentHtml('<a href="https://a.com" target="_blank">l</a>');
        expect(out).toContain('rel="noopener noreferrer"');
    });
});

describe('isWebUrl', () => {
    it('accepts http(s) and relative URLs only', () => {
        expect(isWebUrl('https://a.com')).toBe(true);
        expect(isWebUrl('http://a.com')).toBe(true);
        expect(isWebUrl('//a.com/x')).toBe(true);
        expect(isWebUrl('/x')).toBe(true);
        expect(isWebUrl('javascript:x()')).toBe(false);
        expect(isWebUrl(' java\tscript:x()')).toBe(false);
        expect(isWebUrl('data:text/html,x')).toBe(false);
        expect(isWebUrl('')).toBe(false);
    });
});
