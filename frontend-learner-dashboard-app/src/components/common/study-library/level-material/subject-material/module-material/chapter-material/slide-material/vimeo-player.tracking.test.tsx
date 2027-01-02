// @vitest-environment jsdom
/**
 * Watch tracking in the Vimeo player.
 *
 * The real player, tracking store and sync hook run against a fake Vimeo embed
 * and a fake server that merges the posted segments the way the backend does
 * (upsert by segment id, then the union of the intervals).
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

import { act } from "react";
import { createRoot, type Root } from "react-dom/client";

const mocks = vi.hoisted(() => {
  type Segment = { start: number; end: number };
  const storage = new Map<string, string>();
  const server = new Map<string, Segment>();
  const api = { delayMs: 0, posts: 0, videoLengths: [] as Array<number | undefined> };

  type Handler = (data: { seconds: number; duration: number }) => void;
  class FakeVimeo {
    static last: FakeVimeo;
    static duration = 200;
    handlers = new Map<string, Handler>();
    seconds = 0;
    constructor() {
      FakeVimeo.last = this;
    }
    ready = () => Promise.resolve();
    getDuration = () => Promise.resolve(FakeVimeo.duration);
    getCurrentTime = () => Promise.resolve(this.seconds);
    setCurrentTime = (s: number) => Promise.resolve(s);
    setVolume = () => Promise.resolve();
    setPlaybackRate = () => Promise.resolve();
    destroy = () => Promise.resolve();
    on = (name: string, handler: Handler) => void this.handlers.set(name, handler);
    emit(name: string, withData = true) {
      const data = { seconds: this.seconds, duration: FakeVimeo.duration };
      this.handlers.get(name)?.((withData ? data : null) as typeof data);
    }
    play = () => {
      this.emit("play");
      return Promise.resolve();
    };
    pause = () => {
      this.emit("pause");
      return Promise.resolve();
    };
  }

  return { storage, server, api, FakeVimeo };
});

vi.mock("@vimeo/player", () => ({ default: mocks.FakeVimeo }));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (k: string) => k }),
}));
vi.mock("@capacitor/preferences", () => ({
  Preferences: {
    get: async ({ key }: { key: string }) => ({ value: mocks.storage.get(key) ?? null }),
    set: async ({ key, value }: { key: string; value: string }) => {
      mocks.storage.set(key, value);
    },
  },
}));
vi.mock("@capacitor/core", () => ({
  Capacitor: { isNativePlatform: () => false, getPlatform: () => "web" },
}));
vi.mock("@capacitor/app", () => ({
  App: { addListener: async () => ({ remove: async () => {} }) },
}));
vi.mock("@tanstack/react-router", () => ({
  useRouter: () => ({
    state: { location: { search: { chapterId: "c", moduleId: "m", subjectId: "s" } } },
  }),
}));
vi.mock("@/hooks/study-library/useResolvedPackageSessionId", () => ({
  useResolvedPackageSessionId: () => async () => "ps",
}));
vi.mock("@/hooks/study-library/useSlidesRefresh", () => ({
  useSlidesRefresh: () => ({ refreshSlides: async () => {} }),
}));
vi.mock("@/lib/offline/events/track-or-queue", () => ({
  trackOrQueue: async () => false,
  isNetworkError: () => false,
}));
vi.mock("@/services/study-library/tracking-api/add-video-activity", () => ({
  useAddVideoActivity: () => ({
    mutateAsync: async ({
      requestPayload,
    }: {
      requestPayload: {
        video_duration_in_millis?: number;
        videos: Array<{ id: string; start_time_in_millis: number; end_time_in_millis: number }>;
      };
    }) => {
      mocks.api.posts += 1;
      mocks.api.videoLengths.push(requestPayload.video_duration_in_millis);
      const videos = requestPayload.videos.map((v) => ({ ...v }));
      if (mocks.api.delayMs) await new Promise((r) => setTimeout(r, mocks.api.delayMs));
      for (const v of videos) {
        mocks.server.set(v.id, { start: v.start_time_in_millis, end: v.end_time_in_millis });
      }
    },
  }),
}));
vi.mock("@/stores/study-library/chapter-sidebar-store", () => ({
  useContentStore: () => ({ activeItem: { id: "slide" } }),
}));
vi.mock("@/stores/mediaRefsStore", () => {
  const state = {
    setCurrentYoutubeTime: () => {},
    setCurrentYoutubeVideoLength: () => {},
    setPauseActiveMedia: () => {},
  };
  const useMediaRefsStore = (sel: (s: typeof state) => unknown) => sel(state);
  useMediaRefsStore.getState = () => state;
  return { useMediaRefsStore };
});
vi.mock("./video-question-overlay", () => ({ default: () => null }));
vi.mock("@phosphor-icons/react", () => {
  const icon = () => null;
  return {
    ArrowsOut: icon, FastForward: icon, Pause: icon, Play: icon,
    Rewind: icon, Gauge: icon, WarningCircle: icon,
  };
});

import { VimeoPlayerComp } from "./vimeo-player";
import { useTrackingStore } from "@/stores/study-library/youtube-video-tracking-store";

let root: Root;
let host: HTMLDivElement;
let mounted = false;

const tick = async (ms: number) => {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
};

const emit = async (name: string) => {
  await act(async () => {
    mocks.FakeVimeo.last.emit(name);
    await vi.advanceTimersByTimeAsync(0);
  });
};

/** Plays for `seconds` of wall time, moving the video position with the clock. */
const watch = async (seconds: number) => {
  for (let i = 0; i < seconds; i++) {
    mocks.FakeVimeo.last.seconds += 1;
    await act(async () => {
      mocks.FakeVimeo.last.emit("timeupdate");
      await vi.advanceTimersByTimeAsync(1000);
    });
  }
};

