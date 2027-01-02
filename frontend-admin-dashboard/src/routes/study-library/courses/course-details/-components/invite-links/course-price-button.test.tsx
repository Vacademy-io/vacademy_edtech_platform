import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

import strings from '../../../../../../../public/locales/en/studyLibraryCourseDetailsInviteDetailsComponent.json';

// Strict `t`: a missing key throws instead of showing up as a raw key.
const resolve = (key: string, options?: Record<string, unknown>): string => {
    const count = options?.count;
    const candidates =
        typeof count === 'number' ? [`${key}_${count === 1 ? 'one' : 'other'}`, key] : [key];
    for (const candidate of candidates) {
        const value = candidate
            .split('.')
            .reduce<unknown>(
                (node, part) => (node as Record<string, unknown> | undefined)?.[part],
                strings
            );
        if (typeof value === 'string')
            return value.replace(/\{\{(\w+)\}\}/g, (_, name: string) =>
                String(options?.[name] ?? '')
            );
    }
    throw new Error(`Missing translation: ${key}`);
};
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: resolve }) }));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({
        getDetailsFromPackageSessionId: ({ packageSessionId }: { packageSessionId: string }) => ({
            session: { session_name: `Session ${packageSessionId}` },
            level: { level_name: 'Level' },
        }),
    }),
}));
vi.mock('./configure-payment-dialog', () => ({
    ConfigurePaymentDialog: ({
        invite,
        packageSessionId,
    }: {
        invite: { name: string };
        packageSessionId: string;
    }) => <div data-testid="configure">{`${invite.name} @ ${packageSessionId}`}</div>,
}));
const fetchLinks = vi.fn();
vi.mock('../../-services/get-invite-links', () => ({
    handleFetchInviteLinks: (ids: string[], page: number, size: number) => ({
        queryKey: ['GET_INVITE_LINKS', ids, page, size, ''],
        queryFn: () => fetchLinks(size),
    }),
}));

import { CoursePriceButton } from './course-price-button';

const link = (name: string, type: string, price: number | null, extra = {}, batch = 'ps-1') => ({
    id: name,
    name,
    tag: '',
    package_session_ids: [batch],
    payment_summaries: [
        {
            package_session_id: batch,
            mapping_id: `m-${name}`,
            payment_option_id: `o-${name}`,
            payment_option_name: name,
            type,
            require_approval: false,
            plan_count: 1,
            min_price: price,
            max_price: price,
            currency: 'INR',
        },
    ],
    ...extra,
});
const DEFAULT = { tag: 'DEFAULT' };
const page = (content: unknown[], totalElements = content.length) => ({ content, totalElements });

const show = (ids = ['ps-1']) =>
    render(
        <QueryClientProvider
            client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
            <CoursePriceButton packageSessionIds={ids} />
        </QueryClientProvider>
    );

beforeEach(() => fetchLinks.mockReset());
afterEach(cleanup);

describe('CoursePriceButton', () => {
    it('shows the default price and how many other prices there are', async () => {
        fetchLinks.mockResolvedValue(
            page([link('Parts', 'CPO', 26000), link('Full', 'ONE_TIME', 24000, DEFAULT)])
        );
        show();
        const button = await screen.findByRole('button');
        expect(button.textContent).toContain('₹24,000');
        expect(button.textContent).not.toContain('.00');
        expect(button.textContent).toContain('One-time');
        expect(button.textContent).toContain('+1 more');
        expect(screen.queryByText(strings.price.title)).toBeNull();
    });

    it('lists every link when opened and opens the plan dialog for the one picked', async () => {
        fetchLinks.mockResolvedValue(
            page([link('Parts', 'CPO', 26000), link('Full', 'ONE_TIME', 24000, DEFAULT)])
        );
        show();
        fireEvent.click(await screen.findByRole('button'));
        expect(screen.getByText(/26,000.*Instalments/)).toBeTruthy();
        expect(screen.queryByText(strings.price.defaultIsFree)).toBeNull();
        fireEvent.click(screen.getByRole('button', { name: 'Change the payment plan of “Parts”' }));
        expect(screen.getByTestId('configure').textContent).toBe('Parts @ ps-1');
    });

    it('warns when the default link is free while another one charges', async () => {
        fetchLinks.mockResolvedValue(
            page([link('Paid', 'ONE_TIME', 500), link('Open', 'FREE', 0, DEFAULT)])
        );
        show();
        fireEvent.click(await screen.findByRole('button'));
        expect(screen.getByText(strings.price.defaultIsFree)).toBeTruthy();
    });

    it('does not warn across batches, and names each batch', async () => {
        fetchLinks.mockResolvedValue(
            page([
                link('Open', 'FREE', 0, DEFAULT, 'ps-1'),
                link('Paid', 'ONE_TIME', 500, DEFAULT, 'ps-2'),
            ])
        );
        show(['ps-1', 'ps-2']);
        fireEvent.click(await screen.findByRole('button'));
        expect(screen.queryByText(strings.price.defaultIsFree)).toBeNull();
        expect(screen.getByText('Session ps-2 · Level')).toBeTruthy();
    });

    it('leaves an ended link out of the button but marks it in the list', async () => {
        fetchLinks.mockResolvedValue(
            page([
                link('Old', 'ONE_TIME', 100, { ...DEFAULT, end_date: '2020-01-01' }),
                link('Now', 'ONE_TIME', 900),
            ])
        );
        show();
        const button = await screen.findByRole('button');
        expect(button.textContent).toContain('₹900');
        expect(button.textContent).not.toContain('more');
        fireEvent.click(button);
        expect(screen.getByText(strings.price.ended)).toBeTruthy();
    });

    it('reads the longer list so an old default link is not missed', async () => {
        const newer = Array.from({ length: 10 }, (_, i) => link(`New ${i}`, 'ONE_TIME', 100));
        const oldest = link('Oldest', 'ONE_TIME', 7000, DEFAULT);
        fetchLinks.mockImplementation((size: number) =>
            Promise.resolve(size === 10 ? page(newer, 11) : page([...newer, oldest], 11))
        );
        show();
        expect((await screen.findByRole('button')).textContent).toContain('₹7,000');
    });

    it('says so when there are no links, and offers a retry when loading fails', async () => {
        fetchLinks.mockResolvedValueOnce(page([]));
        show();
        fireEvent.click(await screen.findByText(strings.price.none));
        expect(screen.getByText(strings.price.noLinks)).toBeTruthy();
        cleanup();

        fetchLinks.mockRejectedValueOnce(new Error('down'));
        show();
        const retry = await screen.findByText(/Price did not load/);
        fetchLinks.mockResolvedValue(page([link('Full', 'ONE_TIME', 24000, DEFAULT)]));
        fireEvent.click(retry);
        expect(await screen.findByText(/24,000/)).toBeTruthy();
    });
});
