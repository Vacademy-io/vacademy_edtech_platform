/**
 * Runs the assistant's screen actions on the live portal page: open a page, click, type, choose an
 * option, point at something. Each action shows where it works (spotlight + cursor), waits for the page
 * to settle and answers with a fresh reading of the screen. Clicks on buttons that save, send, create or
 * delete wait for the admin's Allow; in "show me" mode they are refused so the admin clicks themselves.
 */
import { elementFor, isVisible, nameOf, readScreen } from './screen-reader';
import { useAgentStore } from './agent-store';

export type ScreenVerb =
    | 'screen_look'
    | 'screen_go'
    | 'screen_click'
    | 'screen_type'
    | 'screen_choose'
    | 'screen_point';

export interface ScreenArgs {
    route?: string;
    search?: Record<string, unknown>;
    ref?: number;
    text?: string;
    enter?: boolean;
    option?: string;
    note?: string;
    why?: string;
}

export type Navigate = (to: string, search: Record<string, unknown>) => void;

/** The portal's real page paths (from the router), so a guessed path is caught before it is opened. */
export type KnownPaths = () => string[];

function closestPaths(wanted: string, paths: string[]): string[] {
    const words = wanted.toLowerCase().split(/[^a-z0-9]+/).filter((w) => w.length > 2);
    return paths
        .map((p) => ({ p, score: words.filter((w) => p.toLowerCase().includes(w)).length }))
        .filter((x) => x.score > 0)
        .sort((a, b) => b.score - a.score || a.p.length - b.p.length)
        .slice(0, 8)
        .map((x) => x.p);
}

/** Words on buttons that change data. Clicking one waits for the admin. */
const CHANGES_DATA =
    /\b(save|submit|create|delete|remove|send|confirm|update|publish|enrol|enroll|terminate|schedule|assign|pay|refund|archive|deactivate|approve|reject|import|upload|move|make inactive|cancel class|end class)\b/i;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Waits until the page stops changing (or maxMs), so the next reading shows the result. */
export async function settle(maxMs = 4000, quietMs = 400): Promise<void> {
    await sleep(120);
    await new Promise<void>((resolve) => {
        let timer = setTimeout(done, quietMs);
        const stop = setTimeout(done, maxMs);
        const observer = new MutationObserver(() => {
            clearTimeout(timer);
            timer = setTimeout(done, quietMs);
        });
        observer.observe(document.body, { subtree: true, childList: true, attributes: true, characterData: true });
        function done() {
            observer.disconnect();
            clearTimeout(timer);
            clearTimeout(stop);
            resolve();
        }
    });
}

/** Submit buttons that only look things up or move on (they change no data). */
const READ_ONLY_SUBMIT = /\b(search|filter|apply|find|go|login|log in|sign in|next|continue|back|show|view|preview)\b/i;

export function changesData(el: Element): boolean {
    const name = nameOf(el);
    if (CHANGES_DATA.test(name)) return true;
    const submits = el instanceof HTMLButtonElement && el.type === 'submit' && !!el.closest('form');
    return submits && !READ_ONLY_SUBMIT.test(name);
}

async function showAt(el: Element, note?: string | null) {
    // Scroll only when the element is out of view, and only up or down: scrolling sideways shifts wide
    // pages (tables, filter bars) and leaves them cut off.
    const before = el.getBoundingClientRect();
    if (before.top < 64 || before.bottom > window.innerHeight - 24) {
        const scroller = scrollParent(el);
        const delta = before.top - window.innerHeight / 2 + before.height / 2;
        if (scroller) scroller.scrollBy({ top: delta, behavior: 'smooth' });
        else window.scrollBy({ top: delta, behavior: 'smooth' });
        await sleep(300);
    }
    const r = el.getBoundingClientRect();
    const store = useAgentStore.getState();
    store.spotlight(el, note ?? null);
    store.moveCursor({ x: r.left + Math.min(r.width / 2, 40), y: r.top + r.height / 2 });
    await sleep(450);
}

/** The nearest ancestor that scrolls vertically (null: the window). */
function scrollParent(el: Element): Element | null {
    for (let p = el.parentElement; p; p = p.parentElement) {
        const style = window.getComputedStyle(p);
        if (/(auto|scroll)/.test(style.overflowY) && p.scrollHeight > p.clientHeight + 4) return p;
    }
    return null;
}

