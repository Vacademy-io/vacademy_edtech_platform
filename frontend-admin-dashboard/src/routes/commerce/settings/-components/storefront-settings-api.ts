import { useContext } from 'react';
import { QueryClient, QueryClientContext, useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asList, asRecord, instituteParams, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE } from '@/routes/commerce/-shared/commerce-urls';

/**
 * The one client of `GET/PUT /storefront-settings` (COMMERCE_SETTING
 * `mediaTags`, `leadMediaTag`, `contentBlocks`): the photo tags the product
 * editor offers, the lead tag the store shows first, and the content block
 * presets. The GET also shows the site the store lives on (its languages
 * belong to the site in Manage Pages and are only shown here).
 *
 * A key left out of the PUT keeps its value. The PUT answers the whole view,
 * which the screen puts straight into the query cache (a refetch right after a
 * save may read the replica).
 */
export const COMMERCE_STOREFRONT_SETTINGS = `${COMMERCE_BASE}/storefront-settings`;

const currentInstitute = (): string | null => {
    try {
        return getInstituteId() ?? null;
    } catch {
        return null;
    }
};

export const storefrontSettingsKeys = {
    all: () => ['commerce', currentInstitute() ?? 'none', 'storefront-settings'] as const,
};

export const MAX_MEDIA_TAGS = 20;
export const MEDIA_TAG_PATTERN = /^[A-Z0-9_]{1,32}$/;
export const MAX_CONTENT_BLOCKS = 30;
export const MAX_BLOCK_TITLE_LENGTH = 60;
export const MAX_BLOCK_CODE_LENGTH = 64;
export const PRESET_CODE_PATTERN = /^[a-z0-9]+(_[a-z0-9]+)*$/;
export const TITLE_LOCALES = ['hi', 'en'] as const;
export type TitleLocale = (typeof TITLE_LOCALES)[number];
export const BUILT_IN_MEDIA_TAGS = ['HERO', 'SWATCH', 'SIZE_CHART'];

export interface StorefrontSite {
    id: string | null;
    tag: string;
    base_locale: string | null;
    locales: string[];
    /** Admin path of the site's editor in Manage Pages. */
    editor_path: string;
}

export interface ContentBlockPreset {
    code: string;
    title: Record<TitleLocale, string>;
}

export interface StorefrontSettings {
    site: StorefrontSite | null;
    media_tags: string[];
    /** False while the shop uses the built-in tags. */
    media_tags_configured: boolean;
    default_media_tags: string[];
    lead_tag: string | null;
    content_blocks: ContentBlockPreset[];
    version: string | null;
}

export interface StorefrontSettingsUpdate {
    media_tags?: string[];
    lead_tag?: string | null;
    content_blocks?: { code: string; title: Partial<Record<TitleLocale, string>> }[];
    version?: string;
}

const strings = (value: unknown): string[] =>
    asList<unknown>(value).filter((item): item is string => typeof item === 'string' && item.trim() !== '');

/** The answer, fail-safe: anything missing reads as "no site, built-in tags, no presets". */
export function normalizeStorefrontSettings(data: unknown): StorefrontSettings {
    const r = asRecord(data) ?? {};
    const site = asRecord(r.site);
    const siteTag = str(site?.tag);
    const editor = str(site?.editor_path);
    const defaults = strings(r.default_media_tags);
    const tags = strings(r.media_tags);
    return {
        site:
            site && siteTag && editor?.startsWith('/manage-pages/')
                ? {
                      id: str(site.id),
                      tag: siteTag,
                      base_locale: str(site.base_locale),
                      locales: strings(site.locales),
                      editor_path: editor,
                  }
                : null,
        media_tags: tags.length > 0 ? tags : defaults.length > 0 ? defaults : BUILT_IN_MEDIA_TAGS,
        media_tags_configured: r.media_tags_configured === true,
        default_media_tags: defaults.length > 0 ? defaults : BUILT_IN_MEDIA_TAGS,
        lead_tag: str(r.lead_tag),
        content_blocks: asList<unknown>(r.content_blocks)
            .map((entry): ContentBlockPreset | null => {
                const block = asRecord(entry);
                const code = str(block?.code);
                if (!block || !code) return null;
                const title = asRecord(block.title) ?? {};
                return {
                    code,
                    title: {
                        hi: typeof title.hi === 'string' ? title.hi : '',
                        en: typeof title.en === 'string' ? title.en : '',
                    },
                };
            })
            .filter((block): block is ContentBlockPreset => block !== null),
        version: str(r.version),
    };
}

/* ── the screen's form ───────────────────────────────────────────────── */

export interface StorefrontForm {
    media_tags: string[];
    lead_tag: string | null;
    content_blocks: ContentBlockPreset[];
}

export const formOfStorefrontSettings = (settings: StorefrontSettings): StorefrontForm => ({
    media_tags: [...settings.media_tags],
    lead_tag: settings.lead_tag,
    content_blocks: settings.content_blocks.map((block) => ({ code: block.code, title: { ...block.title } })),
});

