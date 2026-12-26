import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { LibraryTreeNode } from '../-services/question-library-services';
import { TopicChooser } from './TopicChooser';

const found = vi.hoisted(() => ({ data: undefined as unknown }));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('../-services/question-library-services', async (original) => ({
    ...(await original<Record<string, unknown>>()),
    useTopicSearch: () => ({ data: found.data, isLoading: false }),
}));

const node = (id: string, name: string, extra: Partial<LibraryTreeNode> = {}): LibraryTreeNode => ({
    id,
    parent_id: null,
    name,
    display_order: 0,
    depth: 1,
    question_count: 0,
    easy_count: 0,
    medium_count: 0,
    hard_count: 0,
    children: [],
    ...extra,
});

describe('TopicChooser', () => {
    it('asks for a course when it is expanded, then lists its topics', () => {
        const onOpenCourse = vi.fn();
        const props = { picked: new Set<string>(), onToggle: vi.fn(), onOpenCourse };
        const { rerender } = render(
            <TopicChooser roots={[node('goa', 'Goa Board', { child_count: 1 })]} {...props} />
        );
        fireEvent.click(screen.getByLabelText('tree.expand'));
        expect(onOpenCourse).toHaveBeenCalledWith('goa');

        const child = node('light', 'Light', { parent_id: 'goa', depth: 2 });
        rerender(
            <TopicChooser
                roots={[node('goa', 'Goa Board', { child_count: 1, children: [child] })]}
                {...props}
            />
        );
        fireEvent.click(screen.getByText('Light'));
        expect(props.onToggle).toHaveBeenCalledWith(child);
    });

    it('shows search results with their full path and does not offer a forbidden one', () => {
        const onToggle = vi.fn();
        found.data = [
            { ...node('a', 'Light'), path: 'Goa Board › Light' },
            { ...node('b', 'Light'), path: 'NCERT › Light' },
        ];
        render(
            <TopicChooser
                roots={[node('goa', 'Goa Board')]}
                picked={new Set()}
                onToggle={onToggle}
                onOpenCourse={vi.fn()}
                allowed={(topic) => topic.id !== 'b'}
            />
        );
        fireEvent.change(screen.getByPlaceholderText('picker.search'), {
            target: { value: 'light' },
        });
        fireEvent.click(screen.getByText('NCERT › Light'));
        expect(onToggle).not.toHaveBeenCalled();
        fireEvent.click(screen.getByText('Goa Board › Light'));
        expect(onToggle).toHaveBeenCalledTimes(1);
    });
});
