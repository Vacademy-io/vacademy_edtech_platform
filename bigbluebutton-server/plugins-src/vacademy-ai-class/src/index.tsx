/**
 * Vacademy AI class — BBB HTML5 plugin entry.
 *
 * Loaded only for classes set up with the AI teacher (admin_core adds this
 * manifest to the create call), and shown only to people whose join link
 * carries a ticket (`userdata-vacademy_ai_class`). It shows the learner app's
 * page `/ai-class-meet`, where the class itself lives:
 *
 * - a person teaches: she is in a side panel, beside the chat;
 * - she teaches: she has the main part of the meeting. A shared screen goes
 *   over her, and she is back when it ends. BBB draws no whiteboard under her
 *   there, so whenever a person has the class the page goes to the side.
 *
 * The messages between page and meeting are described in
 * frontend-learner-dashboard-app/src/lib/ai-class/meeting.ts: change both together.
 */
import * as React from "react";
import { useEffect, useMemo, useRef, useState } from "react";
import * as ReactDOM from "react-dom/client";
import {
  BbbPluginSdk,
  GenericContentMainArea,
  GenericContentSidekickArea,
  IntlLocaleUiDataNames,
  LayoutPresentationAreaUiDataNames,
  type GenericContentInterface,
  type PluginApi,
} from "bigbluebutton-html-plugin-sdk";
import { ClassFrame, type MeetingWord } from "./frame";
import { badge, follow, NOTHING_YET, passFrom, wording, type News, type Pass, type Story, type Where } from "./plan";

/**
 * Nothing here may reach BBB: an uncaught error is caught by the client's
 * global handler, which can offer a reload mid-class. A failure only takes the
 * AI teacher away.
 */
class Contained extends React.Component<{ children: React.ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  componentDidCatch(error: unknown) {
    console.warn("[ai-class] disabled after an error", error);
  }
  render() {
    return this.state.failed ? null : this.props.children;
  }
}

const attempt = (what: string, run: () => void): void => {
  try {
    run();
  } catch (error) {
    console.warn(`[ai-class] ${what} failed`, error);
  }
};

// This person's own join parameters (filtered by session on the server).
const METADATA_SUBSCRIPTION = `subscription VacademyAiClassMetadata {
  user_metadata {
    parameter
    value
  }
}`;

const SELF_SUBSCRIPTION = `subscription VacademyAiClassSelf {
  user_current {
    presenter
    voice {
      joined
      muted
      listenOnly
    }
  }
}`;

const SCREEN_SUBSCRIPTION = `subscription VacademyAiClassScreen {
  screenshare {
    contentType
    stoppedAt
  }
}`;

interface SelfResult {
  user_current: { presenter: boolean; voice: { joined: boolean; muted: boolean; listenOnly: boolean } | null }[];
}
interface ScreenResult {
  screenshare: { contentType: string; stoppedAt: string | null }[];
}

type OwnWord = Pick<MeetingWord, "mic" | "sharing">;

/** For whoever runs the class or presents: is their microphone on, do they share their screen. Nobody else is asked. */
function Word({ api, onWord }: { api: PluginApi; onWord: (word: OwnWord) => void }) {
  const self = api.useCustomSubscription?.<SelfResult>(SELF_SUBSCRIPTION)?.data?.user_current?.[0];
  const screens = api.useCustomSubscription?.<ScreenResult>(SCREEN_SUBSCRIPTION)?.data?.screenshare;
  // A reconnect brings nothing for a moment: it does not mean that their screen is no longer seen by everyone.
  const known = self !== undefined && screens !== undefined;
  const voice = self?.voice;
  const mic = voice?.joined === true && voice.muted === false && voice.listenOnly !== true;
  const sharing = self?.presenter === true && (screens ?? []).some((s) => s.contentType === "screenshare" && !s.stoppedAt);
  useEffect(() => {
    if (known) onWord({ mic, sharing });
  }, [onWord, known, mic, sharing]);
  return null;
}

const BADGE_AGAIN_MS = 2_000;

/** She in the meeting's main part, as BBB knows her. */
const STAGE = "vacademy-ai-class";
const NOBODY = (): ReactDOM.Root => ({ render() {}, unmount() {} }) as unknown as ReactDOM.Root;
const LEFTOVER_MS = 1_000;
const SWEEP_MS = 200;

/**
 * BBB keeps a pile of what has the main part, and draws no whiteboard while a plugin is on top of it. A plugin that
 * leaves is only dropped when it is marked open: she may have been minimised, and then covered by a shared screen.
 * Looked at only while she is not there.
 */
