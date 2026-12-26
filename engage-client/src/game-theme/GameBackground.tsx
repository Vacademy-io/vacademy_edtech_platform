/**
 * Themed animated background. Absolutely positioned (inset 0, z-index -1, pointer-events none)
 * inside the nearest positioned parent; GameThemeRoot is positioned and isolates stacking, so
 * content placed after it paints on top without extra z-index.
 *
 * Motion = CSS transforms / opacity only. 'stage' = full scene, 'phone' = gradient + at most a
 * couple of cheap layers. Reduced motion (prop, theme default, OS setting or a
 * .gt-reduced-motion ancestor) → static scene. No full-screen flashes, ≤ 1 blink per second
 * per element (marquee bulbs reach 1.4 Hz on 'hype').
 *
 * SYNCED FILE (see themes.ts header).
 */
import type { JSX } from 'react';
import { GameGlyph, optionGlyph } from './glyphs';
import { usePrefersReducedMotion } from './GameThemeRoot';
import { resolveGameTheme } from './themes';
import type { GameThemeId } from './themes';

type Variant = 'stage' | 'phone';

// ---- block_party --------------------------------------------------------------------------

/** Soft party lights drifting behind the stage plus slow diagonal stripes; sizes/timing in CSS. */
function BlockParty(props: { variant: Variant }): JSX.Element {
    const count = props.variant === 'phone' ? 3 : 6;
    return (
        <>
            <div className="gt-bp-stripes" />
            <div className="gt-bp-lights">
                {Array.from({ length: count }, (_, i) => (
                    <span key={i} className={`gt-bp-light is-${i % 4}`} />
                ))}
            </div>
        </>
    );
}

// ---- arcade_pop ---------------------------------------------------------------------------

/** Glyph (and colour) index of each drifting shape; positions, sizes and timing are in game-theme.css. */
const AP_SHAPES = [0, 1, 2, 3, 4, 5, 1, 2];

function ArcadePop(props: { variant: Variant }): JSX.Element {
    const shapes = props.variant === 'phone' ? AP_SHAPES.slice(0, 3) : AP_SHAPES;
    return (
        <>
            <div className="gt-ap-dots" />
            <div className="gt-ap-shapes">
                {shapes.map((g, i) => (
                    <span key={i} className={`gt-ap-shape is-${g}`}>
                        <GameGlyph glyph={optionGlyph(g)} />
                    </span>
                ))}
            </div>
        </>
    );
}

// ---- prime_time ---------------------------------------------------------------------------

function Bulbs(props: { side: 'top' | 'bottom' | 'left' | 'right' }): JSX.Element {
    return (
        <div className={`gt-pt-bulbs gt-pt-bulbs-${props.side}`}>
            <span className="gt-pt-bulb" />
            <span className="gt-pt-bulb is-b" />
        </div>
    );
}

function PrimeTime(props: { variant: Variant }): JSX.Element {
    if (props.variant === 'phone') {
        return (
            <>
                <div className="gt-pt-haze" />
                <div className="gt-pt-beam gt-pt-beam-l" />
            </>
        );
    }
    return (
        <>
            <div className="gt-pt-haze" />
            <div className="gt-pt-beam gt-pt-beam-l" />
            <div className="gt-pt-beam gt-pt-beam-r" />
            <Bulbs side="top" />
            <Bulbs side="bottom" />
            <Bulbs side="left" />
            <Bulbs side="right" />
        </>
    );
}

// ---- boundary_night -----------------------------------------------------------------------

function BoundaryNight(props: { variant: Variant }): JSX.Element {
    if (props.variant === 'phone') {
        return (
            <>
                <div className="gt-bn-glow" />
                <div className="gt-bn-turf" />
            </>
        );
    }
    return (
        <>
            <div className="gt-bn-bokeh" />
            <div className="gt-bn-flood gt-bn-flood-1" />
            <div className="gt-bn-flood gt-bn-flood-2" />
            <div className="gt-bn-flood gt-bn-flood-3" />
            <div className="gt-bn-flood gt-bn-flood-4" />
            <div className="gt-bn-turf" />
        </>
    );
}

// ---- utsav_lights -------------------------------------------------------------------------

type Pt = { x: number; y: number };

/** Garland of 4 drooping quadratic segments across a 1200×90 box, 5 bulbs per segment. */
const GARLAND = (() => {
    const segs: [Pt, Pt, Pt][] = [];
    const width = 1200;
    const n = 4;
    for (let i = 0; i < n; i++) {
        const x0 = (width / n) * i;
        const x1 = (width / n) * (i + 1);
        segs.push([
            { x: x0, y: 8 },
            { x: (x0 + x1) / 2, y: 70 },
            { x: x1, y: 8 },
        ]);
    }
    const d = segs
        .map(([p0, c, p1], i) => `${i === 0 ? `M${p0.x} ${p0.y}` : ''}Q${c.x} ${c.y} ${p1.x} ${p1.y}`)
        .join('');
    const bulbs: Pt[] = [];
    for (const [p0, c, p1] of segs) {
        for (const t of [0.1, 0.3, 0.5, 0.7, 0.9]) {
            const u = 1 - t;
            bulbs.push({
                x: Math.round((u * u * p0.x + 2 * u * t * c.x + t * t * p1.x) * 10) / 10,
                y: Math.round((u * u * p0.y + 2 * u * t * c.y + t * t * p1.y) * 10) / 10,
            });
        }
    }
    return { d, bulbs };
})();

