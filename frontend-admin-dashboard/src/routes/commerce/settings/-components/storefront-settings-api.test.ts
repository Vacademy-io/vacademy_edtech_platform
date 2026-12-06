import { describe, expect, it } from 'vitest';
import {
    formOfStorefrontSettings,
    newTagProblem,
    normalizeStorefrontSettings,
    presetProblems,
    presetTitle,
    storefrontUpdateBody,
    toMediaTag,
    toPresetCode,
} from './storefront-settings-api';

const stored = normalizeStorefrontSettings({
    site: { id: 'cat-1', tag: 'shop', base_locale: 'hi', locales: ['hi', 'en'], editor_path: '/manage-pages/editor/shop' },
    media_tags: ['REAL', 'RENDER'],
    media_tags_configured: true,
    default_media_tags: ['HERO', 'SWATCH', 'SIZE_CHART'],
    lead_tag: 'REAL',
    content_blocks: [{ code: 'care', title: { hi: 'देखभाल', en: 'Care' } }],
    version: 'v-one',
});

describe('storefront settings client', () => {
    it('reads the answer fail-safe', () => {
        expect(stored.site?.locales).toEqual(['hi', 'en']);
        const empty = normalizeStorefrontSettings(null);
        expect(empty.site).toBeNull();
        expect(empty.media_tags).toEqual(['HERO', 'SWATCH', 'SIZE_CHART']);
        expect(empty.content_blocks).toEqual([]);
        expect(empty.version).toBeNull();
        // A site whose editor path does not lead into Manage Pages is not linked.
        expect(normalizeStorefrontSettings({ site: { tag: 'x', editor_path: 'https://elsewhere.test' } }).site).toBeNull();
    });

    it('sends only the sections that changed, with the version', () => {
        const form = formOfStorefrontSettings(stored);
        expect(storefrontUpdateBody(stored, form)).toEqual({ version: 'v-one' });

        const blocks = { ...form, content_blocks: [...form.content_blocks, { code: 'story', title: { hi: '', en: ' Story ' } }] };
        expect(storefrontUpdateBody(stored, blocks)).toEqual({
            content_blocks: [
                { code: 'care', title: { hi: 'देखभाल', en: 'Care' } },
                { code: 'story', title: { en: 'Story' } },
            ],
            version: 'v-one',
        });

        const lead = { ...form, lead_tag: 'RENDER' };
        expect(storefrontUpdateBody(stored, lead)).toEqual({ media_tags: ['REAL', 'RENDER'], lead_tag: 'RENDER', version: 'v-one' });
    });

    it('checks tags and presets as the server does', () => {
        const form = formOfStorefrontSettings(stored);
        expect(toMediaTag('real photo-1!')).toBe('REAL_PHOTO_1');
        expect(newTagProblem(form, 'REAL')).toBe('tagTaken');
        expect(newTagProblem(form, '')).toBe('tagInvalid');
        expect(newTagProblem({ ...form, media_tags: Array.from({ length: 20 }, (_, i) => `T${i}`) }, 'NEW')).toBe('tooManyTags');
        expect(newTagProblem(form, 'SWATCH')).toBeNull();

        expect(toPresetCode('Size Guide')).toBe('size_guide');
        const problems = presetProblems({
            ...form,
            content_blocks: [
                { code: 'care', title: { hi: '', en: '' } },
                { code: 'care', title: { hi: '', en: '' } },
                { code: 'bad__code', title: { hi: '', en: '' } },
                { code: 'long', title: { hi: 'x'.repeat(61), en: '' } },
            ],
        });
        expect(problems).toEqual({ 1: 'codeTaken', 2: 'codeInvalid', 3: 'titleTooLong' });
        expect(presetTitle({ title: { hi: '', en: 'Care' } }, 'hi')).toBe('Care');
        expect(presetTitle({ title: { hi: '', en: '' } }, 'en')).toBeNull();
    });
});
