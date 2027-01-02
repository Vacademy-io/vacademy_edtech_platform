import { describe, expect, it } from "vitest";
import { PLAY_LIST_TONES, playListTone, playNavTone, vividNavIcon } from "./tones";

describe("playListTone", () => {
  it("gives neighbours different hues and comes round again", () => {
    const tones = [0, 1, 2, 3, 4, 5].map(playListTone);
    expect(tones.slice(0, 4)).toEqual([...PLAY_LIST_TONES]);
    expect(tones[4]).toBe(tones[0]);
    for (let i = 1; i < tones.length; i += 1) expect(tones[i]).not.toBe(tones[i - 1]);
  });

  it("never hands out coral (live) or sun (a yellow bar on a yellow card)", () => {
    expect(PLAY_LIST_TONES).not.toContain("coral");
    expect(PLAY_LIST_TONES).not.toContain("sun");
  });

  it("copes with an index below zero", () => {
    expect(PLAY_LIST_TONES).toContain(playListTone(-1));
  });
});

describe("playNavTone", () => {
  it("matches the home tiles: courses are sky, tests are grape, home is the brand", () => {
    expect(playNavTone("dashboard", 0)).toBe("brand");
    expect(playNavTone("learning-center", 1)).toBe("sky");
    expect(playNavTone("assessment-center", 2)).toBe("grape");
    expect(playNavTone("assessment-centre", 9)).toBe("grape");
  });

  it("gives any other entry a hue by its place", () => {
    expect(playNavTone("something-new", 0)).toBe(playNavTone(undefined, 0));
    expect(playNavTone(undefined, 0)).not.toBe(playNavTone(undefined, 1));
    expect(playNavTone(undefined, 6)).toBe(playNavTone(undefined, 0));
    // An id that is an Object.prototype key is not a known entry.
    expect(playNavTone("constructor", 0)).toBe(playNavTone(undefined, 0));
  });

  it("reads the hue of an entry the institute added from the page it opens", () => {
    expect(playNavTone("custom-1793192530595", 5, "/learning-centre/attendance")).toBe("mint");
    expect(playNavTone("custom-1793192529646", 2, "/study-library/live-class")).toBe("coral");
    expect(playNavTone("custom-1", 3, "/study-library/courses")).toBe("sky");
    expect(playNavTone("custom-2", 6, "/assessment/reports")).toBe("grape");
    expect(playNavTone("custom-3", 4, "/chat")).toBe("sky");
    // A known id wins over the address; a look-alike address is not a match.
    expect(playNavTone("dashboard", 0, "/assessment/list")).toBe("brand");
    expect(playNavTone("custom-4", 1, "/assessments-archive")).toBe(playNavTone(undefined, 1));
    expect(playNavTone("custom-5", 1, "https://example.com/assessment")).toBe(playNavTone(undefined, 1));
  });
});

describe("vividNavIcon", () => {
  it("draws the open page's icon on the brand fill and the rest in their hue", () => {
    expect(vividNavIcon(true)).toContain("vivid:text-play-brand-fg");
    expect(vividNavIcon(false)).toContain("vivid:text-play-tone-ink");
    expect(vividNavIcon(undefined)).toContain("vivid:bg-play-tone-soft");
  });

  it("only ever adds Play-proper classes", () => {
    for (const cls of `${vividNavIcon(true)} ${vividNavIcon(false)}`.split(/\s+/)) {
      expect(cls.startsWith("vivid:")).toBe(true);
    }
  });
});
