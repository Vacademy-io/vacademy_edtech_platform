import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Slide } from '../../-hooks/use-slides';
import { useContentStore } from '../../-stores/chapter-sidebar-store';
import { updateHeading } from '../slide-operations/updateSlideHeading';

const slide = {
    id: 'sl-1',
    source_id: 'as-1',
    source_type: 'ASSIGNMENT',
    title: 'Assignment 1',
    status: 'DRAFT',
    slide_order: 0,
    assignment_slide: {
        id: 'as-1',
        task: '',
        taskDescription: '<p>Unsaved text</p>',
        reattemptCount: '0',
        adaptive_marking_for_each_question: [],
        uploaded_question_paper: null,
    },
} as unknown as Slide;

describe('renaming an assignment', () => {
    beforeEach(() => {
        useContentStore.getState().setItems([slide]);
        useContentStore.getState().setActiveItem(slide);
    });

    it('keeps the new title on the open slide, so the next save sends it', async () => {
        const save = vi.fn().mockResolvedValue({});
        const none = vi.fn();
        await updateHeading(slide, none, none, 'Homework 4', none, none, none, save);

        expect(save.mock.calls[0]?.[0]).toMatchObject({ title: 'Homework 4' });
        const { activeItem, items } = useContentStore.getState();
        expect(activeItem?.title).toBe('Homework 4');
        expect(items[0]?.title).toBe('Homework 4');
        // What the teacher typed but has not saved yet stays.
        expect(activeItem?.assignment_slide).toEqual(slide.assignment_slide);
    });
});
