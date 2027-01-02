/**
 * The class page's window inside the meeting. Moving an iframe to another
 * place in a page loads it anew, which would throw the person out of the class
 * each time a panel closes. So there is one iframe for the whole meeting, on
 * top of everything, laid exactly over the place BBB gives us; without a place
 * it is hidden and the class goes on.
 */
import { closes, fit, FROM_MEETING, lowers, newsFrom, silence, type News, type Pass, type Where } from "./plan.ts";

/** How the meeting is there for this person: the learner app's `ClassMeeting`. */
export interface MeetingWord {
  mic: boolean;
  sharing: boolean;
  /** The page can be seen. (Its own browser cannot tell it: closed or not, it keeps its size.) */
  visible: boolean;
  /** Its place is the meeting's main part. */
  main: boolean;
  /** The meeting put it over a phone's whole screen, for something that needed them: it goes again when that is done. */
  lent: boolean;
  /** It lies over the meeting's own way to close it: the page has one of its own. */
  closable: boolean;
  /** This learner's hand is up. Null = it is not hers to know, or the meeting did not say: the page has a button for it. */
  hand: boolean | null;
  /** What the meeting's main part is painted with, while the page has that. */
  backdrop: string | null;
}

/** BBB moves its panels without telling anybody: look this often. */
const LOOK_MS = 200;

/** BBB's own limit for a phone (`smallOnly`): a panel has the whole screen there. */
export const PHONE = "(max-width: 40em)";
export const isPhone = (): boolean => window.matchMedia(PHONE).matches;

/** A phone, held either way. One that is held sideways BBB takes for a small laptop, with a panel beside the whiteboard. */
export const HANDHELD = `${PHONE}, (max-height: 30em)`;
export const isHandheld = (): boolean => window.matchMedia(HANDHELD).matches;

/**
 * The part of the meeting's window that the place stands in, one above its layer (over that part, under BBB's own menus
 * and windows), and the colour that is seen behind it. A z-index counts only on an element that is positioned (BBB's
 * whole page has one of 1000 that does nothing, above that of its menus), and of several inside each other the outermost
 * decides; of the colours it is the innermost that can be seen.
 */
function partOf(place: HTMLElement): { part: HTMLElement; layer: number; colour: string | null } {
  let [part, layer] = [place, 0];
  let colour: string | null = null;
  for (let el: HTMLElement | null = place; el; el = el.parentElement) {
    const { zIndex, position, backgroundColor } = getComputedStyle(el);
    const z = Number.parseInt(zIndex, 10);
    if (Number.isFinite(z) && position !== "static") [part, layer] = [el, z];
    if (colour === null && backgroundColor.startsWith("rgb(")) colour = backgroundColor;
  }
  return { part, layer: layer + 1, colour };
}

/** On a phone held sideways she lies over the rest of the meeting too, as BBB's own panels do on one held upright. */
const OVER_ALL = 12;

/** What the frame has to tell. */
export interface Heard {
  news(news: News): void;
  /** Where the page can be seen now; null = nowhere. */
  seen(at: Where | null): void;
  /** They want the panel closed. */
  close(): void;
  /** She has called this learner: their hand goes down. */
  lower(): void;
}

export class ClassFrame {
  private iframe: HTMLIFrameElement | null = null;
  private places: { element: HTMLElement; where: Where }[] = [];
  private at: Where | null = null;
  private word: MeetingWord = {
    mic: false, sharing: false, visible: false, main: false, lent: false, closable: false, hand: null, backdrop: null,
  };
  private tries = 0;
  private quiet: number | undefined;
  private look: number | undefined;
  private heard = false;

  constructor(
    private readonly pass: Pass,
    private readonly title: string,
    private readonly on: Heard
  ) {
    window.addEventListener("message", this.hear);
    window.addEventListener("resize", this.lay);
    // A drag that starts in the meeting (a panel's edge) must not end over the page.
    window.addEventListener("pointerdown", this.stepAside, true);
    window.addEventListener("pointerup", this.stepBack, true);
    window.addEventListener("pointercancel", this.stepBack, true);
    this.load();
  }

  private load(): void {
    this.iframe?.remove();
    const iframe = document.createElement("iframe");
    iframe.title = this.title;
    iframe.src = this.pass.src;
    iframe.allow = "autoplay; microphone; screen-wake-lock";
    iframe.referrerPolicy = "no-referrer";
    iframe.dataset.test = "vacademyAiClass";
    Object.assign(iframe.style, {
      position: "fixed", left: "0", top: "0", width: "360px", height: "640px", border: "0", margin: "0", visibility: "hidden", background: "#ffffff",
      transformOrigin: "0 0",
    });
    document.body.appendChild(iframe);
    this.iframe = iframe;
    this.heard = false;
    window.clearTimeout(this.quiet);
    this.quiet = window.setTimeout(() => {
      if (this.heard) return;
      this.tries += 1;
      this.load();
    }, silence(this.tries));
    this.lay();
  }

