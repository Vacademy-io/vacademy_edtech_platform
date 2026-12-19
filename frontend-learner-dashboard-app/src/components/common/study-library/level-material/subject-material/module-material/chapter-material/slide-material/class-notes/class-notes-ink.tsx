import { useEffect, useRef } from "react";
import { renderInk, type FitRect, type InkStroke } from "./ink-renderer";

interface ClassNotesInkProps {
  /** The letterboxed slide rect inside the stage. */
  fit: FitRect;
  /** Strokes for the deck slide on screen. */
  strokes: readonly InkStroke[];
}

/**
 * Read-only ink over the slide. The canvas is laid exactly on the letterboxed
 * slide rect, so the strokes' slide-relative coordinates land on the same spot
 * at any player size, including fullscreen. Never takes pointer events.
 */
export function ClassNotesInk({ fit, strokes }: ClassNotesInkProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    try {
      renderInk(canvas, strokes, fit.w, fit.h, window.devicePixelRatio || 1);
    } catch {
      // Ink is an optional layer: a canvas failure must never break the player.
    }
  }, [fit.w, fit.h, strokes]);

  return (
    <canvas
      ref={canvasRef}
      aria-hidden
      className="pointer-events-none absolute"
      // The slide rect is measured at runtime, so its position and size are
      // genuinely dynamic values (same as the GIF overlays in the player).
      style={{ left: fit.l, top: fit.t, width: fit.w, height: fit.h }}
    />
  );
}
