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
