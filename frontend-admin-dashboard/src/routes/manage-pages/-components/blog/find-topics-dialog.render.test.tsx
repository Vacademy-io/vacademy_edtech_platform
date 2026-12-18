import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { FindTopicsDialog } from './FindTopicsDialog';

/**
 * "Find topics" on the New post form: the researcher's suggestions, one click
 * fills the form. Until an admin turns it on in AI Settings, it says where.
 */

vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('../../-hooks/use-catalogue-permissions', () => ({
    useCataloguePermissions: () => ({ canWrite: true, canPublish: true }),
}));

const suggestion = {
    id: 'topic-1',
    kind: 'NEW',
    status: 'SUGGESTED',
    title: 'Allen vs Aakash for NEET droppers',
    blog_type: 'COMPARISON',
    blog_type_label: 'Comparison',
    target_keyword: 'allen vs aakash',
    why_now: 'Asked on 6 sales calls this month',
    score: 82,
    monthly_searches: 1300,
    difficulty: 30,
    own_rank: null,
    sources: { call: 6, paa: 2 },
    expires_at: null,
    form: {
        topic_id: 'topic-1',
        title: 'Allen vs Aakash for NEET droppers',
        blog_type: 'COMPARISON',
        target_keyword: 'allen vs aakash',
        audience: 'NEET droppers',
        competitors: ['Allen', 'Aakash'],
        angle: 'Fees and results side by side.',
        questions: [],
        sources: [],
        length: 'STANDARD',
        language: 'en',
        tone: 'PROFESSIONAL',
        lead_campaign_id: null,
        category: null,
        layout: 'SIDEBAR_TOC',
        refresh_post_id: null,
    },
};

let agent: unknown = { id: 'a1', status: 'ACTIVE', last_daily_sweep: '2026-12-18' };
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: ({ queryKey }: { queryKey: unknown[] }) =>
        queryKey[0] === 'blog-topics-agent'
            ? { data: { agent }, isLoading: false, isError: false }
            : { data: { suggestions: [suggestion] }, isLoading: false, isError: false },
    useMutation: () => ({ mutate: vi.fn(), isPending: false }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));

beforeEach(() => {
    agent = { id: 'a1', status: 'ACTIVE', last_daily_sweep: '2026-12-18' };
});

describe('FindTopicsDialog', () => {
    it('lists suggestions with type, keyword and why now; Use topic hands it back and closes', () => {
        const onPick = vi.fn();
        const onOpenChange = vi.fn();
        render(<FindTopicsDialog open onOpenChange={onOpenChange} onPick={onPick} />);
        expect(screen.getByText('Allen vs Aakash for NEET droppers')).toBeTruthy();
        expect(screen.getByText('Comparison')).toBeTruthy();
        expect(screen.getByText('Asked on 6 sales calls this month')).toBeTruthy();
        fireEvent.click(screen.getByText('Use topic'));
        expect(onPick).toHaveBeenCalledWith(suggestion);
        expect(onOpenChange).toHaveBeenCalledWith(false);
    });

    it('points to AI Settings when the institute has not turned suggestions on', () => {
        agent = null;
        render(<FindTopicsDialog open onOpenChange={vi.fn()} onPick={vi.fn()} />);
        expect(screen.getByText('Blog topic suggestions are off')).toBeTruthy();
        expect(screen.queryByText('Use topic')).toBeNull();
    });
});
