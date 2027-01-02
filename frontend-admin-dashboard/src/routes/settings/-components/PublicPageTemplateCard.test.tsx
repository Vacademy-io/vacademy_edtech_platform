import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { PublicPageTemplateCard } from './PublicPageTemplateCard';
import {
    PUBLIC_PAGE_CSS_MAX,
    PUBLIC_PAGE_HTML_MAX,
    PUBLIC_PAGE_TEMPLATE_IDS,
    type PublicPageSettings,
} from '@/services/live-session-settings';

vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (key: string) => key }),
}));

const setup = (value: PublicPageSettings) => {
    const onChange = vi.fn();
    render(<PublicPageTemplateCard value={value} onChange={onChange} />);
    return onChange;
};

describe('PublicPageTemplateCard', () => {
    it('shows nothing but the mode choice for the default page', () => {
        setup({ mode: 'default' });
        expect(screen.queryByRole('radio', { name: /templates\./ })).toBeNull();
        expect(screen.queryByText('publicPage.wording.title')).toBeNull();
    });

    it('lists every built-in template as a radio and reports the pick', () => {
        const onChange = setup({ mode: 'builtin' });
        const radios = screen.getAllByRole('radio', { name: /publicPage\.templates\./ });
        expect(radios).toHaveLength(PUBLIC_PAGE_TEMPLATE_IDS.length);
        fireEvent.click(radios[2]!);
        expect(onChange).toHaveBeenCalledWith({
            mode: 'builtin',
            templateId: PUBLIC_PAGE_TEMPLATE_IDS[2],
        });
    });

    it('asks for a pick until a template is chosen, then marks it selected', () => {
        const { rerender } = render(
            <PublicPageTemplateCard value={{ mode: 'builtin' }} onChange={vi.fn()} />
        );
        expect(screen.getByText('publicPage.builtin.pickOne')).toBeTruthy();
        rerender(
            <PublicPageTemplateCard
                value={{ mode: 'builtin', templateId: 'editorial' }}
                onChange={vi.fn()}
            />
        );
        expect(screen.queryByText('publicPage.builtin.pickOne')).toBeNull();
        expect(screen.getByText('publicPage.builtin.selected')).toBeTruthy();
    });

    it('caps the pasted html and css at the learner sanitiser limits', () => {
        setup({ mode: 'custom' });
        const [html, css] = screen.getAllByRole('textbox');
        expect(html?.getAttribute('maxlength')).toBe(String(PUBLIC_PAGE_HTML_MAX));
        expect(css?.getAttribute('maxlength')).toBe(String(PUBLIC_PAGE_CSS_MAX));
    });

    it('edits a wording override and removes it again when blanked', () => {
        const onChange = setup({ mode: 'builtin', templateId: 'editorial', labels: { about: 'More' } });
        fireEvent.click(screen.getByText('publicPage.wording.title'));
        const about = screen.getByDisplayValue('More');
        fireEvent.change(about, { target: { value: '' } });
        expect(onChange).toHaveBeenCalledWith({
            mode: 'builtin',
            templateId: 'editorial',
            labels: {},
        });
    });

    it('never offers a music control', () => {
        setup({ mode: 'builtin', templateId: 'editorial' });
        expect(screen.queryByText(/music/i)).toBeNull();
        expect(screen.queryByText(/sound/i)).toBeNull();
    });
});
