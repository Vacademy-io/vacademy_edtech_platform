/**
 * The class page's window inside the meeting. Moving an iframe to another
 * place in a page loads it anew, which would throw the person out of the class
 * each time a panel closes. So there is one iframe for the whole meeting, on
 * top of everything, laid exactly over the place BBB gives us; without a place
 * it is hidden and the class goes on.
 */
import { FROM_MEETING, newsFrom, silence, type News, type Pass, type Where } from "./plan.ts";

/** How the meeting is there for this person: the learner app's `ClassMeeting`. */
export interface MeetingWord {
  mic: boolean;
  sharing: boolean;
  /** The page can be seen. (Its own browser cannot tell it: closed or not, it keeps its size.) */
  visible: boolean;
  /** Its place is the meeting's main part. */
  main: boolean;
}

/** BBB moves its panels without telling anybody: look this often. */
const LOOK_MS = 200;

/** One above the highest layer the place stands in: over its panel, under BBB's own windows. */
function layerOf(place: HTMLElement): number {
  let top = 0;
  for (let el: HTMLElement | null = place; el; el = el.parentElement) {
    const z = Number.parseInt(getComputedStyle(el).zIndex, 10);
    if (Number.isFinite(z) && z > top) top = z;
  }
  return top + 1;
}

export class ClassFrame {
  private iframe: HTMLIFrameElement | null = null;
  private places: { element: HTMLElement; where: Where }[] = [];
  private at: Where | null = null;
  private word: MeetingWord = { mic: false, sharing: false, visible: false, main: false };
  private tries = 0;
  private quiet: number | undefined;
  private look: number | undefined;
  private heard = false;

  constructor(
    private readonly pass: Pass,
    private readonly title: string,
    private readonly onNews: (news: News) => void,
    /** Where the page can be seen now; null = nowhere. */
    private readonly onSeen: (at: Where | null) => void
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
    const news = newsFrom(event.data);
    if (!news) return;
    this.heard = true;
    this.say();
    this.onNews(news);
  };

  private say(): void {
    this.iframe?.contentWindow?.postMessage({ from: FROM_MEETING, ...this.word }, this.pass.origin);
  }

  /** What the page is told about this person in the meeting. */
  tell(news: Partial<MeetingWord>): void {
    const word = { ...this.word, ...news };
    if (word.mic === this.word.mic && word.sharing === this.word.sharing && word.visible === this.word.visible && word.main === this.word.main) return;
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

  private seen(at: Where | null, place: Where | undefined): void {
    this.tell({ visible: at !== null, main: place === "main" });
    if (at === this.at) return;
    this.at = at;
    this.onSeen(at);
  }

  focus(): void {
    this.iframe?.focus();
  }

  private readonly lay = (): void => {
    if (!this.iframe) return;
    const { style } = this.iframe;
    const { element: place, where } = this.places[this.places.length - 1] ?? {};
    const box = place?.isConnected ? place.getBoundingClientRect() : null;
    // (No size: BBB folded that part of the meeting away.)
    if (!place || !box || box.width < 1 || box.height < 1) {
      if (style.visibility !== "hidden") style.visibility = "hidden";
      this.seen(null, where);
      return;
    }
    const next = {
      left: `${box.left}px`, top: `${box.top}px`, width: `${box.width}px`, height: `${box.height}px`,
      zIndex: String(layerOf(place)), visibility: "visible",
    };
    for (const [key, value] of Object.entries(next)) {
      const name = key as keyof typeof next;
      if (style[name] !== value) style[name] = value;
    }
    this.seen(where ?? null, where);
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
