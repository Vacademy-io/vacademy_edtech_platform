import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { Capacitor } from "@capacitor/core";
import { X } from "@phosphor-icons/react";
import { useIOSSafeAreaInsets } from "@/hooks/use-ios-safe-area-insets";
import { safeFileName, saveFile } from "@/lib/download/save-file";
import { bottomSafeAreaInset, topSafeAreaInset } from "@/utils/safe-area";
import { monthInitial, monthName, pictureText, storyCards, type StoryCard } from "./cards";
import { drawPicture } from "./picture";
import { canvasFont, cssFont, themeVariables, useLogoUrl, useStoryFont } from "./theme";
import type { YearReview } from "./year-review";
import "./year-review.css";

const SWIPE_PX = 45;
/** The dots draw themselves in this long, however many there are. */
const DOTS_MS = 900;
const MAX_DOT_STEP_PX = 23;
/** Smaller than this they no longer read as dots, and are left out. */
const MIN_DOT_STEP_PX = 3;
/** The month letters under the dots. */
const MONTHS_ROW_PX = 24;
/** More weeks than this are drawn smaller, so that the text below keeps its place. */
const MANY_WEEKS = 36;

/** In the phone apps the page lies under the phone's own bars; a browser stays clear of them. */
const appSafeAreas = () =>
  (Capacitor.isNativePlatform()
    ? { "--yr-top": topSafeAreaInset(false), "--yr-bottom": bottomSafeAreaInset(false) }
    : {}) as CSSProperties;

const longestWord = (text: string) => Math.max(...text.split(/\s+/).map((word) => word.length));

function lookOf(card: StoryCard): "number" | "words" | "closing" | "plain" {
  if (card.key === "opening" || card.key === "effort" || card.key === "weekday") return "words";
  if (card.key === "closing") return "closing";
  return card.number ? "number" : "plain";
}

