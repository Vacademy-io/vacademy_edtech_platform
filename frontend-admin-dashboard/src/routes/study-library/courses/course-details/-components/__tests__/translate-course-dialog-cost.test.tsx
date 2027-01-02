/**
 * Translate course: the teacher sees how many credits the translation will use and
 * must confirm it before the job can start.
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup, waitFor } from '@testing-library/react';

vi.mock('@tanstack/react-router', () => ({ useNavigate: () => vi.fn() }));
vi.mock('@/components/common/ai-credits/TopUpModal', () => ({ TopUpModal: () => null }));
vi.mock('@/services/language-settings', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/services/language-settings')>()),
    getLanguageSetting: () => ({ content_source_locale: 'fr' }),
}));
vi.mock('@/services/translation/translation-services', () => ({
    fetchTranslationEstimate: vi.fn(),
    startCourseTranslation: vi.fn(),
}));

import {
    fetchTranslationEstimate,
    startCourseTranslation,
} from '@/services/translation/translation-services';
import { TranslateCourseDialog } from '../translate-course-dialog';

const estimate = (overrides: Record<string, unknown> = {}) => ({
    scope: 'FULL',
    estimated_credits: 1.84,
    breakdown: [],
    chars_considered: 9200,
    items_found: 64,
    items_to_translate: 58,
    items_free: 6,
    minimum_balance: 25,
    current_balance: 120,
    balance_after: 118.16,
    sufficient: true,
    ...overrides,
});

const open = () =>
    render(
        <TranslateCourseDialog
            open
            onOpenChange={() => {}}
            packageSessionId="ps-1"
            courseId="c-1"
        />
    );

beforeEach(() => {
    vi.mocked(fetchTranslationEstimate).mockResolvedValue(estimate() as never);
    vi.mocked(startCourseTranslation).mockResolvedValue({
        job_id: 'job-1',
        status: 'PENDING',
        current_stage: 'PENDING',
    } as never);
});
afterEach(() => {
    cleanup();
    vi.clearAllMocks();
});

describe('Translate course — credits confirmation', () => {
    it('asks for the estimate with the content language', async () => {
        open();
        fireEvent.click(screen.getByText('translation.dialog.continue'));
        await waitFor(() => expect(fetchTranslationEstimate).toHaveBeenCalled());
        expect(vi.mocked(fetchTranslationEstimate).mock.calls[0]![0]).toMatchObject({
            packageSessionId: 'ps-1',
            sourceLocale: 'fr',
        });
    });

    it('warns with the credits, and starts only after the teacher confirms', async () => {
        open();
        fireEvent.click(screen.getByText('translation.dialog.continue'));
        expect(await screen.findByText('translation.dialog.costWarning')).toBeTruthy();
        expect(screen.getByText('translation.dialog.costWarningFree')).toBeTruthy();
        expect(screen.getByText('translation.dialog.costWarningActual')).toBeTruthy();

        const start = screen.getByText('translation.dialog.confirm').closest('button')!;
        expect(start.hasAttribute('disabled')).toBe(true);
        fireEvent.click(start);
        expect(startCourseTranslation).not.toHaveBeenCalled();

        fireEvent.click(screen.getByRole('checkbox'));
        await waitFor(() => expect(start.hasAttribute('disabled')).toBe(false));
        fireEvent.click(start);
        await waitFor(() => expect(startCourseTranslation).toHaveBeenCalledTimes(1));
    });

    it('shows no confirmation when the balance does not cover it (top up instead)', async () => {
        vi.mocked(fetchTranslationEstimate).mockResolvedValue(
            estimate({ sufficient: false }) as never
        );
        open();
        fireEvent.click(screen.getByText('translation.dialog.continue'));
        expect(await screen.findByText('translation.dialog.insufficientCredits')).toBeTruthy();
        expect(screen.queryByRole('checkbox')).toBeNull();
        expect(screen.getByText('translation.dialog.topUp')).toBeTruthy();
    });
});
