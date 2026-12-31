import type { ReactElement } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render as rtlRender, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { format } from 'date-fns';
import { changeText, summaryText, TrafficCard } from './TrafficCard';
import type { EngineTraffic } from '../../-services/blog-topics-api';

const getEngineTraffic = vi.hoisted(() => vi.fn());
vi.mock('../../-services/blog-topics-api', () => ({
    TRAFFIC_PERIODS: [7, 30, 90, 365],
    getEngineTraffic: (...a: unknown[]) => getEngineTraffic(...a),
}));

const render = (ui: ReactElement) =>
    rtlRender(<QueryClientProvider client={new QueryClient()}>{ui}</QueryClientProvider>);

const today = format(new Date(), 'yyyy-MM-dd');
const traffic = (over: Partial<EngineTraffic> = {}): EngineTraffic => ({
    days: 30,
    posts_live: 3,
    visitors: 125,
    views: 160,
    from_search: 80,
    visitors_7d: 40,
    google_clicks: null,
    google_impressions: null,
    top: [
        {
            post_id: 'p1',
            title: 'AI calling in India',
            url: 'https://yourdomain.com/blog/a/',
            visitors: 120,
            views: 150,
            from_search: 80,
            visitors_7d: 40,
        },
        {
            post_id: 'p2',
            title: 'Quiet post',
            url: null,
            visitors: 0,
            views: 0,
            from_search: 0,
            visitors_7d: 0,
        },
    ],
    daily: [{ day: today, visitors: 30 }],
    ...over,
});

describe('TrafficCard', () => {
    it('shows readers, search share, the busiest posts and readers per day', () => {
        render(<TrafficCard traffic={traffic()} isWebsite />);
        expect(screen.getByText('125')).toBeTruthy();
        expect(screen.getByText('64% of readers')).toBeTruthy();
        expect(screen.getByText('40 in the last 7 days')).toBeTruthy();
        expect(screen.getByText('Page opens')).toBeTruthy(); // no Search Console: not shown as zero clicks
        expect(
            screen
                .getByText(/AI calling in India/)
                .closest('a')
                ?.getAttribute('href')
        ).toBe('https://yourdomain.com/blog/a/');
        expect(screen.queryByText('Quiet post')).toBeNull();
        expect(screen.getByText('Most in a day: 30')).toBeTruthy();
        fireEvent.mouseEnter(screen.getByTitle(new RegExp(`: 30 readers`)));
        expect(screen.getByText(/: 30 readers$/)).toBeTruthy();
    });

    it('shows Google Search clicks when Search Console is connected', () => {
        render(
            <TrafficCard
                traffic={traffic({ google_clicks: 32, google_impressions: 1000 })}
                isWebsite
            />
        );
        expect(screen.getByText('Google Search clicks')).toBeTruthy();
        expect(screen.getByText('shown 1,000 times')).toBeTruthy();
    });

    it('explains an empty start', () => {
        render(
            <TrafficCard
                traffic={traffic({
                    visitors: 0,
                    from_search: 0,
                    views: 0,
                    visitors_7d: 0,
                    top: [],
                    daily: [],
                })}
                isWebsite
            />
        );
        expect(screen.getByText(/check that your website added the reader counter/)).toBeTruthy();
    });

    it('shows another period from the server, compared with the period before', async () => {
        getEngineTraffic.mockResolvedValue(
            traffic({ days: 7, visitors: 9, from_search: 3, previous: { visitors: 6, from_search: 1 } })
        );
        render(<TrafficCard traffic={traffic()} isWebsite engineId="e1" />);
        fireEvent.click(screen.getByRole('button', { name: '7 days' }));
        await waitFor(() => expect(screen.getByText('Readers · last 7 days')).toBeTruthy());
        expect(getEngineTraffic).toHaveBeenCalledWith('e1', 7, null);
        expect(screen.getByText('up 50% on the 7 days before (6)')).toBeTruthy();
    });

    it('says in words what the numbers mean', () => {
        const t = traffic({ visitors: 3, from_search: 1, previous: { visitors: 0, from_search: 0 } });
        expect(summaryText(t, null)).toBe(
            'Your posts brought 3 readers in the last 30 days, none in the 30 days before. ' +
                '1 came from Google and other search engines (33%), the readers SEO brings.'
        );
        expect(summaryText(traffic({ visitors: 2, from_search: 0 }), 'Gradescope cost')).toMatch(
            /^“Gradescope cost” brought 2 readers in the last 30 days\. None came from Google yet/
        );
        expect(changeText(4, 8, 90)).toBe('down 50% on the 90 days before (8)');
        expect(changeText(4, undefined, 30)).toBeNull();
    });

    it('shows a long post title on two lines, and in full on hover', () => {
        const long = 'CSJMU’s AI Answer Sheet Evaluation Trial: what universities should check before a pilot';
        render(
            <TrafficCard
                traffic={traffic({ top: [{ post_id: 'p1', title: long, url: null, visitors: 4, views: 4, from_search: 1, visitors_7d: 4 }] })}
                isWebsite
            />
        );
        const cell = screen.getAllByText(long).find((el) => el.className.includes('line-clamp-2'));
        expect(cell).toBeTruthy();
    });
});
