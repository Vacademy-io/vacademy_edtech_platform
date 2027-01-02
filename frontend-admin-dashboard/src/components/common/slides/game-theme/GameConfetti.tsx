/**
 * Canvas confetti overlay (position absolute, inset 0, pointer-events none).
 * Bursts on mount when fire > 0 and again every time `fire` changes to a value > 0.
 * Theme shapes: two multicolour pops (arcade_pop), gold strips (prime_time), marigold petals
 * (utsav_lights), mixed strips / dots / stars (boundary_night), a soft bloom ring (monsoon_calm),
 * nothing (clarity).
 * ≤ 150 particles, requestAnimationFrame, stops itself, DPR aware (capped at 2), renders
 * nothing under reduced motion.
 *
 * Colours come from the theme CSS (--gt-confetti-0..4), so place it inside GameThemeRoot.
 *
 * SYNCED FILE (see themes.ts header).
 */
import { useEffect, useRef } from 'react';
import type { JSX } from 'react';
import { usePrefersReducedMotion } from './GameThemeRoot';
import { resolveGameTheme } from './themes';
import type { GameThemeId } from './themes';

const MAX_PARTICLES = 150;
const FALLBACK_COLOURS = ['gold', 'orange', 'white', 'khaki', 'goldenrod'];

type Shape = 'strip' | 'petal' | 'dot' | 'star';

interface Particle {
    shape: Shape;
    x: number;
    y: number;
    vx: number;
    vy: number;
    rot: number;
    vr: number;
    tilt: number;
    vt: number;
    w: number;
    h: number;
    colour: string;
    age: number;
    life: number;
    gravity: number;
    drag: number;
    sway: number;
    swayPhase: number;
}

interface Ring {
    x: number;
    y: number;
    r1: number;
    delay: number;
    dur: number;
    age: number;
    colour: string;
}

function rand(min: number, max: number): number {
    return min + Math.random() * (max - min);
}

function pickColour(colours: string[]): string {
    return colours[Math.floor(Math.random() * colours.length)] ?? 'gold';
}

class ConfettiRunner {
    private readonly canvas: HTMLCanvasElement;
    private readonly ctx: CanvasRenderingContext2D | null;
    private particles: Particle[] = [];
    private rings: Ring[] = [];
    private raf = 0;
    private last = 0;
    private width = 0;
    private height = 0;
    private dpr = 1;
    private observer: ResizeObserver | null = null;

    constructor(canvas: HTMLCanvasElement) {
        this.canvas = canvas;
        this.ctx = canvas.getContext('2d');
        if (typeof ResizeObserver !== 'undefined') {
            this.observer = new ResizeObserver(() => this.resize());
            this.observer.observe(canvas);
        }
    }

    private resize(): void {
        const rect = this.canvas.getBoundingClientRect();
        this.dpr = Math.min(typeof window !== 'undefined' ? window.devicePixelRatio || 1 : 1, 2);
        this.width = Math.max(1, rect.width);
        this.height = Math.max(1, rect.height);
        const w = Math.round(this.width * this.dpr);
        const h = Math.round(this.height * this.dpr);
        if (this.canvas.width !== w) this.canvas.width = w;
        if (this.canvas.height !== h) this.canvas.height = h;
    }

    private colours(): string[] {
        const style = getComputedStyle(this.canvas);
        const list: string[] = [];
        for (let i = 0; i < 5; i++) {
            const v = style.getPropertyValue(`--gt-confetti-${i}`).trim();
            if (v) list.push(v);
        }
        return list.length ? list : FALLBACK_COLOURS;
    }

