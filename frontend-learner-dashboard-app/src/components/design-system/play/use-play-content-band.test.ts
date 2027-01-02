import { describe, expect, it } from "vitest";
import { PLAY_BAND_MIN, playContentBand } from "./use-play-content-band";

describe("playContentBand", () => {
  it("names each band by every step it has reached", () => {
    expect(playContentBand(0)).toBe("");
    expect(playContentBand(PLAY_BAND_MIN.md - 1)).toBe("");
    expect(playContentBand(PLAY_BAND_MIN.md)).toBe("md");
    expect(playContentBand(PLAY_BAND_MIN.lg - 1)).toBe("md");
    expect(playContentBand(PLAY_BAND_MIN.lg)).toBe("md lg");
    expect(playContentBand(PLAY_BAND_MIN.xl - 1)).toBe("md lg");
    expect(playContentBand(PLAY_BAND_MIN.xl)).toBe("md lg xl");
    expect(playContentBand(4000)).toBe("md lg xl");
  });

  // The room a page really has with the side menu open, measured on the dashboard.
  it.each([
    [366, ""], // a 390px phone
    [415, ""], // a 768px tablet: the side menu leaves a phone's width
    [467, ""], // an 820px tablet
    [640, "md"], // a 1024px tablet on its side
    [893, "md lg"], // a 1280px laptop
    [1053, "md lg xl"], // a 1440px laptop
  ])("%ipx of room is band %j", (width: number, band: string) => {
    expect(playContentBand(width)).toBe(band);
  });

  it("falls back to the phone arrangement for a width it cannot read", () => {
    expect(playContentBand(Number.NaN)).toBe("");
    expect(playContentBand(-10)).toBe("");
  });
});
