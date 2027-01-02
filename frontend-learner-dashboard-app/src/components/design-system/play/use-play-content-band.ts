import { useCallback, useRef } from "react";

/**
 * Play: the width bands of a page's content area.
 *
 * Tailwind's `sm:` / `lg:` follow the window. The side menu, though, can take
 * a third of a tablet, so a 1024px window may leave a page only 640px to draw
 * in, and a row laid out "for desktop" is squeezed into it. This hook measures
 * the room a page really has and writes it to `data-pw` on that element; the
 * `pw-*` variants in tailwind.config.js read it:
 *
 *   data-pw=""           under 600px     `pw-compact:`  the phone arrangement
 *   data-pw="md"         600px and up    `pw-md:`  (`pw-md-only:` is this band alone)
 *   data-pw="md lg"      840px and up    `pw-lg:`  main column beside a side column
 *   data-pw="md lg xl"   1020px and up   `pw-xl:`
 *
 * The attribute is written only while `enabled` (the Play skin), so the
 * variants do nothing on every other skin. A Play layout with no measured
 * ancestor simply stays in its phone arrangement.
 */
export const PLAY_BAND_MIN = { md: 600, lg: 840, xl: 1020 } as const;

export type PlayContentBand = "" | "md" | "md lg" | "md lg xl";

/** The band for a content-box width in CSS pixels. */
export function playContentBand(width: number): PlayContentBand {
  // Written this way round so a width that is not a number lands in the
  // phone arrangement, the one that fits anywhere.
  if (!(width >= PLAY_BAND_MIN.md)) return "";
  if (width < PLAY_BAND_MIN.lg) return "md";
  if (width < PLAY_BAND_MIN.xl) return "md lg";
  return "md lg xl";
}

function contentBoxWidth(el: HTMLElement): number {
  const style = window.getComputedStyle(el);
  return (
    el.clientWidth -
    (parseFloat(style.paddingLeft) || 0) -
    (parseFloat(style.paddingRight) || 0)
  );
}

/**
 * A ref for the element whose room decides the arrangement (the page's own
 * wrapper, inside the side menu and the page padding). It is a callback ref:
 * the band is on the element before the first paint, and nothing re-renders
 * when it changes.
 */
export function usePlayContentBand<T extends HTMLElement = HTMLDivElement>(
  enabled: boolean
): (node: T | null) => void {
  const stop = useRef<(() => void) | null>(null);

  return useCallback(
    (node: T | null) => {
      stop.current?.();
      stop.current = null;
      if (!node || !enabled) return;

      const write = (width: number) => {
        const band = playContentBand(width);
        if (node.getAttribute("data-pw") !== band) node.setAttribute("data-pw", band);
      };
      write(contentBoxWidth(node));

      let disconnect: () => void;
      if (typeof ResizeObserver === "undefined") {
        const onResize = () => write(contentBoxWidth(node));
        window.addEventListener("resize", onResize);
        disconnect = () => window.removeEventListener("resize", onResize);
      } else {
        const observer = new ResizeObserver((entries) => {
          const entry = entries[entries.length - 1];
          write(entry ? entry.contentRect.width : contentBoxWidth(node));
        });
        observer.observe(node);
        disconnect = () => observer.disconnect();
      }

      stop.current = () => {
        disconnect();
        node.removeAttribute("data-pw");
      };
    },
    [enabled]
  );
}