  private readonly hear = (event: MessageEvent): void => {
    if (!this.iframe || event.source !== this.iframe.contentWindow || event.origin !== this.pass.origin) return;
    if (closes(event.data)) this.on.close();
    if (lowers(event.data)) this.on.lower();
    const news = newsFrom(event.data);
    if (!news) return;
    this.heard = true;
    this.say();
    this.on.news(news);
  };

  private say(): void {
    this.iframe?.contentWindow?.postMessage({ from: FROM_MEETING, ...this.word }, this.pass.origin);
  }

  /** What the page is told about this person in the meeting. */
  tell(news: Partial<MeetingWord>): void {
    const word = { ...this.word, ...news };
    if ((Object.keys(word) as (keyof MeetingWord)[]).every((key) => word[key] === this.word[key])) return;
    this.word = word;
    if (this.heard) this.say();
  }

  /** BBB made room for the page. */
  readonly settle = (element: HTMLElement, where: Where): void => {
    this.places = [...this.places.filter((p) => p.element !== element), { element, where }];
    window.clearInterval(this.look);
    this.look = window.setInterval(this.lay, LOOK_MS);
    this.lay();
  };

  readonly leave = (element: HTMLElement): void => {
    this.places = this.places.filter((p) => p.element !== element);
    if (this.places.length === 0) window.clearInterval(this.look);
    this.lay();
  };

  private seen(at: Where | null, place: Where | undefined, over: Pick<MeetingWord, "closable" | "backdrop"> = { closable: false, backdrop: null }): void {
    this.tell({ visible: at !== null, main: place === "main", ...over });
    if (at === this.at) return;
    this.at = at;
    this.on.seen(at);
  }

  focus(): void {
    this.iframe?.focus();
  }

  /** How much room the place has that BBB gave the page there, as it stands. Null = none: BBB did not draw it, or folded it away. */
  room(where: Where): { width: number; height: number } | null {
    const { element, where: its } = this.places[this.places.length - 1] ?? {};
    if (!element || its !== where || !element.isConnected) return null;
    const { width, height } = element.getBoundingClientRect();
    return width < 1 || height < 1 ? null : { width, height };
  }

  private readonly lay = (): void => {
    if (!this.iframe) return;
    const { style } = this.iframe;
    const { element: place, where } = this.places[this.places.length - 1] ?? {};
    const box = place?.isConnected ? place.getBoundingClientRect() : null;
    // (No size: BBB folded that part of the meeting away.)
    if (!place || !where || !box || box.width < 1 || box.height < 1) {
      if (style.visibility !== "hidden") style.visibility = "hidden";
      this.seen(null, where);
      return;
    }
    const { part, layer, colour } = partOf(place);
    const at = fit(box, where, {
      width: window.innerWidth, height: window.innerHeight, phone: isPhone(), handheld: isHandheld(), panel: part.getBoundingClientRect(),
    });
    const next = {
      left: `${at.left}px`, top: `${at.top}px`, width: `${at.width / at.scale}px`, height: `${at.height / at.scale}px`,
      transform: at.scale === 1 ? "none" : `scale(${at.scale})`, zIndex: String(at.closable ? OVER_ALL : layer), visibility: "visible",
    };
    for (const [key, value] of Object.entries(next)) {
      const name = key as keyof typeof next;
      if (style[name] !== value) style[name] = value;
    }
    this.seen(where, where, { closable: at.closable, backdrop: where === "main" ? colour : null });
  };

  private readonly stepAside = (): void => {
    if (this.iframe) this.iframe.style.pointerEvents = "none";
  };

  private readonly stepBack = (): void => {
    if (this.iframe) this.iframe.style.pointerEvents = "auto";
  };

  readonly dispose = (): void => {
    window.removeEventListener("message", this.hear);
    window.removeEventListener("resize", this.lay);
    window.removeEventListener("pointerdown", this.stepAside, true);
    window.removeEventListener("pointerup", this.stepBack, true);
    window.removeEventListener("pointercancel", this.stepBack, true);
    window.clearTimeout(this.quiet);
    window.clearInterval(this.look);
    this.iframe?.remove();
    this.iframe = null;
    this.places = [];
  };
}
