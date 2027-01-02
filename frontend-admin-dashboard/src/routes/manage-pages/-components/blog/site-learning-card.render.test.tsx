import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { SiteLearningCard } from './SiteLearningCard';
import type { SiteLearning } from '../../-services/blog-topics-api';

const site = (over: Partial<SiteLearning> = {}): SiteLearning => ({
    learning: false,
    learned_at: new Date(Date.now() - 3600_000).toISOString(),
    sitemap_urls: 72,
    posts: [{ title: 'AI Calling for Car Dealerships', url: 'https://yourdomain.com/blog/cars/', words: 1300 }],
    pages: { use_case: 9, industry: 9, compare: 6, pricing: 1 },
    gaps: [{ path: '/industries/healthcare/', url: 'https://yourdomain.com/industries/healthcare/', kind: 'industry',
             title: 'AI calling for clinics, hospitals and diagnostic labs' }],
    style: { posts: 25, median_words: 1324, avg_sections: 9.6, faq: 0.96, takeaways: 0.92, sources: 0.48, tables: 0.92,
             language: 'en-in', money: '\u20b9', top_links: ['/demo/', '/pricing/'] },
    ...over,
});

describe('SiteLearningCard', () => {
    it('shows the gaps, the house style and the posts already there', () => {
        const learn = vi.fn();
        render(<SiteLearningCard site={site()} canManage pending={false} onLearnAgain={learn} />);
        expect(screen.getByText('What we learned from your website')).toBeTruthy();
        expect(screen.getByText(/from 72 pages/)).toBeTruthy();
        expect(screen.getByText('AI calling for clinics, hospitals and diagnostic labs')).toBeTruthy();
        expect(screen.getByText('Industry')).toBeTruthy();
        expect(screen.getByText(/about 1,324 words · about 10 sections · key takeaways · tables · FAQ · Indian English · prices in/)).toBeTruthy();
        expect(screen.getByText(/9 use cases, 9 industries, 6 comparisons, 1 pricing/)).toBeTruthy();
        fireEvent.click(screen.getByText(/1 posts already on your website/));
        expect(screen.getByText('AI Calling for Car Dealerships')).toBeTruthy();
        fireEvent.click(screen.getByText('Learn again'));
        expect(learn).toHaveBeenCalled();
    });

    it('says when every selling page already has a post, and while it is reading', () => {
        render(<SiteLearningCard site={site({ gaps: [], learning: true })} canManage pending={false} onLearnAgain={vi.fn()} />);
        expect(screen.getByText(/already has a post leading to it/)).toBeTruthy();
        expect(screen.getByText('Learning…')).toBeTruthy();
    });
});
