/**
 * Translate course with the institute's side-by-side quiz translation switch: off
 * (the default) keeps the dialog as it was; on offers "Only quiz questions".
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

const estimate = {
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
};

const open = (quizTranslationEnabled?: boolean) =>
    render(
        <TranslateCourseDialog
            open
            onOpenChange={() => {}}
            packageSessionId="ps-1"
            courseId="c-1"
            quizTranslationEnabled={quizTranslationEnabled}
        />
    );

beforeEach(() => {
    vi.mocked(fetchTranslationEstimate).mockResolvedValue(estimate as never);
});
afterEach(() => {
    cleanup();
    vi.clearAllMocks();
});

describe('Translate course — institute quiz translation switch', () => {
    it('off (the default): whole course only, as before', async () => {
        open();
        expect(screen.queryByText('translation.dialog.scopeQuiz')).toBeNull();
        fireEvent.click(screen.getByText('translation.dialog.continue'));
        await waitFor(() => expect(fetchTranslationEstimate).toHaveBeenCalled());
        expect(vi.mocked(fetchTranslationEstimate).mock.calls[0]![0]).toMatchObject({
            scope: 'FULL',
        });
    });

    it('on: offers "Only quiz questions"', () => {
        open(true);
        expect(screen.getByText('translation.dialog.scopeQuiz')).toBeTruthy();
        expect(screen.getByText('translation.dialog.scopeFull')).toBeTruthy();
    });
});
