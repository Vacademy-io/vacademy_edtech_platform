import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { WebsiteConnectionCard, connectionStatus } from './WebsiteConnectionCard';
import type { BlogDestination } from '../../-services/blog-destinations-service';

const site = (over: Partial<BlogDestination> = {}): BlogDestination => ({
    id: 'd1',
    institute_id: 'inst-1',
    name: 'Brand A',
    blog_url: 'https://yourdomain.com/blog',
    feed_path: '/admin-core-service/public/catalogue-blog/v1/feed/d1',
    has_hook: false,
    hook_host: null,
    has_secret: false,
    categories: [],
    status: 'ACTIVE',
    pending: false,
    ...over,
});

const data = vi.hoisted(() => ({ sites: [] as unknown[] }));
const rebuild = vi.hoisted(() => vi.fn());

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => true }));
vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/constants/urls', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    BASE_URL: 'https://api.example.com',
}));
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: () => ({ data: data.sites }),
    useMutation: ({ mutationFn }: { mutationFn: () => unknown }) => ({ mutate: () => mutationFn(), isPending: false }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));
vi.mock('../../-services/blog-destinations-service', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    listBlogDestinations: vi.fn(),
    rebuildBlogDestination: () => rebuild(),
    updateBlogDestination: vi.fn(),
    deleteBlogDestination: vi.fn(),
}));
vi.mock('../../-services/blog-topics-api', () => ({ removeEngine: vi.fn() }));

describe('connection status in plain words', () => {
    it('says what state the website is in', () => {
        expect(connectionStatus(site()).label).toBe('Not connected yet');
        expect(connectionStatus(site({ has_hook: true })).label).toBe('Connected');
        expect(connectionStatus(site({ has_hook: true, pending: true })).label).toBe('Updating soon');
        expect(connectionStatus(site({ has_hook: true, status: 'PAUSED' })).label).toBe('Paused');
        const failed = connectionStatus(site({ has_hook: true, last_result: 'FAILED', last_error: 'answered 404',
                                               last_triggered_at: new Date().toISOString() }));
        expect(failed.label).toBe('Last update failed');
        expect(failed.hint).toContain('answered 404');
    });
});

describe('WebsiteConnectionCard', () => {
    it('a website not connected yet leads to the guide, written for the owner, with the developer files folded', () => {
        data.sites = [site()];
        render(<WebsiteConnectionCard destinationId="d1" engineId="e1" onRemoved={vi.fn()} />);

        expect(screen.getByText('Not connected yet')).toBeTruthy();
        expect(screen.queryByText('Update website now')).toBeNull();
        fireEvent.click(screen.getByText('Connect your website'));

        expect(screen.getByText('Send the setup to your developer')).toBeTruthy();
        expect(screen.getByText('Copy instructions for your developer')).toBeTruthy();
        // no hosting setting to add: only the deploy hook
        expect(screen.getByText("Create a deploy hook in the website's hosting")).toBeTruthy();
        expect(screen.queryByText(/BLOG_FEED_URL/)).toBeNull();
        // the code is there for the developer, folded away from the owner, with the feed already in it
        expect(screen.queryByText('scripts/fetch-blog-feed.mjs')).toBeNull();
        fireEvent.click(screen.getByText('For your developer: the files'));
        expect(screen.getByText('scripts/fetch-blog-feed.mjs')).toBeTruthy();
        expect(document.body.textContent).toContain(
            'const FEED_URL = "https://api.example.com/admin-core-service/public/catalogue-blog/v1/feed/d1";'
        );
        expect(screen.getByText('app/blog/[slug]/page.tsx')).toBeTruthy();
    });

    it('a connected website can be updated now', () => {
        data.sites = [site({ has_hook: true, hook_host: 'api.cloudflare.com', last_result: 'OK',
                             last_triggered_at: new Date().toISOString() })];
        render(<WebsiteConnectionCard destinationId="d1" engineId="e1" onRemoved={vi.fn()} />);
        expect(screen.getByText('Connected')).toBeTruthy();
        fireEvent.click(screen.getByText('Update website now'));
        expect(rebuild).toHaveBeenCalled();
    });

    it('a website just added opens on the guide', () => {
        data.sites = [site()];
        render(<WebsiteConnectionCard destinationId="d1" engineId="e1" onRemoved={vi.fn()} openGuide />);
        expect(screen.getByText('Connect Brand A')).toBeTruthy();
    });
});
