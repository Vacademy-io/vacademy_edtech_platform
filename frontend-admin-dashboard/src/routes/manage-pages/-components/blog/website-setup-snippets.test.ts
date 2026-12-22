import { describe, expect, it } from 'vitest';
import { buildWebsiteSetup, parseBlogAddress } from './website-setup-snippets';

const FEED = 'https://api.example.com/admin-core-service/public/catalogue-blog/v1/feed/d1';

describe('buildWebsiteSetup', () => {
    const setup = buildWebsiteSetup(FEED, 'https://yourdomain.com/blog/', 'Your website');
    const file = (id: string) => setup.files.find((f) => f.id === id)!;

    it('fills in this website: its blog folder, blog path and address, and nothing else', () => {
        expect(setup.site).toBe('https://yourdomain.com');
        expect(setup.blogPath).toBe('/blog');
        expect(file('helper').path).toBe('app/blog/blog-feed.tsx');
        expect(file('post').path).toBe('app/blog/[slug]/page.tsx');
        expect(file('helper').code).toContain('export const BLOG_PATH = "/blog";');
        expect(file('sitemap').code).toContain('const site = "https://yourdomain.com";');
        for (const f of setup.files) {
            expect(f.code).not.toMatch(/__BLOG_(DIR|PATH)__|__SITE__/);
            expect(f.code.toLowerCase()).not.toContain('telleo');
        }
        expect(setup.developerBrief.toLowerCase()).not.toContain('telleo');
    });

    it('follows a blog that lives elsewhere on the site', () => {
        expect(parseBlogAddress('https://brand.com/resources/articles')).toEqual({
            site: 'https://brand.com',
            blogPath: '/resources/articles',
            blogDir: 'resources/articles',
        });
        const s = buildWebsiteSetup(FEED, 'https://brand.com/resources/articles');
        expect(s.files.find((f) => f.id === 'post')!.path).toBe('app/resources/articles/[slug]/page.tsx');
        expect(s.files.find((f) => f.id === 'sitemap')!.code).toContain('from "./resources/articles/blog-feed"');
    });

    it('writes this website\'s feed into the download script, so the hosting needs no setting', () => {
        expect(file('fetch').code).toContain(`const FEED_URL = "${FEED}";`);
        expect(file('fetch').code).not.toContain('__FEED_URL__');
    });

    it('keeps the safety rules of the tested code', () => {
        // a feed that cannot be read stops the build; an empty feed still builds
        expect(file('fetch').code).toContain('process.exit(1)');
        expect(file('post').code).toContain('export const dynamicParams = false;');
        expect(file('post').code).toContain('return posts.length ? posts.map((p) => ({ slug: p.slug })) : [{ slug: EMPTY }];');
        // a page the website already has always wins over a post with the same name
        expect(file('helper').code).toContain('!hasOwnPage(p.slug)');
    });

    it('gives the developer one message with every file, the feed and the deploy hook steps', () => {
        for (const f of setup.files) expect(setup.developerBrief).toContain(`### ${f.path}`);
        expect(setup.developerBrief).toContain('No environment variable is needed');
        expect(setup.developerBrief).toContain('Cloudflare Pages: Settings, Builds, Deploy hooks');
        expect(setup.developerBrief).toContain('npm run build');
    });

    it('fits sites built like ours: list at another address, own header and footer, next-sitemap', () => {
        expect(file('list').note).toContain('import from "../blog/blog-feed"');
        expect(file('layout').path).toBe('app/blog/[slug]/layout.tsx');
        expect(file('layout').when).toBe('If your blog posts show a header and footer');
        expect(file('next-sitemap').code).toBe('"/blog/_no-posts",\n"/blog/_no-posts/",\n');
        expect(file('sitemap').when).toBe('If your website does not use next-sitemap');
        expect(file('build').note).toContain('--turbopack');
        expect(setup.developerBrief).toContain('### next-sitemap.config.js (if your website uses next-sitemap)');
    });
});
