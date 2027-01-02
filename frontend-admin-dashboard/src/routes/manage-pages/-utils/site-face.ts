import { PRESET_SWATCH } from './theme-preset-colors';

/** What a card in the list of sites can show of a site: taken from the site itself. */
export interface SiteFace {
    pages: number;
    logo?: string;
    /** Its share image, or the picture at the top of its first page. */
    image?: string;
    /** The first thing a visitor reads. */
    headline?: string;
    color: string;
}

const text = (value: unknown): string | undefined => {
    if (typeof value !== 'string') return undefined;
    const plain = value
        .replace(/<[^>]*>/g, ' ')
        .replace(/&nbsp;/g, ' ')
        .replace(/&amp;/g, '&')
        .replace(/\s+/g, ' ')
        .trim();
    return plain || undefined;
};

const picture = (value: unknown): string | undefined =>
    typeof value === 'string' && /^https?:\/\//.test(value) ? value : undefined;

/** Reads the saved site. Anything missing or broken is left out rather than guessed. */
export function siteFace(catalogueJson: string | null | undefined): SiteFace {
    const face: SiteFace = { pages: 0, color: PRESET_SWATCH.default as string };
    if (!catalogueJson) return face;
    try {
        const site = JSON.parse(catalogueJson);
        const theme = site?.globalSettings?.theme;
        const first = site?.pages?.[0];
        const hero = (first?.components ?? []).find(
            (part: { type?: string; enabled?: boolean }) =>
                part?.type === 'heroSection' && part.enabled !== false
        )?.props;
        const header = site?.globalSettings?.layout?.header?.props;
        return {
            pages: Array.isArray(site?.pages) ? site.pages.length : 0,
            logo: picture(header?.logo),
            image:
                picture(first?.seo?.ogImage) ??
                picture(hero?.backgroundImage) ??
                picture(hero?.right?.image),
            headline: text(hero?.left?.title) ?? text(first?.seo?.metaTitle) ?? text(header?.title),
            color:
                (/^#[0-9a-f]{3,8}$/i.test(theme?.primaryColor ?? '') && theme.primaryColor) ||
                PRESET_SWATCH[theme?.preset ?? 'default'] ||
                face.color,
        };
    } catch {
        return face;
    }
}
