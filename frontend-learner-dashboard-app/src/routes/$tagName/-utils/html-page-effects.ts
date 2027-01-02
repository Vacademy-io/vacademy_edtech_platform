/**
 * Motion effects for a pasted HTML page, from a fixed list the site owns.
 *
 * A pasted page cannot run its own scripts (they are stripped, and must stay
 * stripped). The effects a designed marketing page usually wants — a headline
 * that slides in word by word, sections that rise as you reach them, numbers
 * that count up, a 3D hero — are ordinary behaviour, so they live here once, as
 * code we review, and a page opts in by naming them in its `effects` list. The
 * page keeps only markup: `data-reveal`, `data-count`, `data-tilt` … tell an
 * effect which elements are its own, and the page's CSS styles the states.
 *
 * How a page's CSS reacts: every switched-on effect puts `fx` and `fx-<name>`
 * on the section's host element, and effects add state classes there too
 * (`pl-done`, `scrolled`, `nav-hide`, `cursor-on`). In the page's CSS these are
 * written as `:host(.fx-scrollReveal) [data-reveal] { … }`. A page that lists
 * no effects never gets any of it and renders exactly as before.
 *
 * Plain page fallback: visitors who ask for less motion, very low-memory
 * devices and Data Saver get the page with no effects at all (no `fx` classes,
 * so the CSS-gated starting states never apply). One effect failing switches
 * only that one off.
 */

import { isTakingOverPrint } from '@/lib/site-print';

export const HTML_PAGE_EFFECTS = [
    'preloader',
    'heroText',
    'hero3d',
    'parallax',
    'smoothScroll',
    'scrollReveal',
    'taglineReveal',
    'counters',
    'tilt',
    'magnetic',
    'marquee',
    'cursor',
    'stickySteps',
    'navMorph',
] as const;

export type HtmlPageEffect = (typeof HTML_PAGE_EFFECTS)[number];

/** Keeps only effect names we know, once each, in the order given. Anything else is ignored. */
export const normalizeEffects = (value: unknown): HtmlPageEffect[] => {
    if (!Array.isArray(value)) return [];
    const known = new Set<string>(HTML_PAGE_EFFECTS);
    const out: HtmlPageEffect[] = [];
    for (const v of value) {
        if (typeof v === 'string' && known.has(v) && !out.includes(v as HtmlPageEffect)) out.push(v as HtmlPageEffect);
    }
    return out;
};

type Dispose = () => void;

interface Ctx {
    host: HTMLElement;
    root: ShadowRoot;
    fine: boolean;
    mobile: boolean;
    /** Registers a cleanup to run when the page is torn down. */
    own: (d: Dispose) => void;
    listen: (
        target: EventTarget,
        type: string,
        fn: (e: any) => void,
        opts?: AddEventListenerOptions | boolean,
    ) => void;
    raf: (fn: FrameRequestCallback) => number;
    /** One rAF-throttled scroll loop for the page. */
    onScroll: (fn: (y: number) => void) => void;
    inView: (
        els: Iterable<Element>,
        cb: (e: IntersectionObserverEntry, io: IntersectionObserver) => void,
        opts?: { rootMargin?: string; threshold?: number },
    ) => IntersectionObserver;
    afterIntro: Promise<void>;
    flag: (cls: string, on: boolean) => void;
}

const all = (ctx: Ctx, sel: string): HTMLElement[] => Array.from(ctx.root.querySelectorAll<HTMLElement>(sel));
const one = (ctx: Ctx, sel: string): HTMLElement | null => ctx.root.querySelector<HTMLElement>(sel);

// Effects that act on the whole window (not on this section's elements) run once
// per page even when several sections list them.
const windowWide = new Set<string>();

