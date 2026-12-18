import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogTopicsSettingsSection } from './BlogTopicsSettingsSection';

/**
 * Settings -> AI Settings -> Blog topics: the institute's own switch. Turning it on
 * the first time creates the researcher; later it resumes or pauses it.
 */

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (k: string) => k }) }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
let isAdmin = true;
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => isAdmin }));

const createTopicAgent = vi.fn(() => Promise.resolve({ agent: { id: 'a1', status: 'ACTIVE' } }));
const updateTopicAgent = vi.fn((p: { status: string }) =>
    Promise.resolve({ agent: { id: 'a1', ...p } })
);
vi.mock('@/routes/manage-pages/-services/blog-topics-api', () => ({
    getTopicAgent: vi.fn(),
    isNotAvailable: () => false,
    createTopicAgent: () => createTopicAgent(),
    updateTopicAgent: (p: { status: string }) => updateTopicAgent(p),
}));

let agentState: unknown = { agent: null };
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: () => ({ data: agentState, isLoading: false, isSuccess: true }),
    useMutation: ({ mutationFn }: { mutationFn: (v: boolean) => unknown }) => ({
        mutate: (v: boolean) => mutationFn(v),
        isPending: false,
    }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));

beforeEach(() => {
    isAdmin = true;
    agentState = { agent: null };
    createTopicAgent.mockClear();
    updateTopicAgent.mockClear();
});

describe('BlogTopicsSettingsSection', () => {
    it('turning it on the first time starts the researcher', () => {
        render(<BlogTopicsSettingsSection />);
        const sw = screen.getByRole('switch');
        expect(sw.getAttribute('aria-checked')).toBe('false');
        fireEvent.click(sw);
        expect(createTopicAgent).toHaveBeenCalled();
        expect(updateTopicAgent).not.toHaveBeenCalled();
    });

    it('when on, turning it off pauses it', () => {
        agentState = {
            agent: { id: 'a1', status: 'ACTIVE', last_daily_sweep: null },
            topic_counts: {},
        };
        render(<BlogTopicsSettingsSection />);
        const sw = screen.getByRole('switch');
        expect(sw.getAttribute('aria-checked')).toBe('true');
        fireEvent.click(sw);
        expect(updateTopicAgent).toHaveBeenCalledWith({ status: 'PAUSED' });
    });

    it('a paused researcher resumes instead of starting again', () => {
        agentState = { agent: { id: 'a1', status: 'PAUSED' } };
        render(<BlogTopicsSettingsSection />);
        fireEvent.click(screen.getByRole('switch'));
        expect(updateTopicAgent).toHaveBeenCalledWith({ status: 'ACTIVE' });
        expect(createTopicAgent).not.toHaveBeenCalled();
    });

    it('is read-only for someone who is not an admin', () => {
        isAdmin = false;
        render(<BlogTopicsSettingsSection />);
        expect((screen.getByRole('switch') as HTMLButtonElement).disabled).toBe(true);
        expect(screen.getByText('blogTopics.adminOnly')).toBeTruthy();
    });
});
