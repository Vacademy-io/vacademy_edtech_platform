/**
 * Vacademy AI class — BBB HTML5 plugin entry.
 *
 * Loaded only for classes set up with the AI teacher (admin_core adds this
 * manifest to the create call), and shown only to people whose join link
 * carries a ticket (`userdata-vacademy_ai_class`). It shows the learner app's
 * page `/ai-class-meet`, where the class itself lives:
 *
 * - a person teaches: she is in a side panel, beside the chat;
 * - she teaches: she has the main stage. A shared screen or a new
 *   presentation goes over her, and she is back when it ends.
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
  type PluginApi,
} from "bigbluebutton-html-plugin-sdk";
import { ClassFrame, type MeetingWord } from "./frame";
import { badge, follow, passFrom, wording, type News, type Pass } from "./plan";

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

/** For whoever runs the class: is their microphone on, do they share their screen. Learners are not asked. */
function Word({ api, onWord }: { api: PluginApi; onWord: (word: MeetingWord) => void }) {
  const self = api.useCustomSubscription?.<SelfResult>(SELF_SUBSCRIPTION)?.data?.user_current?.[0];
  const screens = api.useCustomSubscription?.<ScreenResult>(SCREEN_SUBSCRIPTION)?.data?.screenshare;
  const voice = self?.voice;
  const mic = voice?.joined === true && voice.muted === false && voice.listenOnly !== true;
  const sharing = self?.presenter === true && (screens ?? []).some((s) => s.contentType === "screenshare" && !s.stoppedAt);
  useEffect(() => onWord({ mic, sharing }), [onWord, mic, sharing]);
  return null;
}

const BADGE_AGAIN_MS = 2_000;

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

const rootOver = (frame: ClassFrame) => (element: HTMLElement): ReactDOM.Root => {
  // Runs inside BBB's own React tree: nothing may throw out of here.
  attempt("place", () => {
    element.tabIndex = 0;
    element.onfocus = () => frame.focus();
    frame.settle(element);
  });
  return { render() {}, unmount: () => attempt("leaving", () => frame.leave(element)) } as unknown as ReactDOM.Root;
};

function InMeeting({ api, pass, locale, staff }: { api: PluginApi; pass: Pass; locale: string | undefined; staff: boolean }) {
  const { name, section } = wording(locale);
  const frame = useRef<ClassFrame | null>(null);
  const [news, setNews] = useState<News | null>(null);
  const [visible, setVisible] = useState(false);
  const visibleNow = useRef(false);
  const before = useRef<News | null>(null);
  const begun = useRef(false);
  /** Which menu entry is there. BBB opens a panel only as its entry first appears: opening again = a new entry. */
  const entry = useRef(0);

  const panel = useMemo(() => {
    let content: ((element: HTMLElement) => ReactDOM.Root) | null = null;
    const id = () => `vacademy-ai-class-${entry.current}`;
    const put = (open: boolean) => {
      const at = frame.current;
      if (!at) return;
      // The same function each time: another one would make BBB build the place anew.
      content ??= rootOver(at);
      api.setGenericContentItems([
        pass.mode === "ai"
          ? new GenericContentMainArea({ id: "vacademy-ai-class", contentFunction: content, dataTest: "vacademyAiClassStage" })
          : new GenericContentSidekickArea({
              id: id(), contentFunction: content, name, section, buttonIcon: "user", open, dataTest: "vacademyAiClassPanel",
            }),
      ]);
    };
    return {
      put,
      open: () => {
        if (pass.mode === "ai") {
          attempt("opening", () => api.uiCommands?.presentationArea.open());
          return;
        }
        entry.current += 1;
        put(true);
        attempt("opening the menu", () => api.uiCommands?.sidekickOptionsContainer.open());
      },
      // Else the panel would open by itself each time the side menu is shown again.
      settled: () => pass.mode === "teacher" && put(false),
      mark: (count: string | null) => {
        if (pass.mode === "ai") return;
        const options = api.uiCommands?.sidekickArea?.options;
        if (count) options?.setMenuBadge(id(), count);
        else options?.removeMenuBadge(id());
      },
      clear: () => {
        content = null;
        api.setGenericContentItems([]);
      },
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [api, pass]);

  const placed = useRef(false);
  useEffect(() => {
    const heard = (next: News) => {
      const does = follow(before.current, next, { visible: visibleNow.current, phone: isPhone(), begun: begun.current });
      before.current = next;
      if (next.stage === "in") begun.current = true;
      attempt("showing", () => {
        if (does.place && !placed.current) panel.put(false);
        if (!does.place && placed.current && next.stage === "off") panel.clear();
        if (does.open) panel.open();
      });
      placed.current = does.place || (placed.current && next.stage !== "off");
      setNews(next);
    };
    const saw = (now: boolean) => {
      visibleNow.current = now;
      setVisible(now);
    };
    const mine = new ClassFrame(pass, name, heard, saw);
    frame.current = mine;
    return () => {
      mine.dispose();
      frame.current = null;
      placed.current = false;
      begun.current = false;
      before.current = null;
      attempt("clearing", panel.clear);
    };
    // The name is only the frame's title: a changed language does not start the class anew.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pass, panel]);

  useEffect(() => {
    if (visible) attempt("settling", panel.settled);
  }, [visible, panel]);

  const count = visible || !news ? null : badge(news.waiting);
  const shown = news !== null && news.stage !== "off" && news.stage !== "loading";
  useEffect(() => {
    if (!shown) return undefined;
    const mark = () => attempt("marking", () => panel.mark(count));
    mark();
    // BBB forgets a badge when it draws the menu anew (and drops one that comes before the entry is drawn).
    const again = count ? window.setInterval(mark, BADGE_AGAIN_MS) : undefined;
    return () => window.clearInterval(again);
  }, [shown, count, panel]);

  const onWord = useMemo(() => (word: MeetingWord) => frame.current?.tell(word), []);
  return (
    <>
      {staff && <Word api={api} onWord={onWord} />}
      {shown && !visible && pass.mode === "teacher" && isPhone() && <PhoneButton label={name} count={count} onOpen={panel.open} />}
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
  if (over || !latched.current) return null;
  return <InMeeting api={api} pass={latched.current} locale={locale} staff={user?.data?.role === "MODERATOR"} />;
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
