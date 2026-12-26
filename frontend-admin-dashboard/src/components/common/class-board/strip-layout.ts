/**
 * Where an embed's control strip sits: centred under the embed's bottom edge,
 * pulled back inside the canvas when the embed is small or partly off screen,
 * and hidden only when the embed is entirely out of view. Pure — see the tests.
 */

export interface ViewRect {
    left: number;
    top: number;
    width: number;
    height: number;
}

export interface EmbedBox {
    x: number;
    y: number;
    width: number;
    height: number;
    angle?: number;
}

export interface CanvasView {
    scrollX: number;
    scrollY: number;
    zoom: number;
}

export interface StripInsets {
    top: number;
    right: number;
    bottom: number;
    left: number;
}

export interface StripPlacement {
    x: number;
    y: number;
    visible: boolean;
    /** The strip could not sit under the embed and was pulled inside the canvas. */
    clamped: boolean;
}

/** The embed's box on screen (canvas pixels), as the axis-aligned box around it when rotated. */
export function embedViewRect(embed: EmbedBox, view: CanvasView): ViewRect {
    const zoom = view.zoom > 0 && isFinite(view.zoom) ? view.zoom : 1;
    const width = embed.width * zoom;
    const height = embed.height * zoom;
    const left = (embed.x + view.scrollX) * zoom;
    const top = (embed.y + view.scrollY) * zoom;
    const angle = embed.angle || 0;
    if (!angle) return { left, top, width, height };
    const cos = Math.abs(Math.cos(angle));
    const sin = Math.abs(Math.sin(angle));
    const boxWidth = width * cos + height * sin;
    const boxHeight = width * sin + height * cos;
    return {
        left: left + (width - boxWidth) / 2,
        top: top + (height - boxHeight) / 2,
        width: boxWidth,
        height: boxHeight,
    };
}

function clamp(value: number, min: number, max: number): number {
    if (max < min) return min;
    return Math.min(max, Math.max(min, value));
}

export function placeStrip(input: {
    embed: ViewRect;
    strip: { width: number; height: number };
    viewport: { width: number; height: number };
    insets: StripInsets;
    gap: number;
}): StripPlacement {
    const { embed, strip, viewport, insets, gap } = input;
    const onScreen =
        embed.left < viewport.width &&
        embed.left + embed.width > 0 &&
        embed.top < viewport.height &&
        embed.top + embed.height > 0;
    const wantedX = embed.left + embed.width / 2 - strip.width / 2;
    const wantedY = embed.top + embed.height + gap;
    const x = clamp(wantedX, insets.left, viewport.width - insets.right - strip.width);
    const y = clamp(wantedY, insets.top, viewport.height - insets.bottom - strip.height);
    return {
        x: Math.round(x),
        y: Math.round(y),
        visible: onScreen,
        clamped: Math.abs(x - wantedX) > 0.5 || Math.abs(y - wantedY) > 0.5,
    };
}

/* ── Several strips side by side ───────────────────────────────────────── */

export interface StripSize {
    width: number;
    height: number;
}

export interface StripToArrange {
    id: string;
    /** The embed's box on screen. */
    embed: ViewRect;
    /** The strip with all its buttons. */
    full: StripSize;
    /** The strip as a title chip (no buttons). */
    compact: StripSize;
    /** The item the teacher is working with: always shown in full. */
    focused: boolean;
}

export interface ArrangedStrip extends StripPlacement {
    /** Shown as a title chip: its full strip would lie over another strip. */
    compact: boolean;
}

function overlaps(a: ViewRect, b: ViewRect, spacing: number): boolean {
    return (
        a.left < b.left + b.width + spacing &&
        a.left + a.width + spacing > b.left &&
        a.top < b.top + b.height + spacing &&
        a.top + a.height + spacing > b.top
    );
}

/**
 * Places every strip so that no strip's buttons are ever under another strip.
 *
 * A strip is shown in full only where that does not touch a strip already
 * placed; otherwise it shrinks to a title chip (a tap on it focuses the item,
 * which then gets its full strip). The focused item is placed first, so it is
 * always full; the others keep the order they were given. A chip that would
 * still sit on another strip is moved just below it when there is room.
 */
export function arrangeStrips(input: {
    strips: readonly StripToArrange[];
    viewport: { width: number; height: number };
    insets: StripInsets;
    gap: number;
    /** Room kept between two strips. */
    spacing?: number;
}): Record<string, ArrangedStrip> {
    const { viewport, insets, gap } = input;
    const spacing = input.spacing ?? 4;
    const result: Record<string, ArrangedStrip> = {};
    const taken: ViewRect[] = [];
    const ordered = input.strips
        .filter((strip) => strip.focused)
        .concat(input.strips.filter((strip) => !strip.focused));
    const rectOf = (placed: StripPlacement, size: StripSize): ViewRect => ({
        left: placed.x,
        top: placed.y,
        width: size.width,
        height: size.height,
    });
    ordered.forEach((strip) => {
        if (result[strip.id]) return;
        const full = placeStrip({ embed: strip.embed, strip: strip.full, viewport, insets, gap });
        if (!full.visible) {
            result[strip.id] = { ...full, compact: false };
            return;
        }
        const fullRect = rectOf(full, strip.full);
        if (strip.focused || !taken.some((other) => overlaps(fullRect, other, spacing))) {
            result[strip.id] = { ...full, compact: false };
            taken.push(fullRect);
            return;
        }
        const chip = placeStrip({
            embed: strip.embed,
            strip: strip.compact,
            viewport,
            insets,
            gap,
        });
        let rect = rectOf(chip, strip.compact);
        const lowest = viewport.height - insets.bottom - strip.compact.height;
        for (let tries = 0; tries < taken.length; tries += 1) {
            const current = rect;
            const blocker = taken.find((other) => overlaps(current, other, spacing));
            if (!blocker) break;
            const below = blocker.top + blocker.height + spacing;
            // No room below: it stays where it was (under the strip it touches).
            if (below > lowest) break;
            rect = { ...rect, top: below };
        }
        result[strip.id] = {
            x: chip.x,
            y: Math.round(rect.top),
            visible: true,
            clamped: chip.clamped || rect.top !== chip.y,
            compact: true,
        };
        taken.push(rect);
    });
    return result;
}