/** Union of everything the server holds, in seconds. */
const serverWatchedSeconds = () => {
  const sorted = [...mocks.server.values()]
    // Only video positions count as watching; see the clock-time test.
    .filter((s) => s.end <= mocks.FakeVimeo.duration * 1000 + 1000)
    .sort((a, b) => a.start - b.start);
  let total = 0;
  let reach = -1;
  for (const s of sorted) {
    if (s.end <= reach) continue;
    total += s.end - Math.max(s.start, reach);
    reach = s.end;
  }
  return total / 1000;
};

const unmount = async () => {
  if (!mounted) return;
  mounted = false;
  await act(async () => {
    root.unmount();
    await vi.advanceTimersByTimeAsync(2000);
  });
};

beforeEach(async () => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-12-04T05:00:00Z"));
  vi.spyOn(console, "log").mockImplementation(() => {});
  mocks.storage.clear();
  mocks.server.clear();
  mocks.api.delayMs = 0;
  mocks.api.posts = 0;
  mocks.api.videoLengths = [];
  mocks.FakeVimeo.duration = 200;
  mocks.storage.set("StudentDetails", JSON.stringify({ user_id: "u" }));
  useTrackingStore.setState({ trackingData: { data: [] } });
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  mounted = true;
  await act(async () => {
    root.render(<VimeoPlayerComp videoId="1" enableConcentrationScore={false} />);
    await vi.advanceTimersByTimeAsync(0);
  });
  // A real learner opens the slide a few seconds before pressing play.
  await tick(3000);
});

afterEach(async () => {
  await unmount();
  host.remove();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("Vimeo watch tracking", () => {
  it("keeps recording during long continuous playback", async () => {
    await emit("play");
    await watch(190);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(175);
  });

  it("saves the whole video when it ends without a pause", async () => {
    await emit("play");
    await watch(200);
    await emit("ended");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(199);
  });

  it("saves the whole video when Vimeo fires pause and then ended", async () => {
    await emit("play");
    await watch(200);
    await emit("pause");
    await emit("ended");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(199);
  });

  it("saves the last stretch after a pause and resume", async () => {
    await emit("play");
    await watch(90);
    await emit("pause");
    await tick(60_000);
    await emit("play");
    await watch(110);
    await emit("ended");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(199);
  });

  it("saves up to the pause position straight away", async () => {
    await emit("play");
    await watch(45);
    await emit("pause");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(44);
  });

  it("saves what was watched when the learner leaves the slide mid-playback", async () => {
    await emit("play");
    await watch(95);
    await unmount();
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(94);
  });

  it("does not lose the ending while an earlier sync is still in flight", async () => {
    await emit("play");
    await watch(59);
    mocks.api.delayMs = 5000;
    await watch(3);
    mocks.FakeVimeo.duration = 62;
    await emit("ended");
    await tick(20_000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(61);
  });

  // Seen from the real embed: play and pause can arrive with no data.
  it("copes with play and pause events that carry no data", async () => {
    mocks.FakeVimeo.last.seconds = 80;
    await act(async () => {
      mocks.FakeVimeo.last.emit("play", false);
      await vi.advanceTimersByTimeAsync(0);
    });
    await watch(40);
    await act(async () => {
      mocks.FakeVimeo.last.emit("pause", false);
      await vi.advanceTimersByTimeAsync(2000);
    });
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(38);
    expect(serverWatchedSeconds()).toBeLessThanOrEqual(40);
  });

  it("never sends clock times as video positions", async () => {
    await emit("play");
    await watch(130);
    await emit("ended");
    await tick(2000);
    expect(mocks.server.size).toBeGreaterThan(0);
    for (const s of mocks.server.values()) {
      expect(s.end).toBeLessThanOrEqual(200_000);
    }
    expect(serverWatchedSeconds()).toBeLessThanOrEqual(131);
  });

  // The server uses it for slides that were saved without a length.
  it("sends the length of the video with the watch data", async () => {
    await emit("play");
    await watch(30);
    await emit("pause");
    await tick(2000);
    expect(mocks.api.videoLengths.length).toBeGreaterThan(0);
    expect(mocks.api.videoLengths.at(-1)).toBe(200_000);
  });

  it("does not count a part that was skipped over", async () => {
    await emit("play");
    await watch(30);
    mocks.FakeVimeo.last.seconds = 150;
    await emit("timeupdate");
    await watch(30);
    await emit("pause");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(58);
    expect(serverWatchedSeconds()).toBeLessThanOrEqual(62);
  });

  it("counts normal playback at double speed in full", async () => {
    await emit("play");
    for (let i = 0; i < 50; i++) {
      mocks.FakeVimeo.last.seconds += 2;
      await act(async () => {
        mocks.FakeVimeo.last.emit("timeupdate");
        await vi.advanceTimersByTimeAsync(1000);
      });
    }
    await emit("pause");
    await tick(2000);
    expect(serverWatchedSeconds()).toBeGreaterThanOrEqual(99);
  });
});
