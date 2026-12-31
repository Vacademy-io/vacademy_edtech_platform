/**
 * Vacademy AI class — BBB HTML5 plugin entry.
 *
 * Loaded only for classes set up with the AI teacher (admin_core adds this
 * manifest to the create call), and shown only to people whose join link
 * carries a ticket (`userdata-vacademy_ai_class`). It shows the learner app's
 * page `/ai-class-meet`, where the class itself lives:
 *
 * - a person teaches: she is in a side panel, beside the chat, and has the
 *   main part while they have called her to explain or ask something (not
 *   while a screen is shared: that would lie over her);
 * - she teaches: she has the main part of the meeting. A shared screen goes
 *   over her, and she is back when it ends. BBB draws no whiteboard under her
 *   there, so whenever a person has the class the page goes to the side.
 *   BBB's own button for raising a hand is the one for her.
 *
 * For learners none of it is called an AI teacher: they have a class like any
 * other, with her name in it and one small sign of what she is.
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
  UserListUiDataNames,
  type GenericContentInterface,
  type PluginApi,
} from "bigbluebutton-html-plugin-sdk";
import { ClassFrame, HANDHELD, isHandheld, isPhone, PHONE, type Heard, type MeetingWord } from "./frame";
import { badge, folds, follow, leftOnTop, NOTHING_YET, passFrom, roomy, taken, theirs, wording, type Pass, type Story, type Where } from "./plan";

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

const HAND_SUBSCRIPTION = `subscription VacademyAiClassHand {
  user_current {
    userId
    raiseHand
  }
}`;

/** BBB's own, for the same button. */
const SET_HAND = `mutation VacademyAiClassSetHand($userId: String!, $raiseHand: Boolean!) {
  userSetRaiseHand(userId: $userId, raiseHand: $raiseHand)
}`;

interface HandResult {
  user_current: { userId: string; raiseHand: boolean }[];
}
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

/** She in the meeting's main part, as BBB knows her. */
const STAGE = "vacademy-ai-class";

/**
 * Beside a person's class, for everyone: does anything else have the meeting's main part now. A shared screen, a camera
 * shared like one, a video or pinned notes would lie over her there, or she over them.
 */
function Shared({ api, pile, onShared }: { api: PluginApi; pile: unknown; onShared: (shared: boolean) => void }) {
  const screens = api.useCustomSubscription?.<ScreenResult>(SCREEN_SUBSCRIPTION)?.data?.screenshare;
  // What BBB itself has there (see `pile`). To somebody who has just come in that may be out of date, so what is shared is
  // asked for as well; and of the two, whichever says so is believed.
  const there = taken(pile, STAGE);
  // (A reconnect brings nothing for a moment: it is as it was.)
  const known = screens !== undefined;
  const shared = there || (screens ?? []).some((s) => !s.stoppedAt);
  useEffect(() => {
    if (known || there) onShared(shared);
  }, [onShared, known, there, shared]);
  return null;
}

interface HandProps {
  api: PluginApi;
  /** Null = it cannot be told, or not be taken down from here: the page has to have a button of its own. */
  onHand: (up: boolean | null) => void;
  /** Where the way to take it down is put. */
  lower: { current: () => void };
}

/** For learners of a class she gives: the hand they raise with BBB's own button. */
function Hand({ api, onHand, lower }: HandProps) {
  const self = api.useCustomSubscription?.<HandResult>(HAND_SUBSCRIPTION)?.data?.user_current?.[0];
  const [set] = api.useCustomMutation?.<{ userId: string; raiseHand: boolean }>(SET_HAND) ?? [null];
  const [userId, up, able] = [self?.userId, self?.raiseHand, set !== null];
  useEffect(() => {
    lower.current = () => {
      if (set && userId) set({ variables: { userId, raiseHand: false } });
    };
  });
  // (A reconnect brings nothing for a moment: their hand is as it was.)
  useEffect(() => {
    if (typeof up === "boolean") onHand(able ? up : null);
  }, [onHand, up, able]);
  return null;
}

const BADGE_AGAIN_MS = 2_000;

const NOBODY = (): ReactDOM.Root => ({ render() {}, unmount() {} }) as unknown as ReactDOM.Root;
const LEFTOVER_MS = 1_000;
const SWEEP_MS = 200;
/** By then BBB has laid its main part out for her. */
const ROOM_MS = 1_500;

/**
 * BBB keeps a pile of what has the main part, and draws no whiteboard while a plugin is on top of it. A plugin that
 * leaves is only dropped when it is marked open: she may have been minimised, and then covered by a shared screen.
 * Looked at only while she is not there.
 */
function Leftover({ pile, onFound }: { pile: unknown; onFound: () => void }) {
  const left = leftOnTop(pile, STAGE);
  useEffect(() => {
    if (!left) return undefined;
    // For a moment it looks like that each time she leaves.
    const timer = window.setTimeout(onFound, LEFTOVER_MS);
    return () => window.clearTimeout(timer);
  }, [left, onFound]);
  return null;
}