function FairyLights(): JSX.Element {
    return (
        <div className="gt-ul-lights">
            <svg viewBox="0 0 1200 90" preserveAspectRatio="xMidYMin slice" aria-hidden="true" focusable="false">
                <path className="gt-ul-string" d={GARLAND.d} />
                {GARLAND.bulbs.map((b, i) => (
                    <g key={i} className={i % 2 === 0 ? 'gt-ul-twinkle-a' : 'gt-ul-twinkle-b'}>
                        <circle className="gt-ul-halo" cx={b.x} cy={b.y + 7} r={12} />
                        <circle className="gt-ul-bulb" cx={b.x} cy={b.y + 7} r={4.5} />
                    </g>
                ))}
            </svg>
        </div>
    );
}

const PETAL = 'M0 -10C6 -16 6 -26 0 -32C-6 -26 -6 -16 0 -10Z';
const PETAL_SMALL = 'M0 -15C4 -19 4 -23 0 -27C-4 -23 -4 -19 0 -15Z';
const LEAF = 'M0 -39L3 -44L0 -49L-3 -44Z';

/** Original rangoli-inspired line art: rings, petals, dots, outer leaves. */
function Rangoli(): JSX.Element {
    const eight = Array.from({ length: 8 }, (_, i) => i * 45);
    const sixteen = Array.from({ length: 16 }, (_, i) => i * 22.5);
    return (
        <svg viewBox="-50 -50 100 100" aria-hidden="true" focusable="false">
            <g fill="none" stroke="currentColor" strokeWidth={1}>
                <circle r={6} />
                <circle r={14} />
                <circle r={28} />
                <circle r={46} />
                {eight.map((a) => (
                    <path key={`p${a}`} d={PETAL} transform={`rotate(${a})`} />
                ))}
                {eight.map((a) => (
                    <path key={`s${a}`} d={PETAL_SMALL} transform={`rotate(${a + 22.5})`} />
                ))}
                {sixteen.map((a) => (
                    <path key={`l${a}`} d={LEAF} transform={`rotate(${a})`} />
                ))}
            </g>
            <g fill="currentColor">
                {sixteen.map((a) => (
                    <circle key={`d${a}`} r={1.6} cy={-36} transform={`rotate(${a + 11.25})`} />
                ))}
            </g>
        </svg>
    );
}

function UtsavLights(props: { variant: Variant }): JSX.Element {
    if (props.variant === 'phone') {
        return (
            <>
                <FairyLights />
                <div className="gt-ul-lanterns">
                    <span className="gt-ul-lantern" />
                    <span className="gt-ul-lantern" />
                </div>
            </>
        );
    }
    return (
        <>
            <div className="gt-ul-rangoli gt-ul-rangoli-a">
                <Rangoli />
            </div>
            <div className="gt-ul-rangoli gt-ul-rangoli-b">
                <Rangoli />
            </div>
            <div className="gt-ul-lanterns">
                {Array.from({ length: 8 }, (_, i) => (
                    <span key={i} className="gt-ul-lantern" />
                ))}
            </div>
            <FairyLights />
        </>
    );
}

// ---- monsoon_calm -------------------------------------------------------------------------

function MonsoonCalm(props: { variant: Variant }): JSX.Element {
    const count = props.variant === 'phone' ? 2 : 3;
    return (
        <div className="gt-mc-ripples">
            {Array.from({ length: count }, (_, i) => (
                <span key={i} className="gt-mc-ripple" />
            ))}
        </div>
    );
}

// ---- root ---------------------------------------------------------------------------------

function Scene(props: { id: GameThemeId; variant: Variant }): JSX.Element | null {
    switch (props.id) {
        case 'block_party':
            return <BlockParty variant={props.variant} />;
        case 'arcade_pop':
            return <ArcadePop variant={props.variant} />;
        case 'prime_time':
            return <PrimeTime variant={props.variant} />;
        case 'boundary_night':
            return <BoundaryNight variant={props.variant} />;
        case 'utsav_lights':
            return <UtsavLights variant={props.variant} />;
        case 'monsoon_calm':
            return <MonsoonCalm variant={props.variant} />;
        default:
            return null;
    }
}

export function GameBackground(props: {
    themeId?: string | null;
    variant: 'stage' | 'phone';
    intensity?: 'calm' | 'normal' | 'hype';
    reducedMotion?: boolean;
}): JSX.Element {
    const { themeId, variant, intensity = 'normal', reducedMotion } = props;
    const theme = resolveGameTheme(themeId);
    const prefersReduced = usePrefersReducedMotion();
    const isStatic = reducedMotion === true || prefersReduced || theme.reducedMotionByDefault;
    const cls = [
        'gt-bg',
        `gt-bg-${theme.id}`,
        variant === 'phone' ? 'is-phone' : 'is-stage',
        isStatic ? 'is-static' : '',
    ]
        .filter(Boolean)
        .join(' ');
    return (
        <div className={cls} data-intensity={intensity} aria-hidden="true">
            <Scene id={theme.id} variant={variant} />
        </div>
    );
}