function Dots({ months, maxHeight, highlight }: { months: number[]; maxHeight: number; highlight?: number[] }) {
  const { t } = useTranslation("yearReview");
  const space = useRef<HTMLDivElement>(null);
  const [available, setAvailable] = useState(0);
  // The dots take what the text leaves, which changes with the screen, the font and the message.
  useLayoutEffect(() => {
    const box = space.current;
    if (!box) return;
    const measure = () => setAvailable(box.clientHeight - MONTHS_ROW_PX);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(box);
    return () => observer.disconnect();
  }, []);

  const total = months.reduce((sum, days) => sum + days, 0);
  const step = Math.min(MAX_DOT_STEP_PX, Math.min(maxHeight, available) / Math.max(1, ...months));
  const variables = {
    "--z": `${step * 0.8}px`,
    "--gap": `${step * 0.2}px`,
    "--q": `${DOTS_MS / Math.max(1, total)}ms`,
  } as CSSProperties;
  let drawn = 0;
  return (
    <div ref={space} className="yr-dots-space">
      {total > 0 && step >= MIN_DOT_STEP_PX && (
        <div
          className="yr-dots"
          role="img"
          data-lit={Boolean(highlight?.length)}
          aria-label={t("dots.label", {
            months: months.flatMap((days, month) => (days > 0 ? [`${monthName(month)} ${days}`] : [])).join(", "),
          })}
          // Dot size and pace follow the learner's own numbers and the screen.
          style={variables}
        >
          {months.map((days, month) => (
            <div key={month} data-hi={highlight?.includes(month) ?? false}>
              <span>{monthInitial(month)}</span>
              {Array.from({ length: days }, (_, day) => (
                <b key={day} style={{ "--i": drawn++ } as CSSProperties} />
              ))}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

/** The learner's year, one screen at a time, in the institute's own colours and name. */
export function YearStory({ review, onClose }: { review: YearReview; onClose: () => void }) {
  const { t } = useTranslation("yearReview");
  const { story, theme, year } = review;
  const cards = storyCards(review, t);
  const [at, setAt] = useState(0);
  const [saving, setSaving] = useState(false);
  const swipeFrom = useRef<number | null>(null);
  const logoUrl = useLogoUrl(theme);
  useStoryFont(theme);
  useIOSSafeAreaInsets();

  const last = cards.length - 1;
  const index = Math.min(at, last);
  const card = cards[index]!;
  const move = (step: number) => setAt((now) => Math.max(0, Math.min(last, Math.min(now, last) + step)));

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const forward = document.documentElement.dir === "rtl" ? "ArrowLeft" : "ArrowRight";
      const backward = forward === "ArrowRight" ? "ArrowLeft" : "ArrowRight";
      if (event.key === forward) setAt((now) => Math.min(last, now + 1));
      if (event.key === backward) setAt((now) => Math.max(0, now - 1));
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [last, onClose]);

  const endSwipe = (x: number) => {
    const from = swipeFrom.current;
    swipeFrom.current = null;
    if (from === null || Math.abs(x - from) < SWIPE_PX) return;
    const forward = document.documentElement.dir === "rtl" ? x > from : x < from;
    move(forward ? 1 : -1);
  };

  const save = async () => {
    setSaving(true);
    try {
      const picture = await drawPicture(theme, logoUrl, pictureText(review, t), story.months, canvasFont(theme));
      await saveFile(picture, safeFileName(`${story.first_name || theme.name}-${year}.png`));
    } catch {
      toast.error(t("picture.failed"));
    } finally {
      setSaving(false);
    }
  };

  return (
    <main className="yr">
      <div
        className="yr-phone"
        data-alt={index % 2 === 1}
        data-bare={Boolean(theme.logo_bare)}
        // The institute's own colours and font, from its record.
        style={{ ...themeVariables(theme), ...appSafeAreas(), fontFamily: cssFont(theme) }}
        onPointerDown={(event) => (swipeFrom.current = event.clientX)}
        onPointerUp={(event) => endSwipe(event.clientX)}
        onPointerCancel={() => (swipeFrom.current = null)}
      >
        <div className="yr-bar" aria-hidden="true">
          {cards.map((each, i) => (
            <i key={each.key} data-on={i <= index} />
          ))}
        </div>
        <div className="yr-head">
          <div className="yr-mark">
            {index > 0 && logoUrl && <img src={logoUrl} alt={theme.name} />}
            {index > 0 && (theme.show_name || !logoUrl) && <span className="truncate">{theme.name}</span>}
          </div>
          <button type="button" className="yr-close" onClick={onClose} aria-label={t("nav.close")}>
            <X size={22} weight="bold" />
          </button>
        </div>

        <section
          key={card.key}
          className="yr-card"
          data-look={lookOf(card)}
          aria-live="polite"
          aria-label={t("nav.position", { current: index + 1, total: cards.length })}
        >
          {index === 0 &&
            (logoUrl ? (
              <img className="yr-logo" src={logoUrl} alt={theme.name} />
            ) : (
              <span className="yr-school">{theme.name}</span>
            ))}
          {card.weeks && (
            <div className="yr-weeks" data-many={card.weeks > MANY_WEEKS} aria-hidden="true">
              {Array.from({ length: card.weeks }, (_, week) => (
                <b key={week} />
              ))}
            </div>
          )}
          {card.number && (
            <div
              className="yr-number"
              // Fewer digits, bigger number.
              style={{ "--l": Math.max(2.4, card.number.length) } as CSSProperties}
            >
              {card.number}
            </div>
          )}
          <h1
            // A long name makes the whole heading smaller instead of breaking in two.
            style={{ "--w": longestWord(card.title) } as CSSProperties}
          >
            {card.title}
          </h1>
          {card.text && <p>{card.text}</p>}
          {card.rows && (
            <div className="yr-rows">
              {card.rows.map((row) => (
                <div key={row.label}>
                  <span>{row.label}</span>
                  <b>{row.value}</b>
                </div>
              ))}
            </div>
          )}
          {card.signature && <div className="yr-from">{card.signature}</div>}
          {card.key === "closing" && (
            <button type="button" className="yr-save" onClick={() => void save()} disabled={saving}>
              {saving ? t("picture.saving") : t("picture.save")}
            </button>
          )}
          {card.dotsHeight && (
            <Dots months={story.months} maxHeight={card.dotsHeight} highlight={card.highlight} />
          )}
        </section>

        <div className="yr-nav">
          <button type="button" onClick={() => move(-1)} disabled={index === 0}>
            {t("nav.back")}
          </button>
          <button type="button" onClick={() => (index === last ? onClose() : move(1))}>
            {index === last ? t("nav.done") : t("nav.next")}
          </button>
        </div>
      </div>
    </main>
  );
}
