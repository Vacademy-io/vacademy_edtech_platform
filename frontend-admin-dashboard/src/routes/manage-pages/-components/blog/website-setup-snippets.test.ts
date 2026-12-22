import { describe, expect, it } from 'vitest';
import { buildSetupSteps } from './website-setup-snippets';

describe('buildSetupSteps', () => {
    const steps = buildSetupSteps('https://api.example.com/feed/d1', 'https://telleo.ai/blog');

    it('fills in the feed address and the blog path', () => {
        expect(steps.find((s) => s.id === 'env')!.code).toBe('VACADEMY_BLOG_FEED_URL=https://api.example.com/feed/d1');
        expect(steps.find((s) => s.id === 'post')!.file).toBe('app/blog/[slug]/page.tsx');
        expect(steps.find((s) => s.id === 'refresh')!.code).toContain('revalidatePath("/blog", "layout")');
    });

    it('follows a site whose blog lives elsewhere', () => {
        const s = buildSetupSteps('f', 'https://vacademy.io/articles/');
        expect(s.find((x) => x.id === 'index')!.file).toBe('app/articles/page.tsx');
    });

    it('keeps only the refresh route optional', () => {
        expect(steps.filter((s) => s.optional).map((s) => s.id)).toEqual(['refresh']);
    });

    it('never leaves a static export with nothing to build (unpublishing the last post)', () => {
        const post = steps.find((s) => s.id === 'post')!.code;
        expect(post).toContain('export const dynamicParams = false;');
        expect(post).toContain('return all.length ? all : [{ slug: EMPTY }];');
    });
});
