import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogEnginesBar } from './BlogEnginesBar';

const data = vi.hoisted(() => ({
    engines: [
        { id: 'own', name: null, destination_id: null, website: null, enabled: false, approval: 'REVIEW',
          next_run_at: null, last_run: null },
        { id: 'e-brand', name: 'Brand A', destination_id: 'd-brand',
          website: { name: 'Brand A', blog_url: 'https://yourdomain.com/blog' }, enabled: true,
          approval: 'AUTO_PUBLISH', next_run_at: null, last_run: null,
          connection: { state: 'connected', label: 'Connected', detail: 'Your newest post opens on the website.',
                        post_url: 'https://yourdomain.com/blog/first/' } },
    ],
    websites: [
        { id: 'd-brand', name: 'Brand A' },
        { id: 'd-old', name: 'Brand B' },
    ],
}));
const addEngine = vi.hoisted(() => vi.fn());

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/roleUtils', () => ({ isAdminForInstitute: () => true }));
vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: ({ queryKey }: { queryKey: string[] }) => ({
        data: queryKey[0] === 'blog-engines' ? data.engines : data.websites,
    }),
    useMutation: ({ mutationFn }: { mutationFn: (v: string) => unknown }) => ({
        mutate: (v: string) => mutationFn(v),
        isPending: false,
    }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));
vi.mock('../../-services/blog-topics-api', () => ({
    addEngine: (id: string) => addEngine(id),
    listEngines: vi.fn(),
    apiError: () => ({}),
}));
vi.mock('../../-services/blog-destinations-service', () => ({
    listBlogDestinations: vi.fn(),
    createBlogDestination: vi.fn(),
}));

describe('BlogEnginesBar', () => {
    it('has a tab per blog and opens a website tab', () => {
        const onSelect = vi.fn();
        render(<BlogEnginesBar selectedId={null} onSelect={onSelect} />);

        expect(screen.getByRole('tab', { name: /Your institute/ })).toBeTruthy();
        fireEvent.click(screen.getByRole('tab', { name: /Brand A/ }));
        expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: 'e-brand' }));
    });

    it('sets up a website added before it had an engine with one click', () => {
        render(<BlogEnginesBar selectedId={null} onSelect={vi.fn()} />);
        fireEvent.click(screen.getByText('Set up Brand B'));
        expect(addEngine).toHaveBeenCalledWith('d-old');
    });

    it('offers Add website, which asks only for the name and blog address', () => {
        render(<BlogEnginesBar selectedId={null} onSelect={vi.fn()} />);
        fireEvent.click(screen.getByText('Add website'));
        expect(screen.getByLabelText('Website name')).toBeTruthy();
        expect((screen.getByLabelText('Blog address') as HTMLInputElement).placeholder).toBe('https://yourdomain.com/blog');
    });

    it('shows next to a website tab whether the website really shows the posts', () => {
        render(<BlogEnginesBar selectedId="e-brand" onSelect={vi.fn()} />);
        const pill = screen.getByText('Connected');
        expect(pill.getAttribute('title')).toBe('Your newest post opens on the website.');
        expect(screen.getByText('Open the newest post').getAttribute('href')).toBe('https://yourdomain.com/blog/first/');
    });

    it('puts live websites first and your institute last', () => {
        render(<BlogEnginesBar selectedId={null} onSelect={vi.fn()} />);
        const tabs = screen.getAllByRole('tab').map((t) => t.textContent ?? '');
        expect(tabs[0]).toMatch(/Brand A/);
        expect(tabs[tabs.length - 1]).toMatch(/Your institute/);
    });

    it('opens the first live website when nothing is chosen yet', () => {
        const onSelect = vi.fn();
        render(<BlogEnginesBar selectedId={undefined} onSelect={onSelect} />);
        expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: 'e-brand' }));
    });

    it('does not change a tab someone already chose', () => {
        const onSelect = vi.fn();
        render(<BlogEnginesBar selectedId={null} onSelect={onSelect} />);
        expect(onSelect).not.toHaveBeenCalled();
    });
});
