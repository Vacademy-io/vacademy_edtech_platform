import { describe, it, expect } from 'vitest';
import { findPropPath } from './field-focus';

const hero = {
    eyebrow: 'अहिंसक हथकरघा',
    title: 'चल-चरखा केंद्रों में प्रशिक्षित बहनों के हाथों से बुना',
    text: 'अहिंसक सूती साड़ियाँ, धोती-दुपट्टा और जैन पूजा सामग्री — धागे की माँड़ में पशु-चर्बी के बिना।',
    image: 'https://d1om4dxj9e7kkd.cloudfront.net/x/hero-loom.jpg',
    primary: { label: 'ख़रीदारी करें', route: '/shop' },
    stats: [
        { value: '15', label: 'केंद्र' },
        { value: '1,199+', label: 'प्रशिक्षित बहनें' },
    ],
};

describe('findPropPath', () => {
    it('finds exact text, nested and in lists', () => {
        expect(findPropPath(hero, { text: 'चल-चरखा केंद्रों में  प्रशिक्षित बहनों के हाथों से बुना' })).toEqual(['title']);
        expect(findPropPath(hero, { text: 'ख़रीदारी करें' })).toEqual(['primary', 'label']);
        expect(findPropPath(hero, { text: 'प्रशिक्षित बहनें' })).toEqual(['stats', 1, 'label']);
        expect(findPropPath(hero, { text: '1,199+' })).toEqual(['stats', 1, 'value']);
    });
    it('matches a clicked container holding a value, or a line inside a value', () => {
        expect(findPropPath(hero, { text: '1,199+ प्रशिक्षित बहनें' })).toEqual(['stats', 1, 'label']);
        expect(findPropPath(hero, { text: 'धोती-दुपट्टा और जैन पूजा' })).toEqual(['text']);
    });
    it('matches images by address or file name (renditions)', () => {
        expect(findPropPath(hero, { image: hero.image })).toEqual(['image']);
        expect(findPropPath(hero, { image: 'https://cdn.example/r/hero-loom-800w.webp?v=2' })).toEqual(['image']);
        expect(findPropPath(hero, { image: 'https://cdn.example/other.jpg' })).toBeNull();
    });
    it('gives up on text that is nowhere', () => {
        expect(findPropPath(hero, { text: 'Add to cart' })).toBeNull();
    });
});
