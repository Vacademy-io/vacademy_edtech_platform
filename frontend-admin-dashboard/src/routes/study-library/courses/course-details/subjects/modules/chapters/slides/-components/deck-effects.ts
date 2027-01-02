/**
 * deck-effects — replays PowerPoint animations for the DeckPlayer.
 *
 * The converter (ai_service render_worker pptx_anim.py, manifest v2) cuts every
 * animated element out as a transparent PNG with its rect on the slide. Here we
 * turn each effect's kind/direction into Web Animations keyframes, so a "Wipe
 * from left" wipes, a "Fly in from bottom" flies, a paragraph build reveals one
 * paragraph, and exits play in reverse. Slide transitions are handled the same way.
 */

export type Dir = 'left' | 'right' | 'top' | 'bottom' | string | null;

export interface DeckEffect {
    img: string;
    /** Exit only: the pixels uncovered once the element has gone. */
    under?: string;
    x: number;
    y: number;
    w: number;
    h: number;
    kind: string;
    dir: Dir;
    exit: boolean;
    dur: number;
    delay: number;
}

export interface DeckBuild {
    /** Step 0 only: image to animate FROM (slide before its on-arrival effects). */
    from?: string;
    effects: DeckEffect[];
}

export interface DeckTransition {
    type: 'fade' | 'push' | 'wipe' | 'cover' | string;
    /** Direction the motion travels (push "left" → new slide enters from the right). */
    dir?: Dir;
    dur: number;
}

/** Slide-box size in px; fly distances are measured against it. */
export interface Box {
    w: number;
    h: number;
}

const OPPOSITE: Record<string, string> = {
    left: 'right',
    right: 'left',
    top: 'bottom',
    bottom: 'top',
};

const WIPE_FROM: Record<string, string> = {
    left: 'inset(0 100% 0 0)',
    right: 'inset(0 0 0 100%)',
    top: 'inset(0 0 100% 0)',
    bottom: 'inset(100% 0 0 0)',
};
const SHOWN = 'inset(0 0 0 0)';

/** Entrance keyframes (exits play the same keyframes in reverse). */
function entranceFrames(e: DeckEffect, box: Box, dir: Dir): Keyframe[] {
    switch (e.kind) {
        case 'appear':
            return [{ opacity: 0 }, { opacity: 1 }];
        case 'wipe':
            return [{ clipPath: WIPE_FROM[dir || 'left'] || WIPE_FROM.left }, { clipPath: SHOWN }];
        case 'split':
            return String(dir).includes('Horizontal')
                ? [{ clipPath: 'inset(50% 0 50% 0)' }, { clipPath: SHOWN }]
                : [{ clipPath: 'inset(0 50% 0 50%)' }, { clipPath: SHOWN }];
        case 'circle':
            return [{ clipPath: 'circle(0% at 50% 50%)' }, { clipPath: 'circle(71% at 50% 50%)' }];
        case 'box':
        case 'plus':
            return [{ clipPath: 'inset(50% 50% 50% 50%)' }, { clipPath: SHOWN }];
        case 'diamond':
            return [
                { clipPath: 'polygon(50% 50%, 50% 50%, 50% 50%, 50% 50%)' },
                { clipPath: 'polygon(50% -50%, 150% 50%, 50% 150%, -50% 50%)' },
            ];
        case 'fly': {
            // Start just outside the slide on the given side.
            const from: Record<string, string> = {
                left: `translateX(${-(e.x + e.w) * box.w}px)`,
                right: `translateX(${(1 - e.x) * box.w}px)`,
                top: `translateY(${-(e.y + e.h) * box.h}px)`,
                bottom: `translateY(${(1 - e.y) * box.h}px)`,
            };
            return [
                { transform: from[dir || 'bottom'] || from.bottom },
                { transform: 'translate(0, 0)' },
            ];
        }
        case 'float': {
            const dy = (dir === 'top' ? -0.1 : 0.1) * box.h;
            return [
                { opacity: 0, transform: `translateY(${dy}px)` },
                { opacity: 1, transform: 'translateY(0)' },
            ];
        }
        case 'zoom':
            return [
                { opacity: 0, transform: 'scale(0.3)' },
                { opacity: 1, transform: 'scale(1)' },
            ];
        case 'fade':
        default:
            return [{ opacity: 0 }, { opacity: 1 }];
    }
}

