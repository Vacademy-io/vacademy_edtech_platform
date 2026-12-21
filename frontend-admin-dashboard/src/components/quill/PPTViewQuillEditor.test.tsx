// @vitest-environment jsdom
import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { PPTViewQuillEditor } from './PPTViewQuillEditor';

describe('PPTViewQuillEditor', () => {
    it('drops scripts and event handlers from the question HTML', () => {
        const { container } = render(
            <PPTViewQuillEditor value={'<p>Hi</p><img src="x" onerror="alert(1)"><script>alert(2)</script>'} onChange={() => {}} />
        );
        const view = container.querySelector('.prose')!;
        expect(view.querySelector('script')).toBeNull();
        expect(view.querySelector('img')?.getAttribute('onerror')).toBeNull();
        expect(view.textContent).toContain('Hi');
    });

    it('keeps ordinary rich text as written', () => {
        const html =
            '<p><strong>Bold</strong> <em>and</em> <span style="color: red;">red</span></p>' +
            '<table><tbody><tr><td>1</td><td>2</td></tr></tbody></table>';
        const { container } = render(<PPTViewQuillEditor value={html} onChange={() => {}} />);
        expect(container.querySelector('.prose')!.innerHTML).toBe(html);
    });

    it('still renders maths from data-latex', () => {
        const { container } = render(
            <PPTViewQuillEditor value={'<p><span class="math-inline" data-latex="x^2"></span></p>'} onChange={() => {}} />
        );
        expect(container.querySelector('[data-latex] .katex')).not.toBeNull();
    });
});
