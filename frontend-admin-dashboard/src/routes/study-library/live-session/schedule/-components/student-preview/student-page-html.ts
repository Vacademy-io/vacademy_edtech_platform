/**
 * Builds the page a student sees for a public live class, so the admin can look at it before the class is
 * created: the chosen template (or the standard page), filled with THIS class's title, description, images and
 * time, with the registration form drawn from the fields configured in the wizard.
 *
 * The designs are the same HTML files the learner app renders (copied from one source, a test keeps them equal),
 * and the placeholder rules mirror the learner app's. The live form and countdown are drawn as look-alikes here:
 * the preview never submits anything.
 */
import dayjs from 'dayjs';
import frame from './preview-frame.html?raw';
import defaultPage from './designs/default-page.html?raw';
import classicSplit from './designs/classic-split.html?raw';
import spotlightHero from './designs/spotlight-hero.html?raw';
import editorial from './designs/editorial.html?raw';
import midnightEvent from './designs/midnight-event.html?raw';
import ticketPass from './designs/ticket-pass.html?raw';
import bentoGrid from './designs/bento-grid.html?raw';
import mobileFirst from './designs/mobile-first.html?raw';
import fullBleedPhoto from './designs/full-bleed-photo.html?raw';
import posterStage from './designs/poster-stage.html?raw';
import splitScreen from './designs/split-screen.html?raw';
import glassOverBlur from './designs/glass-over-blur.html?raw';
import longRead from './designs/long-read.html?raw';
import courseOverview from './designs/course-overview.html?raw';
import type { PublicPageSettings } from '@/services/live-session-settings';

/** The standard page plus every built-in template, in the order an admin picks from. */
export const PREVIEW_DESIGN_SOURCES: Record<string, string> = {
    'classic-split': classicSplit,
    'spotlight-hero': spotlightHero,
    editorial,
    'midnight-event': midnightEvent,
    'ticket-pass': ticketPass,
    'bento-grid': bentoGrid,
    'mobile-first': mobileFirst,
    'full-bleed-photo': fullBleedPhoto,
    'poster-stage': posterStage,
    'split-screen': splitScreen,
    'glass-over-blur': glassOverBlur,
    'long-read': longRead,
    'course-overview': courseOverview,
};
export const DEFAULT_PAGE_SOURCE = defaultPage;

export interface PreviewField {
    label: string;
    type?: string;
    required?: boolean;
    options?: string[];
}

export interface PreviewSessionData {
    title?: string;
    subject?: string;
    descriptionHtml?: string;
    startIso?: string;
    coverUrl?: string;
    thumbnailUrl?: string;
    instituteName?: string;
    instituteLogoUrl?: string;
    /** "₹499" — empty for a free class. */
    price?: string;
    location?: string;
}

/** Which page to draw: the standard one, a built-in template, or the institute's own HTML. */
export type PreviewChoice =
    | { kind: 'default' }
    | { kind: 'builtin'; templateId: string }
    | { kind: 'custom'; html: string; css: string }
    | { kind: 'site' };

export const LABEL_DEFAULTS: Record<string, string> = {
    live_badge: 'Live session',
    register_heading: 'Reserve your seat',
    register_cta: 'Register',
    starts_in: 'Starts in',
    about: 'About this session',
    date: 'Date',
    time: 'Time',
    entry: 'Entry',
    admit: 'Admit one',
    place: 'Venue',
};
const FREE_LABEL = 'Free';

export const choiceFromSettings = (publicPage?: PublicPageSettings | null): PreviewChoice => {
    if (publicPage?.mode === 'builtin' && publicPage.templateId && PREVIEW_DESIGN_SOURCES[publicPage.templateId]) {
        return { kind: 'builtin', templateId: publicPage.templateId };
    }
    if (publicPage?.mode === 'custom' && publicPage.customHtml?.trim()) {
        return { kind: 'custom', html: publicPage.customHtml, css: publicPage.customCss ?? '' };
    }
    if (publicPage?.mode === 'site') return { kind: 'site' };
    return { kind: 'default' };
};

