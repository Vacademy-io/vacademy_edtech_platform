import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { format } from 'date-fns';
import { TrafficCard } from './TrafficCard';
import type { EngineTraffic } from '../../-services/blog-topics-api';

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
});