/** What a typed tag becomes: upper case, spaces and dashes as "_", other characters dropped. */
export const toMediaTag = (raw: string): string =>
    raw
        .toUpperCase()
        .replace(/[\s-]+/g, '_')
        .replace(/[^A-Z0-9_]/g, '')
        .slice(0, 32);

/** What a typed preset code becomes, as the product editor does it. */
export const toPresetCode = (raw: string): string =>
    raw
        .toLowerCase()
        .replace(/[^a-z0-9_]+/g, '_')
        .replace(/^_+/, '')
        .slice(0, MAX_BLOCK_CODE_LENGTH);

export type TagProblem = 'tagInvalid' | 'tagTaken' | 'tooManyTags';

/** Why a new tag cannot be added, or null. */
export function newTagProblem(form: StorefrontForm, tag: string): TagProblem | null {
    if (!MEDIA_TAG_PATTERN.test(tag)) return 'tagInvalid';
    if (form.media_tags.includes(tag)) return 'tagTaken';
    if (form.media_tags.length >= MAX_MEDIA_TAGS) return 'tooManyTags';
    return null;
}

export type PresetProblem = 'codeInvalid' | 'codeTaken' | 'titleTooLong';

/** Problems of each preset row by index (the server refuses the same). */
export function presetProblems(form: StorefrontForm): Record<number, PresetProblem> {
    const out: Record<number, PresetProblem> = {};
    const seen = new Set<string>();
    form.content_blocks.forEach((block, index) => {
        const code = block.code.trim();
        if (!PRESET_CODE_PATTERN.test(code) || code.length > MAX_BLOCK_CODE_LENGTH) out[index] = 'codeInvalid';
        else if (seen.has(code)) out[index] = 'codeTaken';
        else if (TITLE_LOCALES.some((lang) => block.title[lang].trim().length > MAX_BLOCK_TITLE_LENGTH))
            out[index] = 'titleTooLong';
        seen.add(code);
    });
    return out;
}

const tagsKey = (form: StorefrontForm) => JSON.stringify([form.media_tags, form.lead_tag]);
const blocksKey = (form: StorefrontForm) => JSON.stringify(blocksBody(form));

const blocksBody = (form: StorefrontForm): NonNullable<StorefrontSettingsUpdate['content_blocks']> =>
    form.content_blocks.map((block) => {
        const title: Partial<Record<TitleLocale, string>> = {};
        for (const lang of TITLE_LOCALES) {
            const text = block.title[lang].trim();
            if (text) title[lang] = text;
        }
        return { code: block.code.trim(), title };
    });

/** Which sections differ from what is stored. */
export function storefrontChanges(stored: StorefrontSettings, form: StorefrontForm): { tags: boolean; blocks: boolean } {
    const base = formOfStorefrontSettings(stored);
    return { tags: tagsKey(base) !== tagsKey(form), blocks: blocksKey(base) !== blocksKey(form) };
}

/**
 * The PUT body: only the sections that changed (tags and lead tag go
 * together), plus the version when the server sent one.
 */
export function storefrontUpdateBody(stored: StorefrontSettings, form: StorefrontForm): StorefrontSettingsUpdate {
    const changed = storefrontChanges(stored, form);
    return {
        ...(changed.tags ? { media_tags: [...form.media_tags], lead_tag: form.lead_tag } : {}),
        ...(changed.blocks ? { content_blocks: blocksBody(form) } : {}),
        ...(stored.version ? { version: stored.version } : {}),
    };
}

/** The preset title in a language, else in the other; null when the preset has none. */
export function presetTitle(preset: Pick<ContentBlockPreset, 'title'>, lang: TitleLocale): string | null {
    const own = preset.title[lang]?.trim();
    const other = preset.title[lang === 'hi' ? 'en' : 'hi']?.trim();
    return own || other || null;
}

/* ── requests ────────────────────────────────────────────────────────── */

export async function fetchStorefrontSettings(): Promise<StorefrontSettings> {
    const { data } = await authenticatedAxiosInstance.get(COMMERCE_STOREFRONT_SETTINGS, { params: instituteParams() });
    return normalizeStorefrontSettings(data);
}

export async function updateStorefrontSettings(body: StorefrontSettingsUpdate): Promise<StorefrontSettings> {
    const { data } = await authenticatedAxiosInstance.put(COMMERCE_STOREFRONT_SETTINGS, body, {
        params: instituteParams(),
    });
    return normalizeStorefrontSettings(data);
}

/** Stands in when a component renders outside a query provider: no request is made then. */
const NO_PROVIDER_CLIENT = new QueryClient();

/**
 * The shop's content block presets, for the product editor's "Add block":
 * empty until read, when the read fails, or outside a query provider (the
 * editor then offers only the free code, as before).
 */
export function useContentBlockPresets(): ContentBlockPreset[] {
    const client = useContext(QueryClientContext);
    const instituteId = currentInstitute();
    const query = useQuery(
        {
            queryKey: storefrontSettingsKeys.all(),
            queryFn: fetchStorefrontSettings,
            enabled: !!client && !!instituteId,
            staleTime: 5 * 60 * 1000,
            retry: false,
        },
        client ?? NO_PROVIDER_CLIENT
    );
    return query.data?.content_blocks ?? [];
}
