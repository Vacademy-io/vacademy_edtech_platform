import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Suspense } from 'react';
import { useForm, type UseFormReturn } from 'react-hook-form';
import type { InviteLinkFormValues } from './GenerateInviteLinkSchema';
import { PaymentPlansDialog } from './PaymentPlansDialog';

vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<typeof import('react-i18next')>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));

const option = (id: string, name: string, type: string, created_at: string) => ({
    id,
    name,
    type,
    created_at,
    payment_option_metadata_json: '{}',
    payment_plans: [{ id: `plan-${id}`, actual_price: 100, currency: 'INR' }],
});

const options = [
    option('new', 'B&WSSC -25k', 'ONE_TIME', '2026-12-17T10:48:03Z'),
    option('free', 'Combo Add-on (Free)', 'FREE', '2026-10-11T05:46:22Z'),
    ...Array.from({ length: 100 }, (_, i) =>
        option(`old-${i}`, `Old plan ${i}`, 'ONE_TIME', '2026-08-01T00:00:00Z')
    ),
];

let form: UseFormReturn<InviteLinkFormValues>;

const Harness = () => {
    form = useForm<InviteLinkFormValues>({
        defaultValues: { freePlans: [], paidPlans: [], showPlansDialog: true },
    });
    return <PaymentPlansDialog form={form} preserveSelection />;
};

describe('PaymentPlansDialog', () => {
    beforeEach(() => {
        const client = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity } } });
        client.setQueryData(['GET_PAYMENT_DETAILS', '', null], options);
        render(
            <QueryClientProvider client={client}>
                <Suspense fallback={null}>
                    <Harness />
                </Suspense>
            </QueryClientProvider>
        );
    });

    it('keeps the first plan picked when another card is clicked as the dialog closes', () => {
        // Both cards are held from before the first click: the dialog is still on
        // screen (fading out) when the second half of a double-click arrives.
        const wanted = screen.getByText('B&WSSC -25k');
        const other = screen.getByText('Combo Add-on (Free)');
        const closeAnimation = vi.spyOn(window, 'getComputedStyle');
        closeAnimation.mockImplementation(
            () => ({ animationName: Math.random().toString(), getPropertyValue: () => '' }) as never
        );
        fireEvent.click(wanted);
        expect(other.isConnected).toBe(true);
        fireEvent.click(other);
        closeAnimation.mockRestore();
        expect(form.getValues('selectedPlan')?.id).toBe('new');
        expect(form.getValues('showPlansDialog')).toBe(false);
    });

    it('draws a long list in steps, and search still reaches every plan', () => {
        expect(screen.getAllByText(/^Old plan/).length).toBeLessThan(40);
        expect(screen.queryByText('Old plan 99')).toBeNull();
        fireEvent.change(screen.getByLabelText('search.placeholder'), {
            target: { value: 'plan 99' },
        });
        expect(screen.getByText('Old plan 99')).toBeTruthy();
    });

    it('shows more plans on request', () => {
        const before = screen.getAllByText(/^Old plan/).length;
        fireEvent.click(screen.getByText('actions.showMore'));
        expect(screen.getAllByText(/^Old plan/).length).toBe(before + 30);
    });
});
