import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { NextTopicsCard } from './NextTopicsCard';
import type { QueuedTopic } from '../../-services/blog-topics-api';

const q = (i: number): QueuedTopic => ({
    topic_id: `t${i}`,
    title: `Topic ${i}`,
    keyword: `keyword ${i}`,
    format: 'COMPARISON',
    group: 'comparison',
    why: { reasons: [`Reason ${i}`], versus: [], score: 70 } as unknown as QueuedTopic['why'],
    research: null,
    planned_for: '2026-12-24T10:00:00+05:30',
});

const base = {
    size: 5,
    enabled: true,
    canManage: true,
    planning: false,
    busy: false,
    onPlan: vi.fn(),
    changingId: null,
};

describe('NextTopicsCard', () => {
    it('lists the next topics with when each is written, and why', () => {
        render(<NextTopicsCard {...base} queue={[q(1), q(2)]} onChange={vi.fn()} />);
        expect(screen.getByText('Topic 1')).toBeTruthy();
        expect(
            screen.getAllByText(/Comparison · keyword “keyword 1”|keyword “keyword 1”/).length
        ).toBe(1);
        expect(screen.getByText(/written automatically at its time/)).toBeTruthy();
        fireEvent.click(screen.getAllByText('Why this topic')[0] as HTMLElement);
        expect(screen.getByText(/Why this topic:/).parentElement?.textContent).toContain('Reason 1');
    });

    it('changes a topic with an optional reason', () => {
        const change = vi.fn();
        render(<NextTopicsCard {...base} queue={[q(1)]} onChange={change} />);
        fireEvent.click(screen.getByText('Change topic'));
        fireEvent.change(screen.getByLabelText('Why change this topic'), {
            target: { value: 'Not our market' },
        });
        fireEvent.click(screen.getByText('Change it'));
        expect(change).toHaveBeenCalledWith('t1', 'Not our market');
    });

    it('picks topics when there are fewer than five, and says why it could not', () => {
        const plan = vi.fn();
        render(
            <NextTopicsCard
                {...base}
                queue={[]}
                note="Not enough AI credits."
                onPlan={plan}
                onChange={vi.fn()}
            />
        );
        expect(screen.getByText('Not enough AI credits.')).toBeTruthy();
        fireEvent.click(screen.getByText('Pick the next topics'));
        expect(plan).toHaveBeenCalled();
    });

    it('hides the button while picking and when full', () => {
        const five = [1, 2, 3, 4, 5].map(q);
        const { rerender } = render(<NextTopicsCard {...base} queue={five} onChange={vi.fn()} />);
        expect(screen.queryByText(/Pick/)).toBeNull();
        rerender(<NextTopicsCard {...base} queue={[]} planning onChange={vi.fn()} />);
        expect(screen.getByText('Picking topics…')).toBeTruthy();
    });

    it('pauses changes while a post is being written (it may be taking one of them)', () => {
        const change = vi.fn();
        render(<NextTopicsCard {...base} queue={[q(1)]} busy onChange={change} />);
        expect(screen.getByText(/A post is being written now/)).toBeTruthy();
        const btn = screen.getByText('Change topic').closest('button') as HTMLButtonElement;
        expect(btn.disabled).toBe(true);
        expect(btn.getAttribute('title')).toMatch(/Change a topic when it finishes/);
    });
});
