import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';

import strings from '../../../../../../../public/locales/en/studyLibraryCourseDetailsInviteDetailsComponent.json';

vi.hoisted(() => {
    const store = new Map<string, string>();
    vi.stubGlobal('localStorage', {
        getItem: (k: string) => store.get(k) ?? null,
        setItem: (k: string, v: string) => store.set(k, v),
        removeItem: (k: string) => store.delete(k),
        clear: () => store.clear(),
    });
});
// Strict for this screen's own words; the shared parts bring theirs from elsewhere.
vi.mock('react-i18next', async (original) => ({
    ...(await original<typeof import('react-i18next')>()),
    useTranslation: (ns: string) => ({
        t: (key: string, options?: Record<string, unknown>) => {
            if (ns !== 'studyLibraryCourseDetailsInviteDetailsComponent') return key;
            const read = (path: string) =>
                path
                    .split('.')
                    .reduce<unknown>((n, p) => (n as Record<string, unknown>)?.[p], strings);
            const value = read(key) ?? read(`${key}_${options?.count === 1 ? 'one' : 'other'}`);
            if (typeof value !== 'string') throw new Error(`Missing translation: ${key}`);
            return value.replace(/\{\{(\w+)\}\}/g, (_, n: string) => String(options?.[n] ?? ''));
        },
    }),
}));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: (pick: (s: unknown) => unknown) =>
        pick({ instituteDetails: { id: 'inst' } }),
}));
vi.mock('@/utils/institute-currency', () => ({ resolveInstituteCurrency: () => 'INR' }));
vi.mock('@/routes/manage-students/students-list/-providers/student-sidebar-provider', () => ({
    StudentSidebarProvider: ({ children }: { children: ReactNode }) => <>{children}</>,
}));
vi.mock('@/routes/manage-payments/-components/DueLearnerDetailSheet', () => ({
    DueLearnerDetailSheet: ({ learner }: { learner: { full_name: string; due: number } | null }) =>
        learner ? <div data-testid="sheet">{`${learner.full_name} ${learner.due}`}</div> : null,
}));
const api = vi.hoisted(() => ({ access: vi.fn(), summary: vi.fn(), learners: vi.fn() }));
vi.mock('@/routes/financial-management/student-fees/-services/student-fees', async (original) => ({
    ...(await original<object>()),
    fetchStudentFeesAccess: api.access,
    fetchFeeSummary: api.summary,
    fetchFeeLearners: api.learners,
}));

import { CoursePaymentsButton } from './course-payments-button';

const learner = (full_name: string, extra = {}) => ({
    user_id: full_name,
    full_name,
    course_name: 'Weekend link',
    payment_type: 'Enroll Invite',
    plan_count: 1,
    currency: 'INR',
    total: 0,
    paid: 0,
    pending: 0,
    overdue: 0,
    due_soon: 0,
    overdue_since: null,
    next_due_date: null,
    next_due_amount: null,
    status: 'NO_PLAN',
    ...extra,
});
/** Without the invisible marks that keep amounts in order in Arabic. */
const plain = (el: Element) => (el.textContent ?? '').replace(/[\u2068\u2069]/g, '');
const page = (content: unknown[]) => ({
    content,
    total_elements: content.length,
    total_pages: 1,
    number: 0,
    size: 10,
});
const show = (ids = ['ps-1']) =>
    render(
        <QueryClientProvider
            client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
            <CoursePaymentsButton packageSessionIds={ids} />
        </QueryClientProvider>
    );
const open = async () => fireEvent.click(await screen.findByText(strings.payments.button));

beforeEach(() => {
    api.access.mockReset().mockResolvedValue({ allowed: true });
    api.summary.mockReset().mockResolvedValue({
        learners: 2,
        due_soon_days: 30,
        statuses: [
            { status: 'OVERDUE', learners: 1 },
            { status: 'PAID', learners: 1 },
        ],
        money: [{ currency: 'INR', total: 50000, paid: 32000, pending: 18000, overdue: 8000 }],
    });
    api.learners.mockReset().mockResolvedValue(
        page([
            learner('Asha', {
                payment_type: 'Custom Installment',
                total: 26000,
                paid: 8000,
                pending: 18000,
                overdue: 8000,
                overdue_since: '2026-12-10',
                next_due_date: '2026-12-10',
                next_due_amount: 8000,
                status: 'OVERDUE',
            }),
            learner('Ravi', { total: 24000, paid: 24000, status: 'PAID' }),
        ])
    );
});
afterEach(cleanup);

describe('CoursePaymentsButton', () => {
    it('stays hidden without fee access, and never asks with no batch', async () => {
        api.access.mockResolvedValue({ allowed: false });
        show();
        await waitFor(() => expect(api.access).toHaveBeenCalled());
        expect(screen.queryByText(strings.payments.button)).toBeNull();
        cleanup();
        api.access.mockClear();
        show([]);
        expect(api.access).not.toHaveBeenCalled();
    });

    it('loads nothing about learners until it is opened, then only for these batches', async () => {
        show(['ps-1', 'ps-2']);
        const button = await screen.findByText(strings.payments.button);
        expect(api.learners).not.toHaveBeenCalled();
        fireEvent.click(button);
        await screen.findByText('Asha');
        expect(api.learners.mock.calls[0]?.[0].package_session_ids).toEqual(['ps-1', 'ps-2']);
        expect(api.summary.mock.calls[0]?.[0].package_session_ids).toEqual(['ps-1', 'ps-2']);
    });

    it('says how each learner joined, what they paid and what is next', async () => {
        show();
        await open();
        const asha = (await screen.findByText('Asha')).closest('button')!;
        expect(plain(asha)).toContain('Joined through Weekend link · Instalments');
        expect(plain(asha)).toContain('₹8,000 of ₹26,000 paid');
        expect(plain(asha)).toMatch(/₹8,000 overdue since .*2026/);
        const ravi = screen.getByText('Ravi').closest('button')!;
        expect(plain(ravi)).toBe('RaviJoined through Weekend link₹24,000 paid');
        fireEvent.click(asha);
        expect(screen.getByTestId('sheet').textContent).toBe('Asha 8000');
    });

    it('searches from the first page', async () => {
        show();
        await open();
        fireEvent.change(await screen.findByLabelText(strings.payments.search), {
            target: { value: ' asha ' },
        });
        await waitFor(() => expect(api.learners.mock.calls.at(-1)?.[0].search).toBe('asha'));
        expect(api.learners.mock.calls.at(-1)?.[1]).toBe(0);
    });

    it('offers a retry when the list fails', async () => {
        api.learners.mockRejectedValue(new Error('down'));
        show();
        await open();
        expect(
            await screen.findByText(strings.payments.loadError, {}, { timeout: 4000 })
        ).toBeTruthy();
    });
});
