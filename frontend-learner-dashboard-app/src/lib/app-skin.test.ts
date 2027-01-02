// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from "vitest";
import {
  applyAppSkinClass,
  isAppSkinSuspended,
  isDefaultLook,
  SKIN_HELD_CLASS,
  suspendAppSkin,
  uiSkinClasses,
} from "./app-skin";

const root = () => document.documentElement;

beforeEach(() => {
  root().className = "light";
});

describe("app skin suspension", () => {
  it("applies one skin class at a time", () => {
    applyAppSkinClass("ui-play");
    applyAppSkinClass("ui-fun");
    expect(root().className).toBe("light ui-fun");
    applyAppSkinClass(null);
    expect(root().className).toBe("light");
  });

  it("Coaching stands on Corporate's class, and leaves nothing behind", () => {
    for (const cls of uiSkinClasses("coaching")) root().classList.add(cls);
    expect(root().className).toBe("light ui-corporate ui-coaching");
    applyAppSkinClass("ui-play");
    expect(root().className).toBe("light ui-play");
  });

  it("takes the skin off and puts it back exactly", () => {
    applyAppSkinClass("ui-cleaner-play");
    const release = suspendAppSkin();
    expect(isAppSkinSuspended()).toBe(true);
    expect(root().classList.contains("ui-cleaner-play")).toBe(false);
    expect(root().classList.contains("light")).toBe(true);
    release();
    expect(isAppSkinSuspended()).toBe(false);
    expect(root().classList.contains("ui-cleaner-play")).toBe(true);
  });

  it("a skin set while suspended waits for the release", () => {
    applyAppSkinClass("ui-play");
    const release = suspendAppSkin();
    applyAppSkinClass("ui-corporate");
    expect(root().classList.contains("ui-corporate")).toBe(false);
    expect(root().classList.contains("ui-play")).toBe(false);
    release();
    expect(root().classList.contains("ui-corporate")).toBe(true);
    expect(root().classList.contains("ui-play")).toBe(false);
  });

  it("nested holds release on the last one; a second release is ignored", () => {
    applyAppSkinClass("ui-vibrant");
    const first = suspendAppSkin();
    const second = suspendAppSkin();
    first();
    first();
    expect(root().classList.contains("ui-vibrant")).toBe(false);
    second();
    expect(root().classList.contains("ui-vibrant")).toBe(true);
  });

  it("no skin before the hold means no skin after it", () => {
    const release = suspendAppSkin();
    release();
    expect(root().className).toBe("light");
  });
});

describe("Neon City", () => {
  it("rides on Fun: both classes go on and come off together", () => {
    expect(uiSkinClasses("neonCity")).toEqual(["ui-fun", "ui-neon-city"]);
    expect(uiSkinClasses("fun")).toEqual(["ui-fun"]);
    expect(uiSkinClasses("default")).toEqual([]);
    expect(uiSkinClasses("unknown")).toEqual([]);
    applyAppSkinClass(uiSkinClasses("neonCity"));
    expect(root().className).toBe("light ui-fun ui-neon-city");
    applyAppSkinClass(uiSkinClasses("fun"));
    expect(root().className).toBe("light ui-fun");
  });

  it("an exam hold takes both off and puts both back", () => {
    applyAppSkinClass(uiSkinClasses("neonCity"));
    const release = suspendAppSkin();
    expect(root().className).toBe("light ui-skin-held");
    release();
    expect(root().classList.contains("ui-fun")).toBe(true);
    expect(root().classList.contains("ui-neon-city")).toBe(true);
  });
});

