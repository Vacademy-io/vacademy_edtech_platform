/**
 * Reads the admin portal screen for the assistant: the page, headings, buttons, links, fields, tabs
 * and table rows, each with a numbered ref the assistant can act on. Read from the live page, so every
 * screen works the same way, including ones added later. The assistant's own panel and overlays
 * (marked data-agent-ignore) are left out. An open dialog is read on its own, as it is what the user
 * can use.
 */

const IGNORE = '[data-agent-ignore]';
const MAX_LINES = 220;
const MAX_CHARS = 14000;
const MAX_ROWS_PER_TABLE = 25;
const NAME_CHARS = 80;

const SELECTOR = [
    'a[href]',
    'button',
    'input:not([type=hidden])',
    'select',
    'textarea',
    '[contenteditable="true"]',
    '[role=button]',
    '[role=link]',
    '[role=tab]',
    '[role=checkbox]',
    '[role=radio]',
    '[role=switch]',
    '[role=combobox]',
    '[role=menuitem]',
    '[role=menuitemradio]',
    '[role=menuitemcheckbox]',
    '[role=option]',
    '[role=treeitem]',
    'h1',
    'h2',
    'h3',
    'h4',
    '[role=heading]',
    '[role=status]',
    '[role=alert]',
    'tr',
    '[role=row]',
].join(',');

let refs = new Map<number, Element>();

export function elementFor(ref: number): Element | null {
    const el = refs.get(Number(ref));
    return el && el.isConnected ? el : null;
}

function clean(text: string | null | undefined, max = NAME_CHARS): string {
    const t = (text ?? '').replace(/\s+/g, ' ').trim();
    return t.length > max ? `${t.slice(0, max - 1)}…` : t;
}

/** Width the assistant's side panel takes at the right edge (set by layout-container). */
function assistantRoom(): number {
    const v = getComputedStyle(document.documentElement).getPropertyValue('--assistant-room');
    return Number.parseFloat(v) || 0;
}

export function isVisible(el: Element): boolean {
    if (el.closest(IGNORE)) return false;
    const rects = el.getClientRects();
    if (!rects.length) return false;
    const r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1) return false;
    // Parked off-screen to the side (closed drawers) or under the assistant's own panel: not on screen.
    // Content further down a scrolling page still counts (it is scrolled into view before use).
    if (r.right <= 0 || r.left >= window.innerWidth - assistantRoom() - 1) return false;
    const style = window.getComputedStyle(el);
    return style.visibility !== 'hidden' && style.opacity !== '0';
}

function labelledBy(el: Element): string {
    const ids = el.getAttribute('aria-labelledby');
    if (!ids) return '';
    return ids
        .split(/\s+/)
        .map((id) => document.getElementById(id)?.textContent ?? '')
        .join(' ');
}

function labelFor(el: Element): string {
    const id = el.getAttribute('id');
    if (id) {
        const label = document.querySelector(`label[for="${CSS.escape(id)}"]`);
        if (label?.textContent) return label.textContent;
    }
    const wrapping = el.closest('label');
    if (wrapping?.textContent) return wrapping.textContent;
    // A field inside a form item: the nearest parent (up to three levels) holding exactly one label.
    let parent = el.parentElement;
    for (let i = 0; i < 3 && parent; i += 1, parent = parent.parentElement) {
        const labels = parent.querySelectorAll('label');
        if (labels.length === 1) return labels[0]?.textContent ?? '';
        if (labels.length > 1) break;
    }
    return '';
}

export function nameOf(el: Element): string {
    const html = el as HTMLElement;
    const tag = el.tagName.toLowerCase();
    const isField = tag === 'input' || tag === 'textarea' || tag === 'select';
    const candidates = [
        el.getAttribute('aria-label'),
        labelledBy(el),
        isField ? labelFor(el) : '',
        el.getAttribute('placeholder'),
        el.getAttribute('title'),
        el.getAttribute('alt'),
        isField ? '' : html.innerText,
        el.getAttribute('name'),
    ];
    for (const c of candidates) {
        const t = clean(c);
        if (t) return t;
    }
    // An icon-only button: the icon's own title or the svg's label.
    const svgTitle = el.querySelector('svg title')?.textContent;
    return clean(svgTitle) || '';
}

function roleOf(el: Element): string {
    const explicit = el.getAttribute('role');
    if (explicit) return explicit;
    const tag = el.tagName.toLowerCase();
    if (tag === 'a') return 'link';
    if (/^h[1-4]$/.test(tag)) return 'heading';
    if (tag === 'tr') return 'row';
    if (tag === 'select') return 'select';
    if (tag === 'textarea') return 'textbox';
    if (tag === 'input') {
        const type = (el as HTMLInputElement).type;
        if (type === 'checkbox' || type === 'radio') return type;
        if (type === 'password') return 'password field';
        if (type === 'search') return 'searchbox';
        if (type === 'date' || type === 'time' || type === 'datetime-local') return `${type} field`;
        return 'textbox';
    }
    return tag;
}

