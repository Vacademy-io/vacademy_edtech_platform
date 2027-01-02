import { useEffect, useState } from "react";

/**
 * True once `node` has come within `margin` of the screen, and from then on. For data a
 * section far down a page needs: fetched on arrival it competes with the first screen,
 * fetched a screen or so ahead it is there by the time the visitor is.
 *
 * Without IntersectionObserver it is true at once, so nothing is ever left unfetched.
 */
export const useNearViewport = (node: Element | null, margin = "400px 0px"): boolean => {
  const [near, setNear] = useState(false);

  useEffect(() => {
    if (near || !node) return;
    if (typeof IntersectionObserver === "undefined") {
      setNear(true);
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) setNear(true);
      },
      { rootMargin: margin },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [node, near, margin]);

  return near;
};