const BLOCK_NOT_RE = /\{\{\^\s*([\w.]+)\s*\}\}([\s\S]*?)\{\{\/\s*\1\s*\}\}/g;
const BLOCK_RE = /\{\{#\s*([\w.]+)\s*\}\}([\s\S]*?)\{\{\/\s*\1\s*\}\}/g;
const TOKEN_RE = /\{\{\s*([\w.]+)\s*\}\}/g;
const STYLE_RE = /<style[^>]*>([\s\S]*?)<\/style>/gi;
const COMMENT_RE = /<!--[\s\S]*?-->\s*/g;
const SCRIPT_RE = /<script[\s\S]*?<\/script>/gi;
const SLOT_RE = /<div data-vacademy="([\w-]+)"><\/div>/g;
const HEX_RE = /^#[0-9a-f]{3,8}$/i;

const escapeHtml = (s: string): string =>
    s
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');

const applyTokens = (html: string, tokens: Record<string, string>): string =>
    html
        .replace(BLOCK_NOT_RE, (_m, key: string, body: string) => (tokens[key] ? '' : body))
        .replace(BLOCK_RE, (_m, key: string, body: string) => (tokens[key] ? body : ''))
        .replace(TOKEN_RE, (_m, key: string) => {
            const value = tokens[key] ?? '';
            return key === 'session.description_html' ? value : escapeHtml(value);
        });

const fieldKind = (type = ''): 'select' | 'textarea' | 'checkbox' | 'date' | 'number' | 'text' => {
    const t = type.toLowerCase();
    if (t.includes('drop') || t.includes('select')) return 'select';
    if (t.includes('area')) return 'textarea';
    if (t.includes('check') || t.includes('bool')) return 'checkbox';
    if (t.includes('date')) return 'date';
    if (t.includes('number')) return 'number';
    return 'text';
};

const fieldHtml = (f: PreviewField): string => {
    const label = `${escapeHtml(f.label)}${f.required ? ' <i>*</i>' : ''}`;
    const kind = fieldKind(f.type);
    if (kind === 'checkbox') {
        return `<div class="vxm-check"><input type="checkbox" disabled><span>${label}</span></div>`;
    }
    let control = '<input disabled>';
    if (kind === 'select') {
        const opts = (f.options ?? []).map((o) => `<option>${escapeHtml(o)}</option>`).join('');
        control = `<select disabled><option>—</option>${opts}</select>`;
    } else if (kind === 'textarea') {
        control = '<textarea disabled></textarea>';
    } else if (kind === 'date') {
        control = '<input type="date" disabled>';
    } else if (kind === 'number') {
        control = '<input type="number" disabled>';
    }
    return `<div class="vxm-field"><label>${label}</label>${control}</div>`;
};

export const buildMockForm = (fields: PreviewField[], cta: string): string =>
    `<div class="vxm-form">${fields.map(fieldHtml).join('')}<button class="vxm-btn" type="button">${escapeHtml(cta)}</button></div>`;

const mockCountdown = (): string =>
    '<div class="vxm-count"><div><b>03</b><small>d</small></div><div><b>14</b><small>h</small></div><div><b>22</b><small>m</small></div><div><b>09</b><small>s</small></div></div>';

const splitDesign = (source: string): { html: string; css: string } => ({
    css: Array.from(source.matchAll(STYLE_RE), (m) => (m[1] ?? '').trim()).join('\n'),
    html: source.replace(STYLE_RE, '').replace(COMMENT_RE, '').trim(),
});

const notice = (text: string): string =>
    frame
        .replace('{{VX_PRIMARY}}', 'slateblue')
        .replace('{{DESIGN_CSS}}', '')
        .replace('{{BODY}}', `<div class="vxm-notice">${escapeHtml(text)}</div>`);

interface BuildArgs {
    choice: PreviewChoice;
    session: PreviewSessionData;
    fields: PreviewField[];
    /** The institute's colour, when it is a plain hex value. */
    primaryColor?: string | null;
    /** Institute wording overrides for the template headings. */
    labels?: Record<string, string>;
}

export const buildStudentPageHtml = ({ choice, session, fields, primaryColor, labels }: BuildArgs): string => {
    if (choice.kind === 'site') {
        return notice(
            'This institute uses a page from its website for public classes. It is filled in the same way, but it cannot be previewed here. Open it from Manage Pages.'
        );
    }
    const source =
        choice.kind === 'builtin'
            ? (PREVIEW_DESIGN_SOURCES[choice.templateId] ?? DEFAULT_PAGE_SOURCE)
            : choice.kind === 'custom'
              ? `<style>${choice.css}</style>${choice.html}`
              : DEFAULT_PAGE_SOURCE;
    const { html, css } = splitDesign(source.replace(SCRIPT_RE, ''));

    const mergedLabels = { ...LABEL_DEFAULTS };
    for (const [key, value] of Object.entries(labels ?? {})) {
        if (key in mergedLabels && typeof value === 'string' && value.trim()) mergedLabels[key] = value.trim();
    }
    const when = session.startIso && dayjs(session.startIso).isValid() ? dayjs(session.startIso) : null;
    const cover = session.coverUrl ?? '';
    const tokens: Record<string, string> = {
        'session.title': session.title ?? '',
        'session.subject': session.subject ?? '',
        'session.date': when ? when.format('dddd, D MMM YYYY') : '',
        'session.date_short': when ? when.format('D MMM') : '',
        'session.month': when ? when.format('MMM').toUpperCase() : '',
        'session.day_num': when ? when.format('D') : '',
        'session.weekday': when ? when.format('dddd') : '',
        'session.time': when ? when.format('hh:mm A') : '',
        'session.timezone': '',
        'session.location': session.location ?? '',
        'session.price': session.price ?? '',
        'session.entry': session.price || FREE_LABEL,
        'session.cover': cover,
        'session.thumbnail': session.thumbnailUrl ?? '',
        'session.background': session.thumbnailUrl || cover,
        'session.music': '',
        'session.description_html': session.descriptionHtml?.trim()
            ? `<div class="vx-rich">${session.descriptionHtml}</div>`
            : '',
        'institute.name': session.instituteName ?? '',
        'institute.logo': session.instituteLogoUrl ?? '',
    };
    for (const [key, value] of Object.entries(mergedLabels)) tokens[`label.${key}`] = value;

    const filled = applyTokens(html, tokens).replace(SLOT_RE, (whole, name: string) => {
        if (name === 'registration-form') return buildMockForm(fields, mergedLabels.register_cta ?? 'Register');
        if (name === 'countdown') return mockCountdown();
        return whole;
    });
    const primary = primaryColor && HEX_RE.test(primaryColor) ? primaryColor : 'slateblue';
    return frame
        .replace('{{VX_PRIMARY}}', primary)
        .replace('{{DESIGN_CSS}}', () => css)
        .replace('{{BODY}}', () => filled);
};