function extras(el: Element, role: string): string {
    const out: string[] = [];
    const html = el as HTMLInputElement;
    if (el instanceof HTMLInputElement && el.type === 'password') {
        // Never read a password, not even its length.
        out.push(html.value ? 'filled' : 'empty');
    } else if (role === 'textbox' || role === 'searchbox' || role.endsWith('field') || role === 'select') {
        out.push(`value="${clean(html.value, 60)}"`);
    }
    if (role === 'combobox') out.push(`value="${clean((el as HTMLElement).innerText, 60)}"`);
    if (html.checked || el.getAttribute('aria-checked') === 'true') out.push('checked');
    if (el.getAttribute('aria-selected') === 'true' || el.getAttribute('data-state') === 'active')
        out.push('selected');
    if (el.getAttribute('aria-current')) out.push('current');
    if (el.getAttribute('aria-expanded') === 'true') out.push('open');
    if (html.disabled || el.getAttribute('aria-disabled') === 'true') out.push('disabled');
    if ((html as HTMLInputElement).required) out.push('required');
    return out.length ? ` ${out.join(' ')}` : '';
}

function rowText(el: Element): string {
    const cells = Array.from(el.querySelectorAll('th,td,[role=cell],[role=gridcell],[role=columnheader]'));
    // Cells keep their full text (pages often cut it short on screen with "…"; the words matter).
    const parts = (cells.length ? cells : [el]).map((c) => clean((c as HTMLElement).innerText, 90));
    return parts.filter(Boolean).join(' | ').slice(0, 420);
}

/** Which table row an element sits in (its first cells), so buttons repeated on every row are told apart. */
function rowContext(el: Element, name: string): string {
    const row = el.closest('tr,[role=row]');
    if (!row) return '';
    const cells = Array.from(row.querySelectorAll('td,th,[role=cell],[role=gridcell]'))
        .map((c) => clean((c as HTMLElement).innerText, 40))
        .filter((t) => t && t !== name)
        .slice(0, 2);
    return cells.length ? ` in row "${cells.join(' | ')}"` : '';
}

/**
 * The element the screen is about: an open MODAL dialog when there is one (it blocks the page), else the
 * whole page. Menus and popovers also use role=dialog but leave the page usable, so they do not count.
 */
function screenRoot(): Element {
    // A modal is open when the shared Dialog's overlay is up, or the app root was hidden for one.
    const overlayUp = Array.from(document.querySelectorAll('[data-dialog-overlay][data-state="open"]')).some(
        (o) => o.getClientRects().length > 0
    );
    const pageHidden =
        overlayUp ||
        document.getElementById('root')?.getAttribute('aria-hidden') === 'true' ||
        document.getElementById('root')?.hasAttribute('data-aria-hidden') === true;
    const dialogs = Array.from(document.querySelectorAll('[role=dialog],[role=alertdialog]')).filter(
        (d) =>
            isVisible(d) &&
            (d.getAttribute('role') === 'alertdialog' ||
                d.getAttribute('aria-modal') === 'true' ||
                (pageHidden && !d.closest('#root')))
    );
    return dialogs[dialogs.length - 1] ?? document.body;
}

/** A fresh reading of the screen, as text lines for the assistant. Refs from earlier readings expire. */
export function readScreen(): string {
    document
        .querySelectorAll('[data-agent-ref]')
        .forEach((el) => el.removeAttribute('data-agent-ref'));
    refs = new Map();
    let next = 1;

    const root = screenRoot();
    const lines: string[] = [
        `Page: ${window.location.pathname}${window.location.search}`,
        `Title: ${clean(document.title, 100)}`,
    ];
    if (root !== document.body) lines.push(`A dialog is open: "${nameOf(root) || 'dialog'}"`);

    const rowsPerTable = new Map<Element, number>();
    let hidden = 0;
    let menuLinks = 0;
    let chars = 0;
    for (const el of Array.from(root.querySelectorAll(SELECTOR))) {
        if (!isVisible(el)) continue;
        // The portal's left menu is summarised in one line: pages are found with find_page instead.
        if (root === document.body && el.closest('[data-side="left"], [data-agent-menu]')) {
            menuLinks += 1;
            continue;
        }
        const role = roleOf(el);
        // Buttons and links inside a row are read with the row's text and still get their own refs.
        let line: string;
        if (role === 'row') {
            const table = el.closest('table,[role=table],[role=grid]') ?? root;
            const n = (rowsPerTable.get(table) ?? 0) + 1;
            rowsPerTable.set(table, n);
            if (n > MAX_ROWS_PER_TABLE) {
                hidden += 1;
                continue;
            }
            const text = rowText(el);
            if (!text) continue;
            line = `row: ${text}`;
        } else if (role === 'heading') {
            const text = nameOf(el);
            if (!text) continue;
            line = `heading "${text}"`;
        } else {
            const name = nameOf(el);
            if (!name && role !== 'textbox' && role !== 'searchbox') continue;
            line = `${role} "${name}"${extras(el, role)}${rowContext(el, name)}`;
        }
        if (lines.length >= MAX_LINES || chars > MAX_CHARS) {
            hidden += 1;
            continue;
        }
        const ref = next++;
        refs.set(ref, el);
        el.setAttribute('data-agent-ref', String(ref));
        const full = `[${ref}] ${line}`;
        lines.push(full);
        chars += full.length;
    }
    if (menuLinks) lines.splice(2, 0, `Left menu: ${menuLinks} items (pick pages with find_page).`);
    if (hidden) lines.push(`… ${hidden} more items not shown (filter or search to narrow the page).`);
    return lines.join('\n');
}
