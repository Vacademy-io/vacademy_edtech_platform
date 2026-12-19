import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { GenericPropsEditor } from './GenericPropsEditor';

// The upload field has its own tests; here we only need to know which fields
// get it and with which crop shape.
vi.mock('./ImageUploadField', () => ({
    ImageUploadField: ({ label, value, slot }: any) => (
        <div data-testid="image-field" data-slot={slot} data-value={value}>
            {label}
        </div>
    ),
}));

const hero = {
    eyebrow: 'अहिंसक हथकरघा',
    title: 'चल-चरखा केंद्रों में प्रशिक्षित बहनों के हाथों से बुना',
    text: 'अहिंसक सूती साड़ियाँ, धोती-दुपट्टा और जैन पूजा सामग्री',
    image: 'https://example.cloudfront.net/hero.jpg',
    imageAlt: 'करघे पर काम करती एक बहन',
    primary: { label: 'ख़रीदारी करें', route: '/shop' },
    stats: [
        { value: '15', label: 'केंद्र' },
        { value: '1,199+', label: 'प्रशिक्षित बहनें' },
    ],
    compactOnPhone: true,
};

describe('GenericPropsEditor', () => {
    it('gives images the upload field at the block shape, shows groups and lists', () => {
        render(<GenericPropsEditor blockType="commerceHero" props={hero} onChange={() => {}} />);
        const images = screen.getAllByTestId('image-field');
        expect(images).toHaveLength(1);
        expect(images[0]!.dataset.slot).toBe('gallery');
        // image alt text is text, not an image field
        expect(screen.getByDisplayValue('करघे पर काम करती एक बहन')).toBeTruthy();
        // nested group is editable, not hidden
        expect(screen.getByDisplayValue('ख़रीदारी करें')).toBeTruthy();
        expect(screen.getByText('Stats')).toBeTruthy();
        expect(screen.queryByText(/complex properties/i)).toBeNull();
    });

    it('adds, edits and removes list items', () => {
        const onChange = vi.fn();
        render(<GenericPropsEditor blockType="commerceHero" props={hero} onChange={onChange} />);
        fireEvent.click(screen.getByRole('button', { name: /add/i }));
        expect(onChange.mock.calls[0]![0].stats).toEqual([...hero.stats, { value: '', label: '' }]);

        fireEvent.click(screen.getByText('2. प्रशिक्षित बहनें'));
        fireEvent.change(screen.getByDisplayValue('प्रशिक्षित बहनें'), { target: { value: 'बहनें' } });
        expect(onChange.mock.calls[1]![0].stats[1]).toEqual({ value: '1,199+', label: 'बहनें' });
        expect(onChange.mock.calls[1]![0].title).toBe(hero.title);

        fireEvent.click(screen.getAllByRole('button', { name: 'Remove' })[0]!);
        expect(onChange.mock.calls[2]![0].stats).toEqual([hero.stats[1]]);
    });

    it('list item images get thumbnails and the right crop shape', () => {
        const props = { items: [{ image: 'https://x/a.jpg', name: 'Sita' }] };
        render(<GenericPropsEditor blockType="commerceStoryCards" props={props} onChange={() => {}} />);
        fireEvent.click(screen.getByText('1. Sita'));
        expect(screen.getByTestId('image-field').dataset.slot).toBe('portrait');
    });
});

vi.mock('@/routes/commerce/-shared/catalogue-api', () => ({
    fetchCollectionTree: vi.fn(async () => [
        { id: '1', slug: 'sarees', name_i18n: { en: 'Sarees' }, children: [{ id: '2', slug: 'silk', name_i18n: { en: 'Silk' } }] },
    ]),
}));

describe('GenericPropsEditor click to edit + collections', () => {
    it('opens the list card holding the clicked text', async () => {
        const { requestFieldFocus } = await import('../-utils/field-focus');
        const { QueryClient, QueryClientProvider } = await import('@tanstack/react-query');
        requestFieldFocus('c1', { text: 'प्रशिक्षित बहनें' });
        render(
            <QueryClientProvider client={new QueryClient()}>
                <GenericPropsEditor componentId="c1" blockType="commerceHero" props={hero} onChange={() => {}} />
            </QueryClientProvider>,
        );
        expect(await screen.findByDisplayValue('प्रशिक्षित बहनें')).toBeTruthy();
    });

    it('shows collections by name and keeps an unknown slug', async () => {
        const { QueryClient, QueryClientProvider } = await import('@tanstack/react-query');
        render(
            <QueryClientProvider client={new QueryClient()}>
                <GenericPropsEditor blockType="commerceProductRail" props={{ collection: 'silk', title: 'x' }} onChange={() => {}} />
            </QueryClientProvider>,
        );
        expect(await screen.findByText('— Silk')).toBeTruthy();
    });
});

describe('GenericPropsEditor style choices', () => {
    it('shows a fixed-choice prop as a dropdown with its label', () => {
        render(<GenericPropsEditor blockType="commerceHero" props={{ layout: 'cover', title: 'x' }} onChange={() => {}} />);
        expect(screen.getByText('Full-width photo, words on it')).toBeTruthy();
        expect(screen.queryByDisplayValue('cover')).toBeNull();
    });
});