/** A real click as the user would make it (pointer events first: some menus open on pointerdown). */
function press(el: Element) {
    const r = el.getBoundingClientRect();
    const at = { bubbles: true, cancelable: true, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    el.dispatchEvent(new PointerEvent('pointerdown', { ...at, pointerType: 'mouse', isPrimary: true }));
    el.dispatchEvent(new MouseEvent('mousedown', at));
    el.dispatchEvent(new PointerEvent('pointerup', { ...at, pointerType: 'mouse', isPrimary: true }));
    el.dispatchEvent(new MouseEvent('mouseup', at));
    (el as HTMLElement).click();
}

/** Sets a field's value the way typing does, so the page's own form code sees it. */
function setValue(el: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string) {
    const proto = Object.getPrototypeOf(el) as object;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
    if (setter) setter.call(el, value);
    else el.value = value;
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
}

function stale(ref: unknown) {
    return { ok: false, error: `No element [${String(ref)}] on the screen now; read the screen again.` };
}

function optionText(el: Element) {
    return ((el as HTMLElement).innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
}

function findOption(wanted: string): Element | null {
    const w = wanted.trim().toLowerCase();
    const items = Array.from(
        document.querySelectorAll(
            '[role=option],[role=menuitem],[role=menuitemradio],[role=menuitemcheckbox],[role=treeitem],[cmdk-item],[data-radix-collection-item]'
        )
    ).filter(isVisible);
    return (
        items.find((i) => optionText(i).toLowerCase() === w) ??
        items.find((i) => optionText(i).toLowerCase().includes(w)) ??
        null
    );
}

function visibleOptions(): string {
    return Array.from(document.querySelectorAll('[role=option],[role=menuitem],[cmdk-item]'))
        .filter(isVisible)
        .map(optionText)
        .filter(Boolean)
        .slice(0, 30)
        .join(' | ');
}

export async function runScreenAction(
    verb: ScreenVerb,
    args: ScreenArgs,
    navigate: Navigate,
    knownPaths?: KnownPaths
): Promise<Record<string, unknown>> {
    const store = useAgentStore.getState();
    const mode = store.mode;
    if (mode === 'tell' && verb !== 'screen_look') {
        return { ok: false, error: 'The user chose "Just tell me": answer in words and do not move the screen.' };
    }

    switch (verb) {
        case 'screen_look':
            break;

        case 'screen_go': {
            const to = String(args.route ?? '');
            if (!/^\/[A-Za-z0-9\-_/]*$/.test(to)) return { ok: false, error: `Not a portal page: ${to}` };
            const paths = knownPaths?.() ?? [];
            const clean = to.replace(/\/+$/, '') || '/';
            if (paths.length && !paths.includes(clean) && !paths.includes(`${clean}/`)) {
                return {
                    ok: false,
                    error: `${to} is not a page of this portal.`,
                    closest_pages: closestPaths(to, paths),
                    hint: 'Pick one of these, or use the sidebar links on the screen.',
                };
            }
            store.spotlight(null);
            navigate(to, args.search && typeof args.search === 'object' ? args.search : {});
            await settle(6000, 600);
            break;
        }

        case 'screen_click': {
            const el = elementFor(Number(args.ref));
            if (!el) return stale(args.ref);
            const label = nameOf(el) || 'this button';
            if (changesData(el)) {
                if (mode === 'show') {
                    await showAt(el, args.why ?? `Click “${label}” when you are ready.`);
                    return {
                        ok: false,
                        error: `“${label}” changes data. In "Show me" mode the user clicks it; it is spotlit for them.`,
                        screen: readScreen(),
                    };
                }
                await showAt(el, `Waiting for your OK to click “${label}”`);
                const allowed = await store.ask(label);
                if (!allowed) {
                    store.spotlight(null);
                    return { ok: false, stopped: true, error: `The user stopped the click on “${label}”.` };
                }
            } else {
                await showAt(el, args.why ?? null);
            }
            if (!el.isConnected) return stale(args.ref);
            press(el);
            await settle(5000, 500);
            break;
        }

        case 'screen_type': {
            const el = elementFor(Number(args.ref));
            if (!el) return stale(args.ref);
            await showAt(el, args.why ?? null);
            const html = el as HTMLElement;
            html.focus();
            if (el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement) {
                setValue(el, String(args.text ?? ''));
            } else if (html.isContentEditable) {
                html.innerText = String(args.text ?? '');
                html.dispatchEvent(new Event('input', { bubbles: true }));
            } else {
                return { ok: false, error: `[${args.ref}] is not a field you can type into.` };
            }
            if (args.enter) {
                const key = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true };
                html.dispatchEvent(new KeyboardEvent('keydown', key));
                html.dispatchEvent(new KeyboardEvent('keyup', key));
                html.closest('form')?.requestSubmit?.();
            }
            await settle(2500, 500);
            break;
        }

        case 'screen_choose': {
            const el = elementFor(Number(args.ref));
            if (!el) return stale(args.ref);
            const wanted = String(args.option ?? '');
            await showAt(el, args.why ?? null);
            if (el instanceof HTMLSelectElement) {
                const opt = Array.from(el.options).find(
                    (o) => o.text.trim().toLowerCase() === wanted.toLowerCase()
                ) ?? Array.from(el.options).find((o) => o.text.toLowerCase().includes(wanted.toLowerCase()));
                if (!opt) return { ok: false, error: `No option “${wanted}” in that list.` };
                setValue(el, opt.value);
            } else {
                press(el);
                await settle(1200, 250);
                const option = findOption(wanted);
                if (!option) {
                    return {
                        ok: false,
                        error: `No option “${wanted}” appeared. Options seen: ${visibleOptions() || 'none'}.`,
                        screen: readScreen(),
                    };
                }
                await showAt(option, null);
                press(option);
            }
            await settle(3000, 400);
            break;
        }

        case 'screen_point': {
            const el = elementFor(Number(args.ref));
            if (!el) return stale(args.ref);
            await showAt(el, args.note ?? args.why ?? null);
            return { ok: true, pointed: nameOf(el) };
        }

        default:
            return { ok: false, error: `Unknown screen action ${String(verb)}` };
    }
    if (verb !== 'screen_look') store.spotlight(null);
    return { ok: true, screen: readScreen() };
}

// Development only: lets a local test drive the same actions from the browser console.
if (import.meta.env.DEV && typeof window !== 'undefined') {
    (window as unknown as { __agentScreen?: unknown }).__agentScreen = {
        readScreen,
        runScreenAction,
        store: useAgentStore,
    };
}
