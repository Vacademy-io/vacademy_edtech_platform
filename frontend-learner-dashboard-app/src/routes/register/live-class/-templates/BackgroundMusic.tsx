import { useEffect } from "react";

/**
 * The class's background music on its public page. No button, no icon, nothing on screen.
 *
 * It starts by itself on load. Browsers refuse sound the visitor has not asked for, so when that is blocked it
 * starts on the visitor's first tap, click or key press anywhere on the page (scrolling alone does not count as a
 * gesture for browsers, so it cannot start it). It loops quietly and stops the moment the page is left.
 */
const UNLOCK_EVENTS = ["pointerdown", "touchend", "click", "keydown"] as const;

export default function BackgroundMusic({ src }: { src: string }) {
  useEffect(() => {
    if (!src) return;
    const audio = new Audio(src);
    audio.loop = true;
    audio.volume = 0.5;
    audio.preload = "auto";
    let started = false;

    const detach = () =>
      UNLOCK_EVENTS.forEach((e) => window.removeEventListener(e, tryPlay, true));
    function tryPlay() {
      if (started) return;
      audio
        .play()
        .then(() => {
          started = true;
          detach();
        })
        .catch(() => {
          /* blocked until the visitor interacts: the listeners below try again */
        });
    }

    UNLOCK_EVENTS.forEach((e) => window.addEventListener(e, tryPlay, true));
    tryPlay();
    return () => {
      detach();
      audio.pause();
      audio.removeAttribute("src");
      audio.load();
    };
  }, [src]);

  return null;
}
