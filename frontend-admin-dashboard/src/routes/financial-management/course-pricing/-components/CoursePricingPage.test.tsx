import { expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';

// Node's own (unconfigured) Web Storage shadows happy-dom's here, so `localStorage` is undefined.
vi.hoisted(() => {
    const store = new Map<string, string>();
    vi.stubGlobal('localStorage', {
        getItem: (key: string) => store.get(key) ?? null,
        setItem: (key: string, value: string) => void store.set(key, value),
        removeItem: (key: string) => void store.delete(key),
    });
});
vi.mock('react-i18next', async (original) => ({
    ...(await original<object>()),
    useTranslation: () => ({ t: (key: string) => key }),
}));
vi.mock('@tanstack/react-router', async (original) => ({
    ...(await original<object>()),
    Link: ({ children }: { children: ReactNode }) => <span>{children}</span>,
}));
vi.mock('../-services/course-pricing', () => {
    const course = (name: string, types: string[], min: number, max: number, checks: string[]) => ({
        course_id: name,
        course_name: name,
        batch_count: 1,
        learner_count: 3,
        open_links: types.length,
        total_links: 2,
        types,
        prices: [{ currency: 'INR', min, max }],
        checks,
    });
    return {
        fetchCoursePricing: async () => [
            course('NEET', ['FREE', 'CPO'], 2400, 26000, ['DEFAULT_IS_FREE']),
            course('Board', ['ONE_TIME'], 1799, 1799, []),
        ],
    };
});

import { CoursePricingPage } from './CoursePricingPage';

it('shows free beside the price range, and narrows to what needs a check', async () => {
    render(
        <QueryClientProvider client={new QueryClient()}>
            <CoursePricingPage />
        </QueryClientProvider>
    );
    const range = await screen.findByText('₹2,400 – ₹26,000');
    expect(range.getAttribute('dir')).toBe('ltr');
    expect(range.parentElement?.textContent).toBe('payment.type.free · ₹2,400 – ₹26,000');
    expect(screen.getByText('₹1,799')).toBeTruthy();

    fireEvent.click(screen.getByText('views.check'));
    expect(screen.queryByText('Board')).toBeNull();
    expect(screen.getByText('NEET')).toBeTruthy();
});