const EFFECTS: Record<HtmlPageEffect, (ctx: Ctx) => void | Promise<void>> = {
    // Logo curtain; lifts once the page has loaded (shown at least 0.9 s, at most 1.8 s).
    preloader(ctx) {
        const el = one(ctx, '.preloader');
        if (!el) return;
        // The section host is its own containing block (see .catalogue-html-section),
        // so a position:fixed curtain would stretch over the whole page and centre
        // its logo far below the fold. Pin it to one screen height at the top.
        el.style.bottom = 'auto';
        el.style.height = '100vh';
        const lift = () => {
            if (ctx.host.classList.contains('pl-done')) return;
            ctx.flag('pl-done', true);
            const t1 = setTimeout(() => window.dispatchEvent(new Event('fx:intro-done')), 350);
            const t2 = setTimeout(() => el.remove(), 900);
            ctx.own(() => {
                clearTimeout(t1);
                clearTimeout(t2);
            });
        };
        const minShow = new Promise<void>((r) => {
            const t = setTimeout(r, 900);
            ctx.own(() => clearTimeout(t));
        });
        const loaded =
            document.readyState === 'complete'
                ? Promise.resolve()
                : new Promise<void>((r) => ctx.listen(window, 'load', () => r(), { once: true }));
        const cap = new Promise<void>((r) => {
            const t = setTimeout(r, 1800);
            ctx.own(() => clearTimeout(t));
        });
        void Promise.race([Promise.all([minShow, loaded]), cap]).then(lift);
    },

    // Hero headline: each word slides up out of a mask, one after another. The
    // white-to-grey heading gradient is repainted per word, because
    // gradient-clipped text vanishes in Chrome while a child is transformed.
    async heroText(ctx) {
        const h = one(ctx, '[data-split]');
        if (!h) return;
        const parts = h.innerHTML.split(/(<br\s*\/?>)/i);
        h.innerHTML = parts
            .map((p) =>
                /^<br/i.test(p)
                    ? p
                    : p
                          .split(/(\s+)/)
                          .map((w) => (/^\s+$/.test(w) || !w ? w : `<span class="w"><span>${w}</span></span>`))
                          .join(''),
            )
            .join('');
        const paint = () => {
            const box = h.getBoundingClientRect();
            h.querySelectorAll<HTMLElement>('.w > span').forEach((s) => {
                const r = s.getBoundingClientRect();
                const t = Math.min(1, Math.max(0, (r.left + r.width / 2 - box.left) / (box.width || 1)));
                const c = Math.round(255 - (255 - 155) * t);
                s.style.color = `rgb(${c},${c},${c})`;
            });
            h.style.background = 'none';
            h.style.color = 'rgb(255, 255, 255)';
        };
        paint();
        ctx.listen(window, 'resize', () => ctx.raf(paint), { passive: true });
        h.querySelectorAll<HTMLElement>('.w > span').forEach((s, i) => {
            s.style.transitionDelay = `${i * 70}ms`;
        });
        await ctx.afterIntro;
        ctx.raf(() => h.classList.add('in'));
    },

    // Floating, turning 3D chevrons (WebGL). three.js loads only when this runs,
    // after the page has loaded, and the scene pauses while off screen.
    async hero3d(ctx) {
        const box = one(ctx, '[data-hero3d]');
        if (!box) return;
        const probe = document.createElement('canvas');
        if (!(probe.getContext('webgl2') || probe.getContext('webgl'))) return;
        let gone = false;
        ctx.own(() => {
            gone = true;
        });
        if (document.readyState !== 'complete') {
            await new Promise<void>((r) => ctx.listen(window, 'load', () => r(), { once: true }));
        }
        await new Promise<void>((r) => {
            const ric = (window as any).requestIdleCallback as undefined | ((cb: () => void, o: { timeout: number }) => void);
            if (ric) ric(() => r(), { timeout: 1200 });
            else setTimeout(r, 200);
        });
        if (gone) return;
        const THREE = await import('three');
        if (gone) return;

        const { mobile, fine } = ctx;
        const renderer = new THREE.WebGLRenderer({ alpha: true, antialias: !mobile, powerPreference: 'low-power' });
        renderer.setPixelRatio(Math.min(window.devicePixelRatio, mobile ? 1.25 : 1.5));
        box.appendChild(renderer.domElement);
        const scene = new THREE.Scene();
        const camera = new THREE.PerspectiveCamera(40, 1, 0.1, 100);
        camera.position.set(0, 0, 14);

        // chevron "^" shape like the logo's arrows
        const s = new THREE.Shape();
        s.moveTo(-1, -0.2);
        s.lineTo(0, 0.8);
        s.lineTo(1, -0.2);
        s.lineTo(1, -0.75);
        s.lineTo(0, 0.25);
        s.lineTo(-1, -0.75);
        s.closePath();
        const geo = new THREE.ExtrudeGeometry(s, {
            depth: 0.35,
            bevelEnabled: true,
            bevelThickness: 0.06,
            bevelSize: 0.05,
            bevelSegments: 2,
        });
        geo.center();
        const mats = [
            new THREE.MeshStandardMaterial({ color: 0xfa8828, roughness: 0.35, metalness: 0.2 }),
            new THREE.MeshStandardMaterial({ color: 0xffb06b, roughness: 0.5, metalness: 0.1 }),
        ];
        scene.add(new THREE.AmbientLight(0xffffff, 0.55));
        const key = new THREE.DirectionalLight(0xffffff, 1.6);
        key.position.set(4, 6, 8);
        scene.add(key);
        const rim = new THREE.PointLight(0xfa8828, 30, 30);
        rim.position.set(-6, -3, 4);
        scene.add(rim);

        const group = new THREE.Group();
        scene.add(group);
        const n = mobile ? 7 : 14;
        const items: { m: InstanceType<typeof THREE.Mesh>; speed: number; phase: number; y0: number }[] = [];
        for (let i = 0; i < n; i++) {
            const m = new THREE.Mesh(geo, mats[i % 2]);
            const sc = mobile ? 0.3 + Math.random() * 0.35 : 0.45 + Math.random() * 0.8;
            m.scale.setScalar(sc);
            // mostly right/back, so the text stays readable
            if (mobile) m.position.set(1 + Math.random() * 2.5, 1 + Math.random() * 3.5, -4 - Math.random() * 5);
            else m.position.set(4.5 + Math.random() * 7, (Math.random() - 0.5) * 9, -Math.random() * 6);
            m.rotation.set(Math.random() * 0.6, Math.random() * Math.PI, Math.random() * 0.4);
            items.push({ m, speed: 0.2 + Math.random() * 0.5, phase: Math.random() * 6.28, y0: m.position.y });
            group.add(m);
        }
        const size = () => {
            const w = box.clientWidth;
            const h = box.clientHeight;
            if (!w || !h) return;
            renderer.setSize(w, h, false);
            camera.aspect = w / h;
            camera.updateProjectionMatrix();
        };
        size();
        ctx.listen(window, 'resize', size, { passive: true });

        let mx = 0;
        let my = 0;
        let sy = 0;
        let visible = true;
        let frame = 0;
        if (fine) {
            ctx.listen(
                window,
                'pointermove',
                (e: PointerEvent) => {
                    mx = e.clientX / window.innerWidth - 0.5;
                    my = e.clientY / window.innerHeight - 0.5;
                },
                { passive: true },
            );
        }
        ctx.onScroll((y) => {
            sy = y;
        });
        const clock = new THREE.Clock();
        const loop = () => {
            if (gone || !visible || document.hidden) {
                frame = 0;
                return;
            }
            frame = requestAnimationFrame(loop);
            const t = clock.getElapsedTime();
            items.forEach(({ m, speed, phase, y0 }) => {
                m.rotation.y += 0.004 * speed * 2;
                m.position.y = y0 + Math.sin(t * speed + phase) * 0.35;
            });
            group.rotation.y += (mx * 0.4 - group.rotation.y) * 0.05;
            group.rotation.x += (my * 0.25 - group.rotation.x) * 0.05;
            group.position.y = sy * 0.004;
            renderer.render(scene, camera);
        };
        const io = new IntersectionObserver(([e]) => {
            visible = !!e?.isIntersecting;
            if (visible && !frame) loop();
        });
        io.observe(box);
        ctx.listen(document, 'visibilitychange', () => {
            if (!document.hidden && visible && !frame) loop();
        });
        ctx.own(() => {
            io.disconnect();
            if (frame) cancelAnimationFrame(frame);
            geo.dispose();
            mats.forEach((m) => m.dispose());
            renderer.dispose();
            renderer.domElement.remove();
        });
        box.style.opacity = '0';
        box.style.transition = 'opacity 1.2s cubic-bezier(.22,1,.36,1)';
        loop();
        ctx.raf(() => {
            box.style.opacity = mobile ? '0.35' : '0.6';
        });
    },

    // Elements with data-speed drift at their own speed while the page scrolls.
    parallax(ctx) {
        const items = all(ctx, '[data-speed]').map((el) => ({
            el,
            k: parseFloat(el.dataset.speed || '') || 0,
            y0: 0,
            vis: false,
        }));
        if (!items.length) return;
        const measure = () =>
            items.forEach((it) => {
                const prev = it.el.style.transform;
                it.el.style.transform = '';
                const r = it.el.getBoundingClientRect();
                const mid = r.top + window.scrollY + r.height / 2;
                it.y0 = Math.max(0, mid - window.innerHeight / 2);
                it.el.style.transform = prev;
            });
        measure();
        ctx.listen(window, 'resize', measure, { passive: true });
        ctx.listen(window, 'load', measure, { once: true });
        const io = new IntersectionObserver(
            (es) =>
                es.forEach((e) => {
                    const it = items.find((i) => i.el === e.target);
                    if (it) it.vis = e.isIntersecting;
                }),
            { rootMargin: '200px 0px' },
        );
        items.forEach((i) => io.observe(i.el));
        ctx.own(() => io.disconnect());
        ctx.onScroll((y) =>
            items.forEach((it) => {
                if (it.vis) it.el.style.transform = `translate3d(0, ${((y - it.y0) * it.k).toFixed(1)}px, 0)`;
            }),
        );
    },

    // Eased mouse-wheel scrolling (laptops only; phones keep native scrolling).
    smoothScroll(ctx) {
        if (!ctx.fine || windowWide.has('smoothScroll')) return;
        windowWide.add('smoothScroll');
        ctx.own(() => windowWide.delete('smoothScroll'));
        const de = document.documentElement;
        let target = window.scrollY;
        let current = window.scrollY;
        let frame = 0;
        const max = () => de.scrollHeight - window.innerHeight;
        const step = () => {
            current += (target - current) * 0.12;
            if (Math.abs(target - current) < 0.5) {
                current = target;
                frame = 0;
            } else frame = requestAnimationFrame(step);
            window.scrollTo(0, current);
        };
        ctx.listen(
            window,
            'wheel',
            (e: WheelEvent) => {
                if (e.ctrlKey || e.defaultPrevented) return;
                // composedPath: inside a shadow root the event target is the host.
                const first = e.composedPath()[0] as Element | undefined;
                if (first?.closest?.('select, textarea, [role="listbox"], [role="dialog"], .navm[open]')) return;
                e.preventDefault();
                if (!frame) {
                    current = window.scrollY;
                    target = window.scrollY;
                }
                const d = e.deltaMode === 1 ? e.deltaY * 32 : e.deltaY;
                target = Math.max(0, Math.min(max(), target + d));
                de.style.scrollBehavior = 'auto';
                if (!frame) frame = requestAnimationFrame(step);
            },
            { passive: false },
        );
        ctx.listen(
            window,
            'scroll',
            () => {
                if (!frame) current = target = window.scrollY;
            },
            { passive: true },
        );
        ctx.listen(document, 'click', () => {
            de.style.scrollBehavior = '';
        }, true);
        ctx.own(() => {
            if (frame) cancelAnimationFrame(frame);
            de.style.scrollBehavior = '';
        });
    },

    // Sections rise 32px and fade in once as they reach the screen.
    scrollReveal(ctx) {
        const els = all(ctx, '[data-reveal]');
        els.forEach((el) => {
            const sibs = Array.from(el.parentElement?.children ?? []).filter((c) => c.hasAttribute('data-reveal'));
            const i = sibs.indexOf(el);
            if (i > 0) el.style.transitionDelay = `${Math.min(i, 5) * 80}ms`;
        });
        ctx.inView(
            els,
            (e, io) => {
                if (e.isIntersecting) {
                    e.target.classList.add('in');
                    io.unobserve(e.target);
                }
            },
            { threshold: 0.1 },
        );
        // anything already on screen at load shows at once
        ctx.raf(() =>
            els.forEach((el) => {
                if (el.getBoundingClientRect().top < window.innerHeight) el.classList.add('in');
            }),
        );
    },

    // The big tagline lights up word by word as it crosses a line 65% down the screen.
    taglineReveal(ctx) {
        const p = one(ctx, '[data-words]');
        if (!p) return;
        const text = (p.textContent || '').trim();
        p.textContent = '';
        text.split(/\s+/).forEach((w, i) => {
            if (i) p.appendChild(document.createTextNode(' '));
            const span = document.createElement('span');
            span.className = 'word';
            span.textContent = w;
            p.appendChild(span);
        });
        const words = Array.from(p.querySelectorAll<HTMLElement>('.word'));
        let tops: number[] = [];
        const measure = () => {
            tops = words.map((w) => w.getBoundingClientRect().top + window.scrollY + w.offsetWidth * 0.01 + w.offsetLeft * 0.04);
        };
        measure();
        ctx.listen(window, 'resize', measure, { passive: true });
        ctx.listen(window, 'load', measure, { once: true });
        ctx.onScroll((y) => {
            const line = y + window.innerHeight * 0.65;
            words.forEach((w, i) => w.classList.toggle('on', (tops[i] ?? 0) < line));
        });
    },

    // Numbers count up from 0 when they come into view (the real value is data-count).
    counters(ctx) {
        const els = all(ctx, '[data-count]');
        els.forEach((el) => {
            el.textContent = (0).toFixed(+(el.dataset.dec || 0));
        });
        const ease = (t: number) => (t === 1 ? 1 : 1 - Math.pow(2, -10 * t));
        ctx.inView(
            els,
            (e, io) => {
                if (!e.isIntersecting) return;
                io.unobserve(e.target);
                const el = e.target as HTMLElement;
                const to = +(el.dataset.count || 0);
                const dec = +(el.dataset.dec || 0);
                const dur = 1400;
                const t0 = performance.now();
                const tick = (now: number) => {
                    const t = Math.min(1, (now - t0) / dur);
                    el.textContent = (to * ease(t)).toFixed(dec);
                    if (t < 1) ctx.raf(tick);
                };
                ctx.raf(tick);
            },
            { threshold: 0.6 },
        );
    },

    // Cards tilt gently in 3D under the mouse (laptops only).
    tilt(ctx) {
        if (!ctx.fine) return;
        all(ctx, '[data-tilt]').forEach((card) => {
            let frame = 0;
            ctx.listen(card, 'pointermove', (e: PointerEvent) => {
                cancelAnimationFrame(frame);
                frame = requestAnimationFrame(() => {
                    const r = card.getBoundingClientRect();
                    const x = (e.clientX - r.left) / r.width - 0.5;
                    const y = (e.clientY - r.top) / r.height - 0.5;
                    card.style.transform = `perspective(800px) rotateX(${(-y * 6).toFixed(2)}deg) rotateY(${(x * 6).toFixed(2)}deg) translateY(-4px)`;
                });
            });
            ctx.listen(card, 'pointerleave', () => {
                cancelAnimationFrame(frame);
                card.style.transform = '';
            });
            ctx.own(() => cancelAnimationFrame(frame));
        });
    },

    // Main buttons lean a few pixels towards the mouse (laptops only).
    magnetic(ctx) {
        if (!ctx.fine) return;
        all(ctx, '[data-magnetic]').forEach((b) => {
            ctx.listen(b, 'pointermove', (e: PointerEvent) => {
                const r = b.getBoundingClientRect();
                const x = e.clientX - (r.left + r.width / 2);
                const y = e.clientY - (r.top + r.height / 2);
                b.style.transform = `translate(${(x * 0.15).toFixed(1)}px, ${(y * 0.25).toFixed(1)}px)`;
            });
            ctx.listen(b, 'pointerleave', () => {
                b.style.transform = '';
            });
        });
    },

    // The scroll itself is CSS; this only pauses it while off screen.
    marquee(ctx) {
        const m = one(ctx, '.marquee');
        const t = m?.querySelector<HTMLElement>('.marquee__track');
        if (!m || !t) return;
        const io = new IntersectionObserver(([e]) => {
            t.style.animationPlayState = e?.isIntersecting ? '' : 'paused';
        });
        io.observe(m);
        ctx.own(() => io.disconnect());
    },

    // A soft glow follows the mouse (laptops only).
    cursor(ctx) {
        if (!ctx.fine) return;
        const g = one(ctx, '.cursor-glow');
        if (!g) return;
        let x = window.innerWidth / 2;
        let y = window.innerHeight / 2;
        let cx = x;
        let cy = y;
        let frame = 0;
        const step = () => {
            cx += (x - cx) * 0.15;
            cy += (y - cy) * 0.15;
            // The host is the containing block for fixed children, so the pointer
            // (viewport coordinates) is converted to the host's own.
            const o = ctx.host.getBoundingClientRect();
            g.style.transform = `translate3d(${(cx - o.left).toFixed(1)}px, ${(cy - o.top).toFixed(1)}px, 0)`;
            frame = Math.abs(x - cx) + Math.abs(y - cy) > 0.5 ? requestAnimationFrame(step) : 0;
        };
        ctx.listen(
            window,
            'pointermove',
            (e: PointerEvent) => {
                x = e.clientX;
                y = e.clientY;
                ctx.flag('cursor-on', true);
                if (!frame) frame = requestAnimationFrame(step);
            },
            { passive: true },
        );
        ctx.listen(document, 'pointerleave', () => ctx.flag('cursor-on', false));
        ctx.own(() => {
            if (frame) cancelAnimationFrame(frame);
        });
    },

    // "How it works": a progress line fills as the steps scroll past.
    stickySteps(ctx) {
        const list = one(ctx, '.steps__list');
        const bar = one(ctx, '.steps__line span');
        if (!list || !bar) return;
        ctx.onScroll(() => {
            const r = list.getBoundingClientRect();
            const p = Math.min(1, Math.max(0, (window.innerHeight * 0.6 - r.top) / (r.height || 1)));
            bar.style.transform = `scaleX(${p.toFixed(3)})`;
        });
    },

    // Top bar: firmer once you scroll, hides while scrolling down, returns on scroll up.
    navMorph(ctx) {
        let last = window.scrollY;
        ctx.onScroll((y) => {
            ctx.flag('scrolled', y > 24);
            const menuOpen = !!one(ctx, '.nav--open, .navm[open]');
            if (!menuOpen) ctx.flag('nav-hide', y > 480 && y > last + 4);
            if (y < last - 4) ctx.flag('nav-hide', false);
            last = y;
        });
        all(ctx, '.nav__links a').forEach((a, i) => {
            a.style.animationDelay = `${Math.min(i * 60, 400)}ms`;
        });
        ctx.listen(ctx.root, 'focusin', (e: Event) => {
            if ((e.target as Element | null)?.closest?.('.nav')) ctx.flag('nav-hide', false);
        });
    },
};

