import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { CompetitorsCard } from './CompetitorsCard';
import type { CompetitionSummary } from '../../-services/blog-topics-api';

const summary: CompetitionSummary = {
    listed: ['ringg.ai', 'bolna.ai'],
    read_at: new Date(Date.now() - 3600_000).toISOString(),
    competitors: [
        {
            host: 'ringg.ai',
            ok: true,
            posts: 88,
            types: { 'best-of lists': 31, pricing: 8 },
            search: { name: 'ringg ai', avg: 4.7, trend: 'rising', change: 0.79, searched: true },
        },
        { host: 'vomyra.com', ok: false, posts: 0, types: {}, search: null },
    ],
    own_search: { name: 'your brand', avg: 0, trend: 'steady', change: 0, searched: false },
    gaps: [
        {
            title: 'best voice ai for debt collection',
            hosts: ['ringg.ai', 'smallest.ai'],
            posts: 2,
        },
    ],
    brand_topics: [
        { host: 'bolna.ai', kind: 'pricing', text: 'bolna ai pricing', trend: 'rising' },
    ],
    groups: 40,
};

describe('CompetitorsCard', () => {
    it('adds and removes competitors by website address', () => {
        const change = vi.fn();
        render(<CompetitorsCard value={['ringg.ai']} onChange={change} editable unsaved={false} />);
        const input = screen.getByLabelText('Competitor website');
        fireEvent.change(input, { target: { value: 'https://www.Vomyra.com/blog' } });
        fireEvent.click(screen.getByText('Add'));
        expect(change).toHaveBeenCalledWith(['ringg.ai', 'vomyra.com']);
        fireEvent.change(input, { target: { value: 'not a site' } });
        fireEvent.click(screen.getByText('Add'));
        expect(screen.getByText(/Enter a website/)).toBeTruthy();
        fireEvent.click(screen.getByLabelText('Remove ringg.ai'));
        expect(change).toHaveBeenLastCalledWith([]);
    });

    it('shows what the competitors write and the topics to take from them', () => {
        render(
            <CompetitorsCard
                value={['ringg.ai', 'vomyra.com']}
                onChange={vi.fn()}
                summary={summary}
                editable
                unsaved={false}
                websiteName="your website"
            />
        );
        expect(screen.getByText('88')).toBeTruthy();
        expect(screen.getByText('31 best-of lists, 8 pricing')).toBeTruthy();
        expect(screen.getByText('Could not read its website')).toBeTruthy();
        expect(screen.getByText('Best voice ai for debt collection')).toBeTruthy();
        expect(screen.getByText(/ringg.ai, smallest.ai/)).toBeTruthy();
        expect(screen.getByText('bolna ai pricing')).toBeTruthy();
        expect(screen.getByText(/barely searched by name yet/)).toBeTruthy();
    });

    it('offers the ones the engine found when none are listed, and waits for a save', () => {
        const change = vi.fn();
        render(<CompetitorsCard value={[]} onChange={change} summary={summary} editable unsaved />);
        expect(screen.getByText(/reads the ones it found: ringg.ai, bolna.ai/)).toBeTruthy();
        fireEvent.click(screen.getByText('Use these and edit'));
        expect(change).toHaveBeenCalledWith(['ringg.ai', 'bolna.ai']);
        expect(screen.getByText(/Save settings to read these competitors/)).toBeTruthy();
        expect(screen.queryByText('bolna ai pricing')).toBeNull();
    });
});
