import { describe, expect, it } from 'vitest';
import { articleDocument } from './BlogPreviewDialog';

describe('articleDocument', () => {
    it('shows the post on its own when there is no Vacademy blog page', () => {
        const html = articleDocument({
            title: 'AI calling <in> India',
            excerpt: 'Short intro',
            content_html: '<h2>Why</h2><p>Body</p>',
            cover_image_url: 'https://cdn.example.com/c.png',
            author_name: 'Team',
            reading_minutes: 4,
            published_at: '2026-12-23T00:00:00Z',
        });
        expect(html).toContain('<h1>AI calling &lt;in&gt; India</h1>');
        expect(html).toContain('<h2>Why</h2><p>Body</p>');
        expect(html).toContain('src="https://cdn.example.com/c.png"');
        expect(html).toContain('4 min read');
        expect(html).toContain('Short intro');
    });
});
