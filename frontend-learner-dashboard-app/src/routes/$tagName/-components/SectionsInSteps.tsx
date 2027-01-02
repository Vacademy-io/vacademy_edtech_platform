import React, { useEffect, useState } from "react";
import { flushSync } from "react-dom";

/** Drawn with the page itself: enough to fill a screen on nearly every site. */
const FIRST_SECTIONS = 3;

/**
 * A page's sections, the first few at once and the rest one by one, each in its own task.
 * Drawn together, a long home page held a slow phone's main thread for about 0.8 s, during
 * which no tap or scroll was answered.
 *
 * Everything is drawn at once when the address names a section (#…), and from the first
 * click on, so a jump within the page always finds its target.
 */
export const SectionsInSteps: React.FC<{ sections: React.ReactNode[] }> = ({ sections }) => {
  const [drawn, setDrawn] = useState(() => (window.location.hash ? Infinity : FIRST_SECTIONS));
  const unfinished = drawn < sections.length;

  useEffect(() => {
    if (!unfinished) return;
    const timer = setTimeout(() => setDrawn((count) => count + 1), 0);
    return () => clearTimeout(timer);
  }, [drawn, unfinished]);

  useEffect(() => {
    if (!unfinished) return;
    const drawAll = () => flushSync(() => setDrawn(Infinity));
    window.addEventListener("click", drawAll, true);
    return () => window.removeEventListener("click", drawAll, true);
  }, [unfinished]);

  return (
    <>
      {/* The elements keep their identity between steps, so React skips the ones already drawn. */}
      {unfinished ? sections.slice(0, drawn) : sections}
      {/* Keeps the footer off the screen until the sections above it are there. */}
      {unfinished && <div className="min-h-screen" aria-hidden="true" />}
    </>
  );
};
