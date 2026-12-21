import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogWebsitesDialog } from './BlogWebsitesDialog';

const sites = vi.hoisted(() => [
    {
        id: 'dest-1',
        institute_id: 'inst-1',
        name: 'Telleo website',
        blog_url: 'https://telleo.ai/blog',
        feed_path: '/admin-core-service/public/catalogue-blog/v1/feed/dest-1',
        has_hook: true,
        hook_host: 'api.cloudflare.com',
        has_secret: false,
        categories: ['AI calling'],
        status: 'ACTIVE',
        pending: false,
        last_result: 'FAILED',
        last_error: 'The deploy hook answered 404',
        last_triggered_at: '2026-12-21T10:00:00Z',
    },
    {
        id: 'dest-2',
        institute_id: 'inst-1',
        name: 'Evalezy website',
        blog_url: 'https://evalezy.com/blog',
        feed_path: '/admin-core-service/public/catalogue-blog/v1/feed/dest-2',
        has_hook: false,
        has_secret: false,
        categories: [],
        status: 'ACTIVE',
        pending: false,
    },
]);

vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/constants/urls', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    BASE_URL: 'https://api.example.com',
}));
vi.mock('../../-hooks/use-catalogue-permissions', () => ({
    useCataloguePermissions: () => ({ canWrite: true, canPublish: true }),
}));
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: () => ({ data: sites, isLoading: false }),
    useMutation: () => ({ mutate: vi.fn(), isPending: false }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));

describe('BlogWebsitesDialog', () => {
    it('lists each website with its feed address and last rebuild', () => {
        render(<BlogWebsitesDialog open onOpenChange={() => {}} />);

        expect(screen.getByText('Telleo website')).toBeTruthy();
        expect(
            screen.getByText('https://api.example.com/admin-core-service/public/catalogue-blog/v1/feed/dest-1')
        ).toBeTruthy();
        expect(screen.getByText(/Rebuild failed .*answered 404/)).toBeTruthy();
        expect(screen.getByText(/No deploy hook/)).toBeTruthy();
        // Rebuild now only where there is a hook.
        expect(screen.getAllByText('Rebuild now')).toHaveLength(1);
    });

    it('edit keeps the saved hook unless it is replaced or removed', () => {
        render(<BlogWebsitesDialog open onOpenChange={() => {}} />);
        fireEvent.click(screen.getAllByLabelText('Edit website')[0]!);

        expect(screen.getByDisplayValue('Telleo website')).toBeTruthy();
        expect(screen.getByDisplayValue('AI calling')).toBeTruthy();
        expect(screen.getByPlaceholderText(/Saved \(api\.cloudflare\.com\)/)).toBeTruthy();
        expect(screen.getByText('Remove the saved deploy hook')).toBeTruthy();
    });

    it('shows the website code with this feed address filled in', () => {
        render(<BlogWebsitesDialog open onOpenChange={() => {}} />);
        fireEvent.click(screen.getAllByText('Setup code')[0]!);

        expect(screen.getByText('Add this to the website (once)')).toBeTruthy();
        expect(
            screen.getByText(
                'VACADEMY_BLOG_FEED_URL=https://api.example.com/admin-core-service/public/catalogue-blog/v1/feed/dest-1'
            )
        ).toBeTruthy();
        expect(screen.getByText('app/blog/[slug]/page.tsx')).toBeTruthy();
        expect(screen.getByText('app/sitemap.ts')).toBeTruthy();
    });
});
