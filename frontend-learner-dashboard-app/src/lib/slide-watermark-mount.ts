import type { WatermarkStyle } from "@/lib/slide-watermark";

const MOVE_EVERY_MS = 7000;
const CHECK_EVERY_MS = 1000;

/** What the learner is looking at: a real full-screen element, a player's own full-page mode, or the slide. */
function surfaceFor(area: HTMLElement): HTMLElement {
  const full = (document.fullscreenElement ??
    (document as Document & { webkitFullscreenElement?: Element }).webkitFullscreenElement) as HTMLElement | null;
  // A bare <video> or <iframe> cannot hold the mark.
  if (full && !(full instanceof HTMLVideoElement) && !(full instanceof HTMLIFrameElement)) return full;
  for (const el of area.querySelectorAll<HTMLElement>("[class~='fixed'][class~='inset-0']")) {
    if (el.querySelector("video, iframe, img")) return el;
  }
  return area;
}

function mark(text: string): HTMLSpanElement {
  const span = document.createElement("span");
  span.textContent = text;
  // White with a dark edge, so it reads on a dark video and on a white page.
  span.style.cssText =
    "position:absolute;white-space:nowrap;font:600 14px/1.2 system-ui,sans-serif;color:rgba(255,255,255,.55);" +
    "text-shadow:0 0 2px rgba(0,0,0,.65),0 0 1px rgba(0,0,0,.65);user-select:none;";
  return span;
}

/**
 * Draws `text` over whatever the learner is viewing in `areaRef`, full screen included. Built by hand
 * rather than rendered, so it can follow the full-screen element and is put back if someone deletes it
 * in the browser's tools. Deterrence, not a lock. Never takes clicks; hidden from screen readers.
 */
export function mountWatermark(getArea: () => HTMLElement | null, text: string, style: WatermarkStyle): () => void {
  const build = () => {
    const el = document.createElement("div");
    el.setAttribute("aria-hidden", "true");
    el.dataset.slideWatermark = style;
    el.style.cssText = "position:absolute;inset:0;overflow:hidden;pointer-events:none;z-index:45;";
    if (style === "tiled") {
      for (let row = 0; row < 5; row++) {
        for (let col = 0; col < 3; col++) {
          const span = mark(text);
          span.style.top = `${8 + row * 20}%`;
          span.style.left = `${(row % 2 ? 14 : 0) + col * 36}%`;
          span.style.transform = "rotate(-24deg)";
          span.style.opacity = "0.28";
          el.appendChild(span);
        }
      }
    } else {
      el.appendChild(mark(text));
    }
    return el;
  };

  let host = build();
  const move = () => {
    if (style !== "moving") return;
    const span = host.firstElementChild as HTMLElement | null;
    if (!span) return;
    // Kept off the bottom, where the player's controls are.
    span.style.top = `${6 + Math.random() * 68}%`;
    const room = Math.max(0, host.clientWidth - span.offsetWidth - 16);
    span.style.left = `${8 + Math.random() * room}px`;
  };
  const place = () => {
    // Asked each time: the slide area can be re-created while the lesson stays open.
    const area = getArea();
    if (!area) return;
    const surface = surfaceFor(area);
    const intact = host.isConnected && host.textContent?.includes(text);
    if (intact && host.parentElement === surface) return;
    if (!intact) {
      host.remove();
      host = build();
    }
    if (getComputedStyle(surface).position === "static") surface.style.position = "relative";
    surface.appendChild(host);
    move();
  };

  place();
  const check = window.setInterval(place, CHECK_EVERY_MS);
  const mover = window.setInterval(move, MOVE_EVERY_MS);
  document.addEventListener("fullscreenchange", place);
  document.addEventListener("webkitfullscreenchange", place);
  return () => {
    window.clearInterval(check);
    window.clearInterval(mover);
    document.removeEventListener("fullscreenchange", place);
    document.removeEventListener("webkitfullscreenchange", place);
    host.remove();
  };
}