function Leftover({ api, onFound }: { api: PluginApi; onFound: () => void }) {
  const pile = api.useUiData?.(LayoutPresentationAreaUiDataNames.CURRENT_ELEMENT, []);
  const left = Array.isArray(pile) && pile[pile.length - 1]?.genericContentId === STAGE;
  useEffect(() => {
    if (!left) return undefined;
    // For a moment it looks like that each time she leaves.
    const timer = window.setTimeout(onFound, LEFTOVER_MS);
    return () => window.clearTimeout(timer);
  }, [left, onFound]);
  return null;
}

/** BBB's own limit for a phone (`smallOnly`). */
const isPhone = (): boolean => window.matchMedia("(max-width: 40em)").matches;

/** On a phone the side menu is closed: a way to her that is always there. */
function PhoneButton({ label, count, onOpen }: { label: string; count: string | null; onOpen: () => void }) {
  return (
    <button
      type="button"
      aria-label={count ? `${label} (${count})` : label}
      onClick={onOpen}
      style={{
        position: "fixed", right: 12, bottom: 84, zIndex: 20, minWidth: 48, height: 48, padding: "0 14px", borderRadius: 24, border: 0,
        background: "#ffffff", color: "#1f2937", font: "600 14px/1 system-ui, sans-serif", boxShadow: "0 4px 16px rgba(17,24,39,0.35)",
        display: "flex", alignItems: "center", gap: 8,
      }}
    >
      {label}
      {count && (
        <span style={{ background: "#b91c1c", color: "#ffffff", borderRadius: 10, padding: "4px 7px", font: "600 12px/1 system-ui, sans-serif" }}>
          {count}
        </span>
      )}
    </button>
  );
}

const rootOver = (frame: ClassFrame, where: Where) => (element: HTMLElement): ReactDOM.Root => {
  // Runs inside BBB's own React tree: nothing may throw out of here.
  attempt("place", () => {
    element.tabIndex = 0;
    element.onfocus = () => frame.focus();
    frame.settle(element, where);
  });
  return { render() {}, unmount: () => attempt("leaving", () => frame.leave(element)) } as unknown as ReactDOM.Root;
};