    burst(theme: GameThemeId, durationMs: number): void {
        if (!this.ctx) return;
        this.resize();
        const colours = this.colours();
        const life = Math.max(600, durationMs) / 1000;
        const small = this.width < 640;
        const budget = Math.max(0, Math.min(small ? 90 : MAX_PARTICLES, MAX_PARTICLES - this.particles.length));
        const scale = Math.min(1.6, Math.max(0.55, this.height / 800));
        const W = this.width;
        const H = this.height;

        const add = (p: Omit<Particle, 'age' | 'rot' | 'tilt' | 'swayPhase'>) => {
            if (this.particles.length >= MAX_PARTICLES) return;
            this.particles.push({ ...p, age: 0, rot: rand(0, Math.PI * 2), tilt: rand(0, Math.PI * 2), swayPhase: rand(0, Math.PI * 2) });
        };

        if (theme === 'arcade_pop' || theme === 'block_party') {
            // Two quick pops, left and right of centre: dots, stars and short strips in the tile colours.
            const shapes: Shape[] = ['dot', 'star', 'strip'];
            for (let i = 0; i < budget; i++) {
                const left = i % 2 === 0;
                const angle = rand(0, Math.PI * 2);
                const speed = rand(260, 720) * scale;
                add({
                    shape: shapes[i % 3] ?? 'dot',
                    x: W * (left ? 0.3 : 0.7) + rand(-12, 12),
                    y: H * 0.42 + rand(-12, 12),
                    vx: Math.cos(angle) * speed,
                    vy: Math.sin(angle) * speed - 220 * scale,
                    vr: rand(-6, 6),
                    vt: rand(5, 10),
                    w: rand(7, 11),
                    h: rand(9, 14),
                    colour: pickColour(colours),
                    life: life * rand(0.7, 1),
                    gravity: 820 * scale,
                    drag: 1.5,
                    sway: 0,
                });
            }
        } else if (theme === 'prime_time') {
            // Two gold cannons from the lower corners.
            for (let i = 0; i < budget; i++) {
                const left = i % 2 === 0;
                const angle = (left ? -62 : -118) * (Math.PI / 180) + rand(-0.26, 0.26);
                const speed = rand(720, 1150) * scale;
                add({
                    shape: 'strip',
                    x: left ? rand(-10, W * 0.06) : rand(W * 0.94, W + 10),
                    y: H + 10,
                    vx: Math.cos(angle) * speed,
                    vy: Math.sin(angle) * speed,
                    vr: rand(-6, 6),
                    vt: rand(6, 12),
                    w: rand(6, 9),
                    h: rand(12, 19),
                    colour: pickColour(colours),
                    life: life * rand(0.75, 1),
                    gravity: 900 * scale,
                    drag: 1.6,
                    sway: 0,
                });
            }
        } else if (theme === 'utsav_lights') {
            // Marigold petals drifting down from the top.
            for (let i = 0; i < budget; i++) {
                add({
                    shape: 'petal',
                    x: rand(0, W),
                    y: rand(-H * 0.5, -10),
                    vx: rand(-40, 40),
                    vy: rand(80, 180) * scale,
                    vr: rand(-3, 3),
                    vt: rand(3, 7),
                    w: rand(8, 12),
                    h: rand(4.5, 6.5),
                    colour: pickColour(colours),
                    life: life * rand(0.85, 1.1),
                    gravity: 60 * scale,
                    drag: 0.4,
                    sway: rand(30, 70),
                });
            }
        } else if (theme === 'boundary_night') {
            // A burst from the middle of the pitch: strips, dots and little stars.
            const shapes: Shape[] = ['strip', 'dot', 'star'];
            for (let i = 0; i < budget; i++) {
                const angle = -Math.PI / 2 + rand(-0.9, 0.9);
                const speed = rand(600, 1100) * scale;
                add({
                    shape: shapes[i % 3] ?? 'strip',
                    x: W / 2 + rand(-W * 0.05, W * 0.05),
                    y: H * 0.78,
                    vx: Math.cos(angle) * speed,
                    vy: Math.sin(angle) * speed,
                    vr: rand(-5, 5),
                    vt: rand(5, 10),
                    w: rand(6, 10),
                    h: rand(10, 16),
                    colour: pickColour(colours),
                    life: life * rand(0.7, 1),
                    gravity: 950 * scale,
                    drag: 1.4,
                    sway: 0,
                });
            }
        } else if (theme === 'monsoon_calm') {
            // A soft bloom: three slow concentric rings.
            const r1 = Math.min(W, H) * 0.42;
            for (let i = 0; i < 3; i++) {
                this.rings.push({
                    x: W / 2,
                    y: H / 2,
                    r1,
                    delay: i * 0.28,
                    dur: 1.6,
                    age: 0,
                    colour: colours[i % 2] ?? colours[0] ?? 'teal',
                });
            }
        }
        this.start();
    }

    private start(): void {
        if (this.raf) return;
        this.last = performance.now();
        this.raf = requestAnimationFrame(this.frame);
    }