/** Start an effect on its cut-out element. Returns the Animation(s) to track. */
export function playEffect(el: HTMLElement, e: DeckEffect, box: Box, delayOffset = 0): Animation {
    // An exit wipe "from left" eats the element starting at the left edge, which
    // is the reverse of an entrance wipe from the OPPOSITE side.
    const dir = e.exit && e.kind === 'wipe' && e.dir ? OPPOSITE[e.dir] || e.dir : e.dir;
    const frames = entranceFrames(e, box, dir);
    return el.animate(frames, {
        duration: Math.max(1, e.dur || (e.kind === 'appear' ? 1 : 500)),
        delay: e.delay + delayOffset,
        easing: e.kind === 'fly' ? 'cubic-bezier(0.2, 0.7, 0.3, 1)' : 'ease-out',
        fill: 'both',
        direction: e.exit ? 'reverse' : 'normal',
    });
}

/** Exit only: reveal what's underneath the moment the exit starts. */
export function playUnder(el: HTMLElement, e: DeckEffect, delayOffset = 0): Animation {
    return el.animate([{ opacity: 0 }, { opacity: 1 }], {
        duration: 1,
        delay: e.delay + delayOffset,
        fill: 'both',
    });
}

/** Total time a build takes (ms). */
export function buildDuration(b: DeckBuild | undefined): number {
    if (!b?.effects.length) return 0;
    return Math.max(...b.effects.map((e) => e.delay + Math.max(1, e.dur)));
}

/** Slide transition: animate the outgoing and incoming slide layers. */
export function playTransition(
    outgoing: HTMLElement | null,
    incoming: HTMLElement,
    t: DeckTransition
): Animation[] {
    const opts: KeyframeAnimationOptions = {
        duration: Math.max(1, t.dur),
        easing: 'ease-in-out',
        fill: 'both',
    };
    // Motion direction → where the incoming slide starts.
    const enterFrom: Record<string, string> = {
        left: 'translateX(100%)',
        right: 'translateX(-100%)',
        top: 'translateY(100%)',
        bottom: 'translateY(-100%)',
    };
    const exitTo: Record<string, string> = {
        left: 'translateX(-100%)',
        right: 'translateX(100%)',
        top: 'translateY(-100%)',
        bottom: 'translateY(100%)',
    };
    const d = (t.dir as string) || 'left';
    const out: Animation[] = [];
    switch (t.type) {
        case 'push':
            out.push(
                incoming.animate(
                    [{ transform: enterFrom[d] }, { transform: 'translate(0, 0)' }],
                    opts
                )
            );
            if (outgoing) {
                out.push(
                    outgoing.animate(
                        [{ transform: 'translate(0, 0)' }, { transform: exitTo[d] }],
                        opts
                    )
                );
            }
            break;
        case 'cover':
            out.push(
                incoming.animate(
                    [{ transform: enterFrom[d] }, { transform: 'translate(0, 0)' }],
                    opts
                )
            );
            break;
        case 'wipe': {
            // motion "left" → the wipe edge travels leftwards, revealing from the right
            const from = WIPE_FROM[OPPOSITE[d] || 'left'] || WIPE_FROM.left;
            out.push(incoming.animate([{ clipPath: from }, { clipPath: SHOWN }], opts));
            break;
        }
        case 'fade':
        default:
            out.push(incoming.animate([{ opacity: 0 }, { opacity: 1 }], opts));
    }
    return out;
}

export function prefersReducedMotion(): boolean {
    return (
        typeof window !== 'undefined' &&
        !!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
    );
}
