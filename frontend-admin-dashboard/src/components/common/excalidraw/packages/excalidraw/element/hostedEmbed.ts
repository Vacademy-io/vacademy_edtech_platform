/**
 * Vacademy addition (class board).
 *
 * A "hosted embed" is an `embeddable` element the class board placed itself:
 * it carries `customData.vboard` (an object with a `kind`). The board renders
 * it BELOW the canvases and drives it from its own control strip, so for these
 * elements only the editor must not: activate them on a centre click / double
 * click, show the "click to interact" hint, draw or follow their link, show
 * the link popup, or let the eraser delete them.
 *
 * Nothing outside the class board ever writes `customData.vboard`, so every
 * branch guarded by this predicate is inert for all other scenes (Volt, course
 * PRESENTATION slides, the classroom panel whiteboard).
 */
import type { ExcalidrawElement } from "./types";

export const isHostedEmbed = (
  element: ExcalidrawElement | null | undefined,
): boolean => {
  if (!element || element.type !== "embeddable") {
    return false;
  }
  const marker = element.customData && element.customData.vboard;
  return (
    !!marker && typeof marker === "object" && typeof marker.kind === "string"
  );
};