/**
 * Switch the named effects on for the page rendered inside `host`'s shadow root.
 * Returns a function that undoes all of it (listeners, observers, the 3D scene,
 * host classes). Call it before the root is re-rendered or the page unmounts.
 */
export const runHtmlPageEffects = (host: HTMLElement, wanted: HtmlPageEffect[]): Dispose => {
    const root = host.shadowRoot;
    // The visitor is already reading this page (src/lib/site-print.ts): no curtain, no headline sliding in.
    const names = isTakingOverPrint() ? wanted.filter((n) => n !== 'preloader' && n !== 'heroText') : wanted;
    if (!root || !names.length) return () => {};
    const conn = (navigator as any).connection as { saveData?: boolean } | undefined;
    const lowMemory = typeof (navigator as any).deviceMemory === 'number' && (navigator as any).deviceMemory < 2;
    if (
        typeof IntersectionObserver === 'undefined' ||
        window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ||
        conn?.saveData ||
        lowMemory
    ) {
        return () => {};
    }

    const disposers: Dispose[] = [];
    const added = new Set<string>();
    let dead = false;
    const own = (d: Dispose) => {
        if (dead) d();
        else disposers.push(d);
    };
    const flag = (cls: string, on: boolean) => {
        if (dead) return;
        host.classList.toggle(cls, on);
        if (on) added.add(cls);
    };
    const listen: Ctx['listen'] = (target, type, fn, opts) => {
        target.addEventListener(type, fn, opts);
        own(() => target.removeEventListener(type, fn, opts));
    };
    const raf = (fn: FrameRequestCallback) => {
        const id = requestAnimationFrame(fn);
        own(() => cancelAnimationFrame(id));
        return id;
    };

    // One shared, rAF-throttled scroll loop.
    const subs = new Set<(y: number) => void>();
    let ticking = false;
    const run = () => {
        ticking = false;
        const y = window.scrollY;
        subs.forEach((fn) => {
            try {
                fn(y);
            } catch (err) {
                console.warn(err);
            }
        });
    };
    const kick = () => {
        if (!ticking) {
            ticking = true;
            requestAnimationFrame(run);
        }
    };
    listen(window, 'scroll', kick, { passive: true });
    listen(window, 'resize', kick, { passive: true });
    const onScroll: Ctx['onScroll'] = (fn) => {
        subs.add(fn);
        fn(window.scrollY);
        own(() => subs.delete(fn));
    };

    const inView: Ctx['inView'] = (els, cb, opts = {}) => {
        const io = new IntersectionObserver(
            (entries) => entries.forEach((e) => cb(e, io)),
            { rootMargin: opts.rootMargin || '0px 0px -10% 0px', threshold: opts.threshold ?? 0.15 },
        );
        Array.from(els).forEach((el) => io.observe(el));
        own(() => io.disconnect());
        return io;
    };

    // Hero animations wait for the intro curtain when it is on.
    const afterIntro = names.includes('preloader')
        ? new Promise<void>((res) => {
              listen(window, 'fx:intro-done', () => res(), { once: true });
              const t = setTimeout(res, 3500);
              own(() => clearTimeout(t));
          })
        : Promise.resolve();

    const ctx: Ctx = {
        host,
        root,
        fine: window.matchMedia?.('(hover: hover) and (pointer: fine)').matches ?? false,
        mobile: window.matchMedia?.('(max-width: 767px)').matches ?? false,
        own,
        listen,
        raf,
        onScroll,
        inView,
        afterIntro,
        flag,
    };

    // Mark the page first so the CSS-gated starting states apply, then start each effect.
    flag('fx', true);
    names.forEach((n) => flag(`fx-${n}`, true));
    names.forEach((name) => {
        const fail = (err: unknown) => {
            if (dead) return;
            console.warn(`[page-effects] ${name} switched off after an error:`, err);
            flag(`fx-${name}`, false);
        };
        try {
            const r = EFFECTS[name](ctx);
            if (r && typeof (r as Promise<void>).catch === 'function') (r as Promise<void>).catch(fail);
        } catch (err) {
            fail(err);
        }
    });

    return () => {
        dead = true;
        disposers.splice(0).forEach((d) => {
            try {
                d();
            } catch {
                /* ignore */
            }
        });
        added.forEach((c) => host.classList.remove(c));
    };
};