/** Stays right when the phone is turned, or a window made smaller. */
function useWindowIs(query: string): boolean {
  const [is, setIs] = useState(() => window.matchMedia(query).matches);
  useEffect(() => {
    const list = window.matchMedia(query);
    const changed = () => setIs(list.matches);
    changed();
    list.addEventListener("change", changed);
    return () => list.removeEventListener("change", changed);
  }, [query]);
  return is;
}

/** On a phone the side menu is closed, or closes with her panel: a way to her that is there all the same. */
function PhoneButton({ label, name, count, onOpen }: { label: string; name: string; count: string | null; onOpen: () => void }) {
  return (
    <button
      type="button"
      aria-label={count ? `${name} (${count})` : name}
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

interface InMeetingProps {
  api: PluginApi;
  pass: Pass;
  locale: string | undefined;
  /** They run the class. */
  staff: boolean;
  /** Their microphone and screen matter. */
  asked: boolean;
}

function InMeeting({ api, pass, locale, staff, asked }: InMeetingProps) {
  const [over, setOver] = useState(false);
  const names = wording(locale, staff, over);
  const { name, short } = names;
  const called = useRef(names);
  called.current = names;
  const [handheld, upright] = [useWindowIs(HANDHELD), useWindowIs(PHONE)];
  const frame = useRef<ClassFrame | null>(null);
  const [waiting, setWaiting] = useState(0);
  const [where, setWhere] = useState<Where | null>(null);
  /** She has had the main part: what BBB may have kept of her there is looked for (see `Leftover`). */
  const [stood, setStood] = useState(pass.mode === "ai");
  /** Somebody shares a screen, or something else has the main part (see `Shared`). Only asked beside a person's class. */
  const shared = useRef(false);
  /**
   * Beside a person's class BBB had no room for her on its main part (see `roomy`): the window's size then. She stays at
   * the side from there on while the window is of that size; with another one it is tried again, at the next call.
   */
  const tight = useRef<{ width: number; height: number } | null>(null);
  const roomCheck = useRef<number | undefined>(undefined);
  /** They have called her, by the page's last word. */
  const onCall = useRef(false);
  /** What the page said last, and what is done with it: done again when a screen comes or goes. */
  const last = useRef<{ news: Parameters<Heard["news"]>[0]; heed: Heard["news"] } | null>(null);
  /** Where the page can be seen now. For a moment that is still the old place, after it was given another one. */
  const [seen, setSeen] = useState<Where | null>(null);
  const seenNow = useRef<Where | null>(null);
  const story = useRef<Story>(NOTHING_YET);
  const lower = useRef<() => void>(() => undefined);
  /**
   * What BBB has on its main part, the lowest first, as it said last. Listened to from the start: to whoever asks later
   * BBB tells what was there as the meeting opened, and only what it says of each change after that is right.
   */
  const pile: unknown = api.useUiData?.(LayoutPresentationAreaUiDataNames.CURRENT_ELEMENT, []);
  /** Which menu entry is there. BBB opens a panel only as its entry first appears: opening again = a new entry. */
  const entry = useRef(0);
  /** The meeting's side menu is open. (Of a closed one BBB says nothing until it has been open.) */
  const menu = api.useUiData?.(UserListUiDataNames.USER_LIST_IS_OPEN, { value: false })?.value === true;
  const menuNow = useRef(menu);
  menuNow.current = menu;
  const openedForIt = useRef(false);
  useEffect(() => {
    if (!menu) openedForIt.current = false;
  }, [menu]);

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
              id: id(), contentFunction: content, name: called.current.name, section: called.current.section, buttonIcon: "user", open,
              dataTest: "vacademyAiClassPanel",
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
        if (!menuNow.current) openedForIt.current = true;
        attempt("opening the menu", () => api.uiCommands?.sidekickOptionsContainer.open());
      },
      /** The side menu goes, and with it whichever panel is open. */
      close: () => api.uiCommands?.sidekickOptionsContainer.close(),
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
  }, [api]);

  useEffect(() => {
    const heed: Heard["news"] = (news) => {
      last.current = { news, heed };
      const before = story.current.where;
      // A window of another size may have room for her: never tried in the middle of a call.
      const { innerWidth: width, innerHeight: height } = window;
      if (!(news.staged && onCall.current) && tight.current && (tight.current.width !== width || tight.current.height !== height)) tight.current = null;
      onCall.current = news.staged;
      const does = follow(story.current, news, {
        mode: pass.mode, visible: before !== null && seenNow.current === before, phone: isHandheld(), shared: shared.current || tight.current !== null,
      });
      story.current = does.story;
      const now = does.story.where;
      if (now !== "main") window.clearTimeout(roomCheck.current);
      else if (pass.mode === "teacher" && before !== "main") {
        // Called: does BBB give her room there? If not she goes on at the side, in view, as under a shared screen.
        window.clearTimeout(roomCheck.current);
        roomCheck.current = window.setTimeout(
          () =>
            attempt("looking for room", () => {
              if (story.current.where !== "main" || roomy(frame.current?.room("main") ?? null, window.innerWidth)) return;
              tight.current = { width: window.innerWidth, height: window.innerHeight };
              if (last.current) last.current.heed(last.current.news);
            }),
          ROOM_MS
        );
      }
      attempt("showing", () => {
        if (before === "main" && now !== "main") attempt("unfolding", panel.unfold);
        if (before === "side" && now !== "side") {
          if (folds({ panelOpen: seenNow.current === "side", openedForIt: openedForIt.current, phone: isPhone() })) attempt("folding the menu", panel.close);
          openedForIt.current = false; // one that stays is theirs from now on
        }
        if (now === null) {
          if (before !== null) panel.clear();
        } else if (does.open) panel.open(now);
        else if (now !== before) panel.put(now, false);
        else if (does.close) {
          panel.close();
          // Its place is there for a moment longer. What comes now opens it again all the same.
          seenNow.current = null;
        }
      });
      frame.current?.tell({ lent: does.story.lent });
      setWhere(now);
      if (now === "main") setStood(true);
      setWaiting(news.waiting);
      if (news.stage !== "loading") setOver(news.stage === "over");
    };
    const seen: Heard["seen"] = (at) => {
      // Closed while it was lent: opened again it is because they want it.
      if (at === null && seenNow.current === "side") {
        story.current = theirs(story.current);
        frame.current?.tell({ lent: story.current.lent });
        // Held upright a phone has the menu under the panel, over all of the class: they want that back, not a menu they never opened.
        if (story.current.where === "side" && openedForIt.current && isPhone()) attempt("folding the menu", panel.close);
      }
      seenNow.current = at;
      setSeen(at);
    };
    const close = () =>
      attempt("closing", () => {
        if (story.current.where !== "side") return;
        story.current = theirs(story.current);
        frame.current?.tell({ lent: story.current.lent });
        panel.close();
        seenNow.current = null;
      });
    // (The title is for whoever has the page read aloud: a changed language does not start the class anew for it.)
    const mine = new ClassFrame(pass, called.current.section, { news: heed, seen, close, lower: () => attempt("lowering the hand", () => lower.current()) });
    frame.current = mine;
    return () => {
      mine.dispose();
      frame.current = null;
      last.current = null;
      window.clearTimeout(roomCheck.current);
      tight.current = null;
      onCall.current = false;
      story.current = NOTHING_YET;
      attempt("clearing", panel.clear);
    };
  }, [pass, panel]);

  // The meeting may tell its language late, or change it; and the class ends.
  useEffect(() => {
    if (story.current.where === "side") attempt("naming", () => panel.put("side", false));
  }, [name, panel]);

  const beside = where === "side";
  const open = beside && seen === "side";
  useEffect(() => {
    // Else the panel would open by itself each time the side menu is shown again.
    if (open) attempt("settling", () => panel.put("side", false));
  }, [open, panel]);

  // Held upright the menu, or the chat out of it, has the whole screen: her entry is in it, and a button over it in the way.
  const button = beside && !open && handheld && !(upright && menu);
  const count = open ? null : badge(waiting);
  useEffect(() => {
    if (!beside) return undefined;
    const mark = () => attempt("marking", () => panel.mark(count));
    mark();
    // BBB forgets a badge when it draws the menu anew (and drops one that comes before the entry is drawn).
    const again = count ? window.setInterval(mark, BADGE_AGAIN_MS) : undefined;
    return () => window.clearInterval(again);
  }, [beside, count, panel]);

  const onShared = useMemo(
    () => (now: boolean) => {
      if (now === shared.current) return;
      shared.current = now;
      // Her place may be another now: the page's last word is looked at again.
      if (last.current) attempt("moving for a shared screen", () => last.current?.heed(last.current.news));
    },
    []
  );
  const onWord = useMemo(() => (word: Partial<MeetingWord>) => frame.current?.tell(word), []);
  const onHand = useMemo(() => (hand: boolean | null) => onWord({ hand }), [onWord]);
  return (
    <>
      {asked && <Word api={api} onWord={onWord} />}
      {!staff && pass.mode === "ai" && <Hand api={api} onHand={onHand} lower={lower} />}
      {pass.mode === "teacher" && <Shared api={api} pile={pile} onShared={onShared} />}
      {stood && where !== "main" && <Leftover pile={pile} onFound={panel.sweep} />}
      {button && <PhoneButton label={short} name={name} count={count} onOpen={() => panel.open("side")} />}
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
  // Who they were when they came in: so does their ticket have it.
  const staff = useRef<boolean | null>(null);
  if (staff.current === null && user?.data?.role) staff.current = user.data.role === "MODERATOR";
  // Also a learner who was made presenter: what is private on the page must not be on a screen that they share.
  const asked = useRef(false);
  if (user?.data?.role === "MODERATOR" || user?.data?.presenter) asked.current = true;
  if (over || !latched.current || staff.current === null) return null;
  return <InMeeting api={api} pass={latched.current} locale={locale} staff={staff.current} asked={asked.current} />;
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