function InMeeting({ api, pass, locale, asked }: { api: PluginApi; pass: Pass; locale: string | undefined; /** Their microphone and screen matter. */ asked: boolean }) {
  const { name, section } = wording(locale);
  const frame = useRef<ClassFrame | null>(null);
  const [waiting, setWaiting] = useState(0);
  const [where, setWhere] = useState<Where | null>(null);
  /** Where the page can be seen now. For a moment that is still the old place, after it was given another one. */
  const [seen, setSeen] = useState<Where | null>(null);
  const seenNow = useRef<Where | null>(null);
  const story = useRef<Story>(NOTHING_YET);
  /** Which menu entry is there. BBB opens a panel only as its entry first appears: opening again = a new entry. */
  const entry = useRef(0);

  const panel = useMemo(() => {
    let contents: Partial<Record<Where, (element: HTMLElement) => ReactDOM.Root>> = {};
    let items: GenericContentInterface[] = [];
    const show = (next: GenericContentInterface[]) => {
      items = next;
      api.setGenericContentItems(next);
    };
    const id = () => `vacademy-ai-class-${entry.current}`;
    const put = (place: Where, open: boolean) => {
      const at = frame.current;
      if (!at) return;
      // The same function each time: another one would make BBB build the place anew.
      const content = (contents[place] ??= rootOver(at, place));
      show([
        place === "main"
          ? new GenericContentMainArea({ id: STAGE, contentFunction: content, dataTest: "vacademyAiClassStage" })
          : new GenericContentSidekickArea({
              id: id(), contentFunction: content, name, section, buttonIcon: "user", open, dataTest: "vacademyAiClassPanel",
            }),
      ]);
    };
    /** Marks what is on top of the main part open, also when it was minimised before (see `Leftover`). */
    const unfold = () => {
      const area = api.uiCommands?.presentationArea;
      area?.close();
      area?.open();
    };
    return {
      put,
      unfold,
      /** What is left of her there: marked open, put there once more, and taken away with that. */
      sweep: () =>
        attempt("clearing the main part", () => {
          const now = items;
          unfold();
          api.setGenericContentItems([...now, new GenericContentMainArea({ id: STAGE, contentFunction: NOBODY, dataTest: "vacademyAiClassStage" })]);
          window.setTimeout(() => attempt("clearing the main part", () => void (items === now && api.setGenericContentItems(now))), SWEEP_MS);
        }),
      open: (place: Where) => {
        if (place === "main") {
          put(place, true);
          attempt("opening", () => api.uiCommands?.presentationArea.open());
          return;
        }
        entry.current += 1;
        put(place, true);
        attempt("opening the menu", () => api.uiCommands?.sidekickOptionsContainer.open());
      },
      mark: (count: string | null) => {
        const options = api.uiCommands?.sidekickArea?.options;
        if (count) options?.setMenuBadge(id(), count);
        else options?.removeMenuBadge(id());
      },
      clear: () => {
        contents = {};
        show([]);
      },
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [api]);

  useEffect(() => {
    const heard = (news: News) => {
      const before = story.current.where;
      const does = follow(story.current, news, { mode: pass.mode, visible: before !== null && seenNow.current === before, phone: isPhone() });
      story.current = does.story;
      const now = does.story.where;
      attempt("showing", () => {
        if (before === "main" && now !== "main") attempt("unfolding", panel.unfold);
        if (now === null) {
          if (before !== null) panel.clear();
        } else if (does.open) panel.open(now);
        else if (now !== before) panel.put(now, false);
      });
      setWhere(now);
      setWaiting(news.waiting);
    };
    const saw = (at: Where | null) => {
      seenNow.current = at;
      setSeen(at);
    };
    const mine = new ClassFrame(pass, name, heard, saw);
    frame.current = mine;
    return () => {
      mine.dispose();
      frame.current = null;
      story.current = NOTHING_YET;
      attempt("clearing", panel.clear);
    };
    // The name is only the frame's title: a changed language does not start the class anew.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pass, panel]);

  const beside = where === "side";
  const open = beside && seen === "side";
  useEffect(() => {
    // Else the panel would open by itself each time the side menu is shown again.
    if (open) attempt("settling", () => panel.put("side", false));
  }, [open, panel]);

  const count = open ? null : badge(waiting);
  useEffect(() => {
    if (!beside) return undefined;
    const mark = () => attempt("marking", () => panel.mark(count));
    mark();
    // BBB forgets a badge when it draws the menu anew (and drops one that comes before the entry is drawn).
    const again = count ? window.setInterval(mark, BADGE_AGAIN_MS) : undefined;
    return () => window.clearInterval(again);
  }, [beside, count, panel]);

  const onWord = useMemo(() => (word: OwnWord) => frame.current?.tell(word), []);
  return (
    <>
      {asked && <Word api={api} onWord={onWord} />}
      {pass.mode === "ai" && where !== "main" && <Leftover api={api} onFound={panel.sweep} />}
      {beside && !open && isPhone() && <PhoneButton label={name} count={count} onOpen={() => panel.open("side")} />}
    </>
  );
}

function AiClassPlugin({ uuid, pluginName }: { uuid: string; pluginName: string }) {
  BbbPluginSdk.initialize(uuid);
  const api: PluginApi = BbbPluginSdk.getPluginApi(uuid, pluginName);
  const user = api.useCurrentUser?.();
  const metadata = api.useCustomSubscription?.<{ user_metadata: unknown }>(METADATA_SUBSCRIPTION);
  const over = api.useShouldUnmountPlugin?.() ?? false;
  const locale = api.useUiData?.(IntlLocaleUiDataNames.CURRENT_LOCALE, { locale: "en", fallbackLocale: "en" })?.locale;

  // Latched: a reconnect that briefly brings no data must not throw the person out of the class.
  const latched = useRef<Pass | null>(null);
  if (!latched.current) latched.current = passFrom(metadata?.data?.user_metadata);
  // Also a learner who was made presenter: what is private on the page must not be on a screen that they share.
  const asked = useRef(false);
  if (user?.data?.role === "MODERATOR" || user?.data?.presenter) asked.current = true;
  if (over || !latched.current) return null;
  return <InMeeting api={api} pass={latched.current} locale={locale} asked={asked.current} />;
}

const uuid = document.currentScript?.getAttribute("uuid");
const pluginName = document.currentScript?.getAttribute("pluginName") || "VacademyAiClass";
// Only ever run as a BBB plugin: without BBB's uuid there is no plugin API to talk to.
if (uuid) {
  attempt("mounting", () => {
    let mount = document.getElementById(uuid);
    if (!mount) {
      mount = document.createElement("div");
      mount.id = uuid;
      document.body.appendChild(mount);
    }
    ReactDOM.createRoot(mount).render(
      <Contained>
        <AiClassPlugin uuid={uuid} pluginName={pluginName} />
      </Contained>
    );
  });
}
