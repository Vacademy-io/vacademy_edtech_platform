import type { EmailBrandFont } from '@/services/email-brand-settings';

/**
 * Makes the brand web font degrade cleanly in the compiled email.
 *
 * Outlook for Windows, Outlook.com and Gmail never load web fonts, so whatever follows the
 * brand font in the stack is what those readers see. The editor's font pickers write the bare
 * name (`font-family:Cairo`, `<font face="Cairo">`), which leaves Outlook on Times New Roman.
 *
 * Working on the compiled HTML covers every way the font gets in (page default, block panel,
 * text toolbar, pasted text), and repairs existing templates the next time they are saved.
 */

const FALLBACK_STACK = 'Arial, sans-serif';
const OUTLOOK_CLASS = 'vac-brand-font';

// Installed with Windows/macOS: Outlook renders these itself, so they must not be overridden.
const SYSTEM_FONTS = new Set([
    'arial',
    'helvetica',
    'georgia',
    'times new roman',
    'courier new',
    'verdana',
    'tahoma',
    'trebuchet ms',
    'lucida sans unicode',
    'segoe ui',
    'calibri',
    'cambria',
]);

// Quoted values are consumed whole, so a ">" inside an attribute does not end the tag.
const OPENING_TAG = /<[a-z][\w:-]*(?:"[^"]*"|'[^']*'|[^'">])*>/gi;
const STYLE_ATTRIBUTE = /(\sstyle\s*=\s*)("[^"]*"|'[^']*')/i;
const FACE_ATTRIBUTE = /(\sface\s*=\s*)("[^"]*"|'[^']*')/i;
const CLASS_ATTRIBUTE = /(\sclass\s*=\s*)("[^"]*"|'[^']*')/i;
// Entities are matched as a unit: the ";" in &quot; is not the end of the declaration.
const FONT_FAMILY = /(font-family\s*:\s*)((?:&#?\w+;|[^;])+)/gi;

const familyName = (family: string): string =>
    family
        .replace(/!important/i, '')
        .replace(/&quot;|&apos;|&#0*39;|&#0*34;|["']/gi, '')
        .trim()
        .toLowerCase();

/** The stack with fallbacks added if it had none, or null when it doesn't lead with the font. */
function withFallback(stack: string, brandName: string): string | null {
    const families = stack.split(',');
    if (familyName(families[0] ?? '') !== brandName) return null;
    if (families.length > 1) return stack;
    const important = /\s*!important\s*$/i.exec(stack)?.[0] ?? '';
    return `${stack.slice(0, stack.length - important.length).trim()}, ${FALLBACK_STACK}${important}`;
}

function rewriteTag(tag: string, brandName: string): string {
    let usesBrandFont = false;
    const apply = (stack: string): string => {
        const next = withFallback(stack, brandName);
        if (next === null) return stack;
        usesBrandFont = true;
        return next;
    };

    let result = tag
        .replace(
            STYLE_ATTRIBUTE,
            (_match, prefix: string, value: string) =>
                prefix +
                value[0] +
                value
                    .slice(1, -1)
                    .replace(
                        FONT_FAMILY,
                        (_m, property: string, stack: string) => property + apply(stack)
                    ) +
                value[0]
        )
        .replace(
            FACE_ATTRIBUTE,
            (_match, prefix: string, value: string) =>
                prefix + value[0] + apply(value.slice(1, -1)) + value[0]
        );
    if (!usesBrandFont) return tag;

    if (CLASS_ATTRIBUTE.test(result)) {
        result = result.replace(CLASS_ATTRIBUTE, (_match, prefix: string, value: string) => {
            const classes = `${value.slice(1, -1)} ${OUTLOOK_CLASS}`.trim();
            return prefix + value[0] + classes + value[0];
        });
    } else {
        result = result.replace(/^<[a-z][\w:-]*/i, (name) => `${name} class="${OUTLOOK_CLASS}"`);
    }
    return result;
}

export function applyBrandFontFallback(html: string, font?: EmailBrandFont | null): string {
    const brandName = familyName(font?.name ?? '');
    if (!font || !brandName || SYSTEM_FONTS.has(brandName)) return html;

    let used = false;
    const body = html.replace(OPENING_TAG, (tag) => {
        const next = rewriteTag(tag, brandName);
        if (next !== tag) used = true;
        return next;
    });
    if (!used) return html;

    const head: string[] = [];
    // MJML only emits the font link when a style attribute uses the font, so text styled from
    // the toolbar alone (<font face>) would otherwise ship without it.
    const escapedHref = font.href.replace(/&(?!amp;)/g, '&amp;').replace(/"/g, '&quot;');
    if (font.href && !html.includes(font.href) && !html.includes(escapedHref)) {
        head.push(
            `<!--[if !mso]><!--><link href="${escapedHref}" rel="stylesheet" type="text/css"><!--<![endif]-->`
        );
    }
    // Desktop Outlook can skip the stack altogether when its first font is missing, so name the
    // fallback outright. Scoped to a class so text set in another font keeps it.
    head.push(
        `<!--[if mso]><style type="text/css">.${OUTLOOK_CLASS} { font-family: ${FALLBACK_STACK} !important; }</style><![endif]-->`
    );
    const block = head.join('\n');
    return /<\/head>/i.test(body)
        ? body.replace(/<\/head>/i, (close) => `${block}\n${close}`)
        : `${block}\n${body}`;
}
