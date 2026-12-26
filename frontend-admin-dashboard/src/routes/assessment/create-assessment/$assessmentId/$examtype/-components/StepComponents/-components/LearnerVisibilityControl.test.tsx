import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LearnerVisibilityControl, isLearnerVisibilityStatus } from './LearnerVisibilityControl';

vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (key: string) => key }),
}));

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

vi.mock('@/lib/report-api-error', () => ({ reportApiError: vi.fn() }));

const setVisibility = vi.fn();
vi.mock('../../../-services/assessment-services', () => ({
    setAssessmentLearnerVisibility: (args: unknown) => setVisibility(args),
}));

const renderControl = (initialStatus: 'PUBLISHED' | 'HIDDEN') =>
    render(
        <QueryClientProvider client={new QueryClient()}>
            <LearnerVisibilityControl
                assessmentId="a1"
                instituteId="inst-1"
                initialStatus={initialStatus}
            />
        </QueryClientProvider>
    );

describe('LearnerVisibilityControl', () => {
    beforeEach(() => setVisibility.mockReset());

    it('hides a visible assessment, then offers to make it visible again', async () => {
        setVisibility.mockResolvedValue({ assessment_id: 'a1', assessment_status: 'HIDDEN' });
        renderControl('PUBLISHED');

        fireEvent.click(screen.getByText('learnerVisibility.hideButton'));

        await waitFor(() =>
            expect(setVisibility).toHaveBeenCalledWith({
                assessmentId: 'a1',
                instituteId: 'inst-1',
                hidden: true,
            })
        );
        await waitFor(() =>
            expect(screen.getByText('learnerVisibility.showButton')).toBeTruthy()
        );
        expect(screen.getByText('learnerVisibility.descriptionHidden')).toBeTruthy();
    });

    it('makes a hidden assessment visible again', async () => {
        setVisibility.mockResolvedValue({ assessment_id: 'a1', assessment_status: 'PUBLISHED' });
        renderControl('HIDDEN');

        fireEvent.click(screen.getByText('learnerVisibility.showButton'));

        await waitFor(() =>
            expect(setVisibility).toHaveBeenCalledWith({
                assessmentId: 'a1',
                instituteId: 'inst-1',
                hidden: false,
            })
        );
        await waitFor(() =>
            expect(screen.getByText('learnerVisibility.hideButton')).toBeTruthy()
        );
    });

    it('applies only to published or hidden assessments', () => {
        expect(isLearnerVisibilityStatus('PUBLISHED')).toBe(true);
        expect(isLearnerVisibilityStatus('HIDDEN')).toBe(true);
        expect(isLearnerVisibilityStatus('DRAFT')).toBe(false);
        expect(isLearnerVisibilityStatus(undefined)).toBe(false);
    });
});
