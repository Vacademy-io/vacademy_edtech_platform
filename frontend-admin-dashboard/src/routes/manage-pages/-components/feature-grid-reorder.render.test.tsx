import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { PropertyPanel } from './PropertyPanel';
import { indexAfterMove } from './row-reorder';
import { useEditorStore } from '../-stores/editor-store';

vi.mock('react-i18next', () => ({
    useTranslation: () => ({
        t: (k: string, o?: { n?: number }) => (o?.n ? `${k}:${o.n}` : k),
    }),
    Trans: ({ i18nKey }: { i18nKey: string }) => <span>{i18nKey}</span>,
}));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({
        getAllLevels: () => [],
        getCourseFromPackage: () => [],
        instituteDetails: null,
    }),
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/hooks/use-file-upload', () => ({ useFileUpload: () => ({ uploadFile: vi.fn() }) }));
vi.mock('@tanstack/react-query', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    useQuery: () => ({ data: [], isLoading: false, isError: false }),
    useMutation: () => ({ mutate: vi.fn(), isPending: false }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));

const titles = () =>
    (
        useEditorStore.getState().config!.pages[0]!.components[0]!.props as {
            features: { title: string }[];
        }
    ).features.map((f) => f.title);

const Panel = () => <PropertyPanel />;

const position = (n: number) =>
    screen.getByRole('textbox', { name: `featureGrid.position:${n}` }) as HTMLInputElement;
const handle = (n: number) => screen.getByRole('button', { name: `featureGrid.dragHandle:${n}` });
const row = (n: number) => handle(n).closest('[data-reorder-row]') as HTMLElement;

const typePosition = (n: number, value: string) => {
    const input = position(n);
    input.focus();
    fireEvent.change(input, { target: { value } });
    fireEvent.keyDown(input, { key: 'Enter' });
};

beforeEach(() => {
    useEditorStore.setState({
        config: {
            globalSettings: {},
            pages: [
                {
                    id: 'p1',
                    route: 'home',
                    components: [
                        {
                            id: 'grid-1',
                            type: 'featureGrid',
                            enabled: true,
                            props: { features: ['A', 'B', 'C', 'D'].map((title) => ({ title })) },
                        },
                    ],
                },
            ],
        } as never,
        selectedPageId: 'p1',
        selectedComponentId: 'grid-1',
    });
});

describe('indexAfterMove', () => {
    it('follows the moved row and shifts the ones it passes', () => {
        expect(indexAfterMove(3, 3, 0)).toBe(0);
        expect(indexAfterMove(1, 3, 0)).toBe(2);
        expect(indexAfterMove(1, 0, 2)).toBe(0);
        expect(indexAfterMove(3, 0, 2)).toBe(3);
    });
});

describe('feature grid → reordering cards', () => {
    it('moves a card to a typed position', () => {
        render(<Panel />);
        typePosition(4, '2');
        expect(titles()).toEqual(['A', 'D', 'B', 'C']);
    });

    it('treats a number past the end as last, and 0 as first', () => {
        render(<Panel />);
        typePosition(1, '99');
        expect(titles()).toEqual(['B', 'C', 'D', 'A']);
        typePosition(3, '0');
        expect(titles()).toEqual(['D', 'B', 'C', 'A']);
    });

    it('changes nothing on an emptied or escaped box', () => {
        render(<Panel />);
        typePosition(2, '');
        const input = position(3);
        input.focus();
        fireEvent.change(input, { target: { value: '1' } });
        fireEvent.keyDown(input, { key: 'Escape' });
        fireEvent.blur(input);
        expect(titles()).toEqual(['A', 'B', 'C', 'D']);
        expect(position(3).value).toBe('3');
    });

    it('drags a card by its handle onto another row', () => {
        render(<Panel />);
        const dataTransfer = { setData: vi.fn(), setDragImage: vi.fn() };
        fireEvent.dragStart(handle(4), { dataTransfer });
        fireEvent.dragOver(row(1), { dataTransfer });
        fireEvent.drop(row(1), { dataTransfer });
        expect(titles()).toEqual(['D', 'A', 'B', 'C']);
    });

    it('moves one step with the arrow keys on the handle', () => {
        render(<Panel />);
        fireEvent.keyDown(handle(1), { key: 'ArrowDown' });
        expect(titles()).toEqual(['B', 'A', 'C', 'D']);
    });

    it('keeps the open card open after it moves', () => {
        render(<Panel />);
        fireEvent.click(screen.getByRole('button', { name: 'C' }));
        typePosition(3, '1');
        expect(row(1).querySelector('textarea')).not.toBeNull();
        expect(row(3).querySelector('textarea')).toBeNull();
    });
});