describe("use-case skins", () => {
  it("Stage, Calm and Pulse each ride on Fun with their own class", () => {
    expect(uiSkinClasses("stage")).toEqual(["ui-fun", "ui-stage"]);
    expect(uiSkinClasses("calm")).toEqual(["ui-fun", "ui-calm"]);
    expect(uiSkinClasses("pulse")).toEqual(["ui-fun", "ui-pulse"]);
    applyAppSkinClass(uiSkinClasses("pulse"));
    applyAppSkinClass(uiSkinClasses("calm"));
    expect(root().className).toBe("light ui-fun ui-calm");
  });

  it("Clinic rides on Fun with its own class", () => {
    expect(uiSkinClasses("clinic")).toEqual(["ui-fun", "ui-clinic"]);
    applyAppSkinClass(uiSkinClasses("clinic"));
    expect(root().className).toBe("light ui-fun ui-clinic");
  });
});

describe("Play and Cleaner Play", () => {
  it("share ui-play; Play adds its colour layer on top", () => {
    expect(uiSkinClasses("play")).toEqual(["ui-play", "ui-play-vivid"]);
    expect(uiSkinClasses("cleanerPlay")).toEqual(["ui-play"]);
    applyAppSkinClass(uiSkinClasses("play"));
    expect(root().className).toBe("light ui-play ui-play-vivid");
    applyAppSkinClass(uiSkinClasses("cleanerPlay"));
    expect(root().className).toBe("light ui-play");
    applyAppSkinClass(uiSkinClasses("play"));
    expect(root().className).toBe("light ui-play ui-play-vivid");
  });

  it("neither puts the old ui-cleaner-play class on, and the next skin takes a leftover one off", () => {
    expect(uiSkinClasses("play")).not.toContain("ui-cleaner-play");
    expect(uiSkinClasses("cleanerPlay")).not.toContain("ui-cleaner-play");
    root().classList.add("ui-cleaner-play");
    applyAppSkinClass(uiSkinClasses("cleanerPlay"));
    expect(root().className).toBe("light ui-play");
  });

  it("an exam hold takes both Play classes off and puts both back", () => {
    applyAppSkinClass(uiSkinClasses("play"));
    const release = suspendAppSkin();
    expect(root().className).toBe("light ui-skin-held");
    release();
    expect(root().classList.contains("ui-play")).toBe(true);
    expect(root().classList.contains("ui-play-vivid")).toBe(true);
  });
});

describe("the default look", () => {
  it("is on when no skin is picked, and off under any skin", () => {
    expect(isDefaultLook(root())).toBe(true);
    for (const skin of ["vibrant", "play", "cleanerPlay", "corporate", "fun", "neonCity", "clinic"]) {
      applyAppSkinClass(uiSkinClasses(skin));
      expect(isDefaultLook(root())).toBe(false);
    }
    applyAppSkinClass(null);
    expect(isDefaultLook(root())).toBe(true);
  });

  it("is off while an exam screen holds the skin, with or without a skin picked", () => {
    const release = suspendAppSkin();
    expect(root().classList.contains(SKIN_HELD_CLASS)).toBe(true);
    expect(isDefaultLook(root())).toBe(false);
    release();
    expect(root().classList.contains(SKIN_HELD_CLASS)).toBe(false);
    expect(isDefaultLook(root())).toBe(true);

    applyAppSkinClass("ui-corporate");
    const releaseSkinned = suspendAppSkin();
    expect(isDefaultLook(root())).toBe(false);
    releaseSkinned();
    expect(root().className).toBe("light ui-corporate");
  });

  it("nested holds keep the hold mark until the last release", () => {
    const first = suspendAppSkin();
    const second = suspendAppSkin();
    first();
    expect(root().classList.contains(SKIN_HELD_CLASS)).toBe(true);
    second();
    expect(root().className).toBe("light");
  });

  it("every skin the app can apply is one the dflt: variant stands down for", () => {
    // tailwind.config.js `dflt` and styles/default-theme.css name these four
    // classes; every skin value must put at least one of them on <html>.
    const named = ["ui-vibrant", "ui-play", "ui-corporate", "ui-fun"];
    for (const skin of ["vibrant", "play", "cleanerPlay", "corporate", "fun", "neonCity", "stage", "calm", "pulse", "clinic"]) {
      expect(uiSkinClasses(skin).some((name) => named.includes(name))).toBe(true);
    }
  });
});
