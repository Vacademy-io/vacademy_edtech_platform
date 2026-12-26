// @vitest-environment jsdom
import { describe, expect, it, vi } from "vitest";

vi.mock("@capacitor/core", () => ({ Capacitor: { getPlatform: () => "web" } }));

import {
  YOUTUBE_FRAME_SCRIPT,
  YOUTUBE_PLAY_MSG,
  parseYouTubePlay,
  youtubePlayerSrc,
} from "../html-slide-youtube";

describe("YouTube in HTML slides", () => {
  it("accepts a play request with a real video id", () => {
    expect(parseYouTubePlay({ type: YOUTUBE_PLAY_MSG, id: "M7lc1UVf-VE", start: 42 })).toEqual({
      id: "M7lc1UVf-VE",
      start: 42,
    });
  });

  it("rejects anything that is not a clean video id", () => {
    expect(parseYouTubePlay({ type: YOUTUBE_PLAY_MSG, id: "abc" })).toBeNull();
    expect(parseYouTubePlay({ type: YOUTUBE_PLAY_MSG, id: 'M7lc1UVf-VE"' })).toBeNull();
    expect(parseYouTubePlay({ type: "other", id: "M7lc1UVf-VE" })).toBeNull();
    expect(parseYouTubePlay(null)).toBeNull();
  });

  it("treats a missing or bad start time as the beginning", () => {
    expect(parseYouTubePlay({ type: YOUTUBE_PLAY_MSG, id: "M7lc1UVf-VE", start: -5 })?.start).toBe(0);
    expect(parseYouTubePlay({ type: YOUTUBE_PLAY_MSG, id: "M7lc1UVf-VE" })?.start).toBe(0);
  });

  it("builds an autoplay player URL with the start time", () => {
    const src = youtubePlayerSrc({ id: "M7lc1UVf-VE", start: 30 });
    expect(src.startsWith("https://www.youtube.com/embed/M7lc1UVf-VE?autoplay=1")).toBe(true);
    expect(src).toContain("start=30");
    expect(src).toContain("origin=");
  });

  it("swaps a YouTube frame in the slide for a play card", () => {
    document.body.innerHTML =
      '<div class="video"><iframe src="https://www.youtube.com/embed/M7lc1UVf-VE?start=12" allowfullscreen></iframe></div>' +
      '<iframe id="other" src="https://example.com/page"></iframe>';
    const code = YOUTUBE_FRAME_SCRIPT.replace(/^<script>/, "").replace(/<\/script>$/, "");
    new Function(code)();

    const yt = document.querySelector(".video iframe") as HTMLIFrameElement;
    expect(yt.getAttribute("src")).toBeNull();
    expect(yt.getAttribute("data-vac-yt")).toBe("M7lc1UVf-VE");
    expect(yt.srcdoc).toContain("i.ytimg.com/vi/M7lc1UVf-VE/");
    expect(yt.srcdoc).toContain("start:12");
    expect(document.getElementById("other")?.getAttribute("src")).toBe("https://example.com/page");
  });
});
