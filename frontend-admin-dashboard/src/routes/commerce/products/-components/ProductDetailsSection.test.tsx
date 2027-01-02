/** The product editor offers the shop's content block presets in "Add block"; a free code still works. */
import { FormProvider, useForm } from 'react-hook-form';
import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({ presets: [] as { code: string; title: { hi: string; en: string } }[] }));

vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('@/components/tiptap/TipTapEditor', () => ({
    TipTapEditor: ({ value }: { value: string }) => <div data-testid="block-editor">{value}</div>,
}));
vi.mock('@/routes/commerce/settings/-components/storefront-settings-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useContentBlockPresets: () => state.presets,
}));

import { emptyProductValues, type ProductFormValues } from '@/routes/commerce/-shared/product-form';
import { ProductDetailsSection } from './ProductDetailsSection';

function Harness() {
    const form = useForm<ProductFormValues>({ defaultValues: emptyProductValues() });
    return (
        <FormProvider {...form}>
            <ProductDetailsSection activeLocale="en" onLocaleChange={() => undefined} />
        </FormProvider>
    );
}

/** One remove button per content block (the description has an editor too). */
const editors = () => screen.queryAllByText('products.details.removeBlock');

describe('ProductDetailsSection content block presets', () => {
    beforeEach(() => {
        state.presets = [
            { code: 'care', title: { hi: 'देखभाल', en: 'Care' } },
            { code: 'story', title: { hi: '', en: '' } },
        ];
    });

    it('offers each preset once and names the block with its heading', () => {
        render(<Harness />);
        const offered = screen.getByTestId('block-presets');
        expect(offered.textContent).toContain('Care');
        expect(offered.textContent).toContain('story');

        fireEvent.click(screen.getByText('Care').closest('button')!);
        expect(editors()).toHaveLength(1);
        expect(screen.getByText('care')).toBeTruthy();
        expect(screen.getAllByText('Care')).toHaveLength(1);
        expect(screen.getByTestId('block-presets').textContent).not.toContain('Care');

        fireEvent.click(screen.getByText('story').closest('button')!);
        expect(editors()).toHaveLength(2);
        expect(screen.queryByTestId('block-presets')).toBeNull();
    });

    it('a free code is still allowed, and no presets means no preset row', () => {
        state.presets = [];
        render(<Harness />);
        expect(screen.queryByTestId('block-presets')).toBeNull();
        fireEvent.change(document.getElementById('translations.en.new_block')!, { target: { value: 'Size Guide' } });
        fireEvent.click(screen.getByText('products.details.addBlock').closest('button')!);
        expect(editors()).toHaveLength(1);
        expect(screen.getByText('size_guide')).toBeTruthy();
    });
});
