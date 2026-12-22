import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { BlogEnginesBar } from './BlogEnginesBar';

const data = vi.hoisted(() => ({
    engines: [
        { id: 'own', name: null, destination_id: null, website: null, enabled: false, approval: 'REVIEW',
          next_run_at: null, last_run: null },
        { id: 'e-telleo', name: 'Telleo', destination_id: 'd-telleo',
          website: { name: 'Telleo', blog_url: 'https://telleo.ai/blog' }, enabled: true,
          approval: 'AUTO_PUBLISH', next_run_at: null, last_run: null },
    ],
    websites: [
        { id: 'd-telleo', name: 'Telleo' },
        { id: 'd-evalezy', name: 'Evalezy' },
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
    removeEngine: vi.fn(),
    listEngines: vi.fn(),
    apiError: () => ({}),
}));
vi.mock('../../-services/blog-destinations-service', () => ({ listBlogDestinations: vi.fn() }));

describe('BlogEnginesBar', () => {
    it('lists the institute engine and one per website, and offers websites without one', () => {
        const onSelect = vi.fn();
        render(<BlogEnginesBar selectedId={null} onSelect={onSelect} />);

        expect(screen.getByText('Your institute')).toBeTruthy();
        fireEvent.click(screen.getByText('Telleo'));
        expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: 'e-telleo' }));

        const add = screen.getByLabelText('Add an engine for a website') as HTMLSelectElement;
        const options = Array.from(add.options).map((o) => o.textContent);
        expect(options).toEqual(['Engine for a website…', 'Evalezy']);
        fireEvent.change(add, { target: { value: 'd-evalezy' } });
        expect(addEngine).toHaveBeenCalledWith('d-evalezy');
    });

    it('a website engine can be removed, the institute one cannot', () => {
        const { rerender } = render(<BlogEnginesBar selectedId={null} onSelect={vi.fn()} />);
        expect(screen.queryByText('Remove engine')).toBeNull();
        rerender(<BlogEnginesBar selectedId="e-telleo" onSelect={vi.fn()} />);
        expect(screen.getByText('Remove engine')).toBeTruthy();
    });
});