    private readonly frame = (now: number): void => {
        const ctx = this.ctx;
        if (!ctx) return;
        const dt = Math.min(1 / 30, Math.max(0, (now - this.last) / 1000));
        this.last = now;
        ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
        ctx.clearRect(0, 0, this.width, this.height);

        const alive: Particle[] = [];
        for (const p of this.particles) {
            p.age += dt;
            if (p.age >= p.life || p.y > this.height + 60) continue;
            const damp = Math.exp(-p.drag * dt);
            p.vx *= damp;
            p.vy = p.vy * damp + p.gravity * dt;
            p.x += (p.vx + (p.sway ? Math.sin(p.age * 2.4 + p.swayPhase) * p.sway : 0)) * dt;
            p.y += p.vy * dt;
            p.rot += p.vr * dt;
            p.tilt += p.vt * dt;
            const fadeStart = p.life * 0.72;
            const alpha = p.age < fadeStart ? 1 : Math.max(0, 1 - (p.age - fadeStart) / (p.life - fadeStart));
            this.draw(ctx, p, alpha);
            alive.push(p);
        }
        this.particles = alive;

        const ringsAlive: Ring[] = [];
        for (const r of this.rings) {
            r.age += dt;
            const t = (r.age - r.delay) / r.dur;
            if (t >= 1) continue;
            ringsAlive.push(r);
            if (t <= 0) continue;
            const ease = 1 - Math.pow(1 - t, 3);
            ctx.globalAlpha = 0.35 * (1 - t);
            ctx.strokeStyle = r.colour;
            ctx.lineWidth = 3 - 2 * t;
            ctx.beginPath();
            ctx.arc(r.x, r.y, 8 + (r.r1 - 8) * ease, 0, Math.PI * 2);
            ctx.stroke();
        }
        this.rings = ringsAlive;
        ctx.globalAlpha = 1;

        if (this.particles.length || this.rings.length) {
            this.raf = requestAnimationFrame(this.frame);
        } else {
            this.raf = 0;
            ctx.clearRect(0, 0, this.width, this.height);
        }
    };

    private draw(ctx: CanvasRenderingContext2D, p: Particle, alpha: number): void {
        ctx.save();
        ctx.globalAlpha = alpha;
        ctx.fillStyle = p.colour;
        ctx.translate(p.x, p.y);
        ctx.rotate(p.rot);
        // Fake 3D flip: squash along one axis with the tilt phase.
        const flip = Math.cos(p.tilt);
        if (p.shape === 'strip') {
            ctx.scale(1, Math.max(0.08, Math.abs(flip)));
            ctx.fillRect(-p.w / 2, -p.h / 2, p.w, p.h);
        } else if (p.shape === 'petal') {
            ctx.scale(Math.max(0.2, Math.abs(flip)), 1);
            ctx.beginPath();
            ctx.ellipse(0, 0, p.w / 2, p.h / 2, 0, 0, Math.PI * 2);
            ctx.fill();
            ctx.globalAlpha = alpha * 0.35;
            ctx.fillStyle = 'white';
            ctx.beginPath();
            ctx.ellipse(-p.w * 0.12, -p.h * 0.1, p.w * 0.22, p.h * 0.18, 0, 0, Math.PI * 2);
            ctx.fill();
        } else if (p.shape === 'dot') {
            ctx.beginPath();
            ctx.arc(0, 0, p.w / 2.4, 0, Math.PI * 2);
            ctx.fill();
        } else {
            const R = p.w * 0.75;
            const r = R * 0.45;
            ctx.scale(Math.max(0.3, Math.abs(flip)), 1);
            ctx.beginPath();
            for (let i = 0; i < 10; i++) {
                const a = -Math.PI / 2 + (i * Math.PI) / 5;
                const rad = i % 2 ? r : R;
                if (i === 0) ctx.moveTo(Math.cos(a) * rad, Math.sin(a) * rad);
                else ctx.lineTo(Math.cos(a) * rad, Math.sin(a) * rad);
            }
            ctx.closePath();
            ctx.fill();
        }
        ctx.restore();
    }

    destroy(): void {
        if (this.raf) cancelAnimationFrame(this.raf);
        this.raf = 0;
        this.particles = [];
        this.rings = [];
        this.observer?.disconnect();
        this.observer = null;
        this.ctx?.clearRect(0, 0, this.canvas.width, this.canvas.height);
    }
}

export function GameConfetti(props: {
    themeId?: string | null;
    fire: number;
    durationMs?: number;
    reducedMotion?: boolean;
}): JSX.Element | null {
    const { themeId, fire, durationMs = 2600, reducedMotion } = props;
    const theme = resolveGameTheme(themeId);
    const prefersReduced = usePrefersReducedMotion();
    const disabled = theme.id === 'clarity' || reducedMotion === true || prefersReduced;
    const canvasRef = useRef<HTMLCanvasElement | null>(null);
    const runnerRef = useRef<ConfettiRunner | null>(null);
    const firedRef = useRef<number>(0);

    useEffect(() => {
        return () => {
            runnerRef.current?.destroy();
            runnerRef.current = null;
            firedRef.current = 0;
        };
    }, []);

    useEffect(() => {
        if (disabled || !(fire > 0) || fire === firedRef.current) return;
        const canvas = canvasRef.current;
        if (!canvas || canvas.closest('.gt-reduced-motion')) return;
        firedRef.current = fire;
        if (!runnerRef.current) runnerRef.current = new ConfettiRunner(canvas);
        runnerRef.current.burst(theme.id, durationMs);
    }, [fire, disabled, theme.id, durationMs]);

    if (disabled) return null;
    return <canvas ref={canvasRef} className="gt-confetti" aria-hidden="true" />;
}
