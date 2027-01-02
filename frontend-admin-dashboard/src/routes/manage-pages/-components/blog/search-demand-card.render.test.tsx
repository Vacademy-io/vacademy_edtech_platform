import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { SearchDemandCard } from './SearchDemandCard';
import type { SearchConsoleSummary } from '../../-services/blog-topics-api';

const summary = (over: Partial<SearchConsoleSummary> = {}): SearchConsoleSummary => ({
    configured: true,
    email: 'blog-engine@platform.iam.gserviceaccount.com',
    connected: false,
    property: null,
    checked_at: null,
    error: null,
    period: null,
    totals: null,
    opportunities: [],
    ...over,
});

describe('SearchDemandCard', () => {
    it('tells the website owner exactly how to connect Search Console', () => {
        const check = vi.fn();
        render(<SearchDemandCard summary={summary({ error: 'no_access' })} canManage pending={false} onCheck={check} />);
        expect(screen.getByText('Search demand from Google')).toBeTruthy();
        expect(screen.getByText('Google Trends: on')).toBeTruthy();
        expect(screen.getByText(/Search Console: not connected/)).toBeTruthy();
        expect(screen.getByText(/has not given access to this website yet/)).toBeTruthy();
        expect(screen.getByText('blog-engine@platform.iam.gserviceaccount.com')).toBeTruthy();
        expect(screen.getByText(/Settings → Users and permissions → Add user/)).toBeTruthy();
        fireEvent.click(screen.getByRole('button', { name: /Check connection/ }));
        expect(check).toHaveBeenCalled();
    });

    it('shows the searches the website nearly ranks for once connected', () => {
        render(
            <SearchDemandCard
                summary={summary({
                    connected: true,
                    property: 'sc-domain:yourdomain.com',
                    checked_at: new Date(Date.now() - 60_000).toISOString(),
                    period: { start: '2026-11-24', end: '2026-12-21' },
                    totals: { searches: 120, impressions: 5400, clicks: 81 },
                    opportunities: [{ query: 'ai calling agent india', impressions: 1000, clicks: 15, position: 14.2 }],
                })}
                canManage
                pending={false}
                onCheck={vi.fn()}
            />
        );
        expect(screen.getByText(/Search Console: connected/)).toBeTruthy();
        expect(screen.getByText(/120 searches, shown 5,400 times, 81 clicks/)).toBeTruthy();
        expect(screen.getByText('ai calling agent india')).toBeTruthy();
        expect(screen.getByText('14.2')).toBeTruthy();
        expect(screen.getByText('Read again')).toBeTruthy();
    });

    it('says plainly when the platform has no Search Console account yet', () => {
        render(<SearchDemandCard summary={summary({ configured: false, email: null })} canManage pending={false} onCheck={vi.fn()} />);
        expect(screen.getByText(/Search Console: not available yet/)).toBeTruthy();
        expect(screen.queryByRole('button', { name: /Check connection/ })).toBeNull();
    });
});
