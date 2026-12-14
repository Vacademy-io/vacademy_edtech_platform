import { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { PencilSimpleLine, PencilSimpleSlash, Spinner, WarningCircle } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { ClassNotesInk } from "./class-notes/class-notes-ink";
import { coveredInfo, formatTaughtDay, parseTaughtAt } from "./class-notes/class-notes-progress";
import { useClassNotes } from "./class-notes/use-class-notes";

/**
 * A converted deck shown as a document: one page per slide, stacked, each slide
 * fully built (its last build step), with the teacher's class notes drawn on it.
 * Read-only — no download, no animation. Used instead of the player when the
 * institute turns on the pages view; the notes refresh while it is open.
 */

interface PagesManifest {
  slides: string[][];
  aspect?: { w: number; h: number };
}

interface DeckPagesProps {
  /** Deck prefix; `manifest.json` and the images in it are relative to it. */
  baseUrl: string;
  slideId: string;
}

type Load =
  | { state: "loading" }
  | { state: "error" }
  | { state: "ready"; pages: string[]; aspect: number };

export default function DeckPages({ baseUrl, slideId }: DeckPagesProps) {
  const { t, i18n } = useTranslation("libraryCommonA");
  const notes = useClassNotes(slideId);
  const [showNotes, setShowNotes] = useState(true);
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [width, setWidth] = useState(0);
  const listRef = useRef<HTMLDivElement>(null);
  const base = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;

  useEffect(() => {
    let cancelled = false;
    setLoad({ state: "loading" });
    fetch(`${base}manifest.json`)
      .then((r) => {
        if (!r.ok) throw new Error(`manifest ${r.status}`);
        return r.json() as Promise<PagesManifest>;
      })
      .then((m) => {
        if (cancelled) return;
        const pages = (m.slides || [])
          .map((group) => group[group.length - 1])
          .filter((path): path is string => typeof path === "string" && path !== "")
          .map((path) => base + path);
        const aspect = m.aspect?.w && m.aspect?.h ? m.aspect.w / m.aspect.h : 16 / 9;
        setLoad(pages.length ? { state: "ready", pages, aspect } : { state: "error" });
      })
      .catch((e) => {
        if (cancelled) return;
        console.error("[DeckPages] manifest load failed", e);
        setLoad({ state: "error" });
      });
    return () => {
      cancelled = true;
    };
  }, [base]);

  // Every page is as wide as the list; the ink canvas needs that width in pixels.
  useEffect(() => {
    const el = listRef.current;
    if (!el) return;
    const measure = () => setWidth(el.clientWidth);
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, [load.state]);

  if (load.state === "loading") {
    return (
      <div className="flex min-h-reg-500 w-full items-center justify-center rounded-lg border border-neutral-200 bg-neutral-50">
        <Spinner size={28} className="animate-spin text-neutral-400" />
      </div>
    );
  }
  if (load.state === "error") {
    return (
      <div className="flex min-h-reg-500 w-full flex-col items-center justify-center gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-6 text-center">
        <WarningCircle size={28} className="text-neutral-400" />
        <p className="text-body text-neutral-600">{t("deckPlayer.loadFailed")}</p>
      </div>
    );
  }

  const covered = notes ? coveredInfo(notes.maxSlideReached, notes.totalSlides, load.pages.length) : null;
  const taughtAt = notes ? parseTaughtAt(notes.lastTaughtAt) : null;
  const coveredLabel = !covered
    ? null
    : taughtAt
      ? t("deckPlayer.classNotes.coveredWithDate", {
          slide: covered.slideNo,
          total: covered.total,
          date: formatTaughtDay(taughtAt, i18n.language),
        })
      : t("deckPlayer.classNotes.covered", { slide: covered.slideNo, total: covered.total });
  const pageHeight = width > 0 ? width / load.aspect : 0;

  return (
    <div className="flex w-full flex-col gap-3">
      {notes && (
        <div className="sticky top-0 z-10 flex justify-end">
          <div className="flex max-w-full items-center gap-1 rounded-full bg-neutral-900/70 py-0.5 pe-0.5 ps-3 shadow-sm backdrop-blur-sm">
            {coveredLabel && <p className="truncate text-caption text-neutral-50">{coveredLabel}</p>}
            <MyButton
              layoutVariant="icon"
              scale="small"
              buttonType="text"
              className="shrink-0 rounded-full hover:bg-neutral-50/10"
              onClick={() => setShowNotes((on) => !on)}
              aria-pressed={showNotes}
              aria-label={t("deckPlayer.classNotes.toggle")}
              title={showNotes ? t("deckPlayer.classNotes.hide") : t("deckPlayer.classNotes.show")}
            >
              {showNotes ? (
                <PencilSimpleLine size={16} className="text-neutral-50" />
              ) : (
                <PencilSimpleSlash size={16} className="text-neutral-50/60" />
              )}
            </MyButton>
          </div>
        </div>
      )}
      <div
        ref={listRef}
        className="flex w-full flex-col gap-3"
        // Pages are not for saving: no context menu on the slide images.
        onContextMenu={(e) => e.preventDefault()}
      >
        {load.pages.map((src, i) => {
          const strokes = showNotes ? notes?.inkBySlide.get(i) : undefined;
          return (
            <figure
              key={src}
              className="relative w-full select-none overflow-hidden rounded-lg bg-white ring-1 ring-neutral-200"
              // The deck's own aspect ratio, read from its manifest at runtime.
              style={{ aspectRatio: load.aspect }}
            >
              <img
                src={src}
                alt={t("deckPlayer.slideAlt", { number: i + 1 })}
                loading={i < 2 ? "eager" : "lazy"}
                draggable={false}
                className="absolute inset-0 h-full w-full object-contain"
              />
              {strokes && pageHeight > 0 && (
                <ClassNotesInk fit={{ l: 0, t: 0, w: width, h: pageHeight }} strokes={strokes} />
              )}
              <figcaption className="absolute bottom-2 end-2 rounded-full bg-neutral-900/60 px-2 py-0.5 text-caption text-neutral-50">
                {i + 1} / {load.pages.length}
              </figcaption>
            </figure>
          );
        })}
      </div>
    </div>
  );
}
