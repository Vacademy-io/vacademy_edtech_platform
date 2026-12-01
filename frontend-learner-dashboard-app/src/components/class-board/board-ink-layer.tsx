import { useEffect, useRef, useState } from "react";
import type { InkElement } from "./board-scene";
import { hasText, renderInkSvg, type InkLayer } from "./board-ink";
import type { Rect } from "./board-viewport";

interface BoardInkLayerProps {
  elements: readonly InkElement[];
  files: Record<string, unknown>;
  /** The live zoom (changes every frame of a pinch or a glide). */
  zoom: number;
  /** The zoom once it has settled; the SVG is laid out at this size, so it is sharp at rest. */
  settledZoom: number;
  /** A dark board (the drawing is shown through the dark filter). */
  dark?: boolean;
  onFailed: () => void;
}

/**
 * Everything the teacher drew, as one SVG above the placed items. It ignores
 * the pointer entirely. While the zoom is moving the SVG is stretched (cheap);
 * once it settles the SVG is laid out at its real size, so lines stay crisp.
 */
export function BoardInkLayer({ elements, files, zoom, settledZoom, dark, onFailed }: BoardInkLayerProps) {
  const hostRef = useRef<HTMLDivElement>(null);
  const [rect, setRect] = useState<Rect | null>(null);

  useEffect(() => {
    let cancelled = false;
    const host = hostRef.current;
    setRect(null);
    const show = (layer: InkLayer | null) => {
      if (cancelled || !host || !layer) return;
      layer.svg.setAttribute("class", "block size-full");
      host.replaceChildren(layer.svg);
      setRect(layer.rect);
    };
    // First pass needs nothing from the network, so the drawing is never held
    // up. If there is text, a second pass embeds the teacher's fonts and swaps
    // in when (and only if) it succeeds.
    renderInkSvg(elements, files, { dark })
      .then((layer) => {
        show(layer);
        if (cancelled || !layer || !hasText(elements)) return;
        renderInkSvg(elements, files, { inlineFonts: true, dark }).then(show, () => undefined);
      })
      .catch((error) => {
        if (cancelled) return;
        console.error("[ClassBoard] could not draw the board's ink", error);
        onFailed();
      });
    return () => {
      cancelled = true;
      host?.replaceChildren();
    };
  }, [elements, files, dark, onFailed]);

  // Position and size follow the viewport: runtime values.
  const style = rect
    ? {
        left: rect.x * zoom,
        top: rect.y * zoom,
        width: rect.width * settledZoom,
        height: rect.height * settledZoom,
        transform: zoom === settledZoom ? undefined : `scale(${zoom / settledZoom})`,
        transformOrigin: "0 0",
      }
    : { display: "none" };
  return <div ref={hostRef} data-board-ink aria-hidden className="pointer-events-none absolute" style={style} />;
}
