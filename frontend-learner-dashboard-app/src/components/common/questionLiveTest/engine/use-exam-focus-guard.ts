import { useCallback, useEffect, useRef, useState } from "react";
import { Capacitor } from "@capacitor/core";
import { isIOS, isMobileSafari } from "react-device-detect";
import { EXAM_FOCUS_LOST_EVENT, type FocusLossReason } from "@/types/proctoring";

/**
 * A blur is only a departure if focus has not come back after this long.
 * Short blips (the fullscreen transition, a permission bubble) are not.
 */
export const BLUR_SETTLE_MS = 800;

/**
 * One action often fires two signals (Ctrl+Tab out of fullscreen hides the
 * page and exits fullscreen). Signals this close to the last counted one are
 * the same departure.
 */
export const SAME_DEPARTURE_MS = 1000;

/** Nothing is counted this soon after the guard switches on (page settling). */
export const START_GRACE_MS = 1000;

type VendorDocument = Document & {
  webkitFullscreenElement?: Element | null;
  mozFullScreenElement?: Element | null;
  msFullscreenElement?: Element | null;
  webkitFullscreenEnabled?: boolean;
};

const fullscreenElement = () => {
  const d = document as VendorDocument;
  return (
    d.fullscreenElement ||
    d.webkitFullscreenElement ||
    d.mozFullScreenElement ||
    d.msFullscreenElement ||
    null
  );
};

/**
 * Whether this device can be asked for fullscreen at all. The native apps
 * already fill the screen, and iPhone browsers have no element fullscreen,
 * so neither is ever asked (or blocked) for it.
 */
export function canRequireFullscreen(): boolean {
  if (typeof document === "undefined") return false;
  if (Capacitor.isNativePlatform()) return false;
  if (isMobileSafari || isIOS) return false;
  const d = document as VendorDocument;
  return Boolean(d.fullscreenEnabled || d.webkitFullscreenEnabled);
}

const FULLSCREEN_EVENTS = [
  "fullscreenchange",
  "webkitfullscreenchange",
  "mozfullscreenchange",
  "MSFullscreenChange",
];

/** A native file picker takes focus away, but the learner never left. */
const filePickerOpen = () => {
  const el = document.activeElement;
  return el instanceof HTMLInputElement && el.type === "file";
};

/** The Keyboard Lock API (Chrome, Edge). Not in the TypeScript DOM types. */
type KeyboardLockApi = {
  lock?: (keyCodes?: string[]) => Promise<void>;
  unlock?: () => void;
};

/**
 * Hands Esc to the page instead of the browser while the page is in
 * fullscreen: a short press reaches the test, and only a held Esc leaves
 * fullscreen (the browser says so on screen). Returns the release.
 *
 * Does nothing where the API is missing (Firefox, Safari) or refuses (a page
 * inside a frame): there one Esc press still leaves fullscreen.
 */
export function lockEscapeKey(): () => void {
  const keyboard = (navigator as Navigator & { keyboard?: KeyboardLockApi })
    .keyboard;
  if (typeof keyboard?.lock !== "function" || typeof keyboard.unlock !== "function") {
    return () => undefined;
  }
  let released = false;
  keyboard.lock(["Escape"]).then(
    // Released while the lock was still being set up.
    () => {
      if (released) keyboard.unlock?.();
    },
    () => undefined,
  );
  return () => {
    released = true;
    keyboard.unlock?.();
  };
}

/**
 * The proctored exam's "did the learner leave" signal. Counts one violation
 * per departure, where a departure is any of:
 * - the page is hidden (another tab, minimised, phone app switch);
 * - the window loses focus and does not get it back within BLUR_SETTLE_MS
 *   (another window beside the test, a second monitor, Alt/Cmd+Tab);
 * - fullscreen is left after the test had it.
 *
 * Focus moving into a frame inside the test (embedded content) is not a
 * departure: `document.hasFocus()` stays true for it.
 *
 * Also reports whether the test should be covered until fullscreen is back.
 * On a page reload the test opens without fullscreen; that is covered but not
 * counted, because the learner did not leave.
 */
export function useExamFocusGuard({
  enabled,
  onViolation,
}: {
  enabled: boolean;
  /** Return false when this departure must not count (the paper is going in). */
  onViolation: (reason: FocusLossReason) => boolean;
}) {
  const [fullscreenAllowed, setFullscreenAllowed] = useState(canRequireFullscreen);
  const [isFullscreen, setIsFullscreen] = useState(
    () => typeof document !== "undefined" && fullscreenElement() !== null,
  );
  const onViolationRef = useRef(onViolation);
  onViolationRef.current = onViolation;

  const requireFullscreen = enabled && fullscreenAllowed;

  useEffect(() => {
    if (!enabled) return;

    // Fullscreen may have changed while the guard was off.
    setIsFullscreen(fullscreenElement() !== null);
    const startedAt = Date.now();
    let lastCountedAt = 0;
    let offFocus = document.hidden || !document.hasFocus();
    let fullscreenSeen = fullscreenElement() !== null;
    let blurTimer: ReturnType<typeof setTimeout> | null = null;
    let pickerOpen = false;

    const count = (reason: FocusLossReason) => {
      const now = Date.now();
      if (now - startedAt < START_GRACE_MS) return;
      if (now - lastCountedAt < SAME_DEPARTURE_MS) return;
      if (!onViolationRef.current(reason)) return;
      lastCountedAt = now;
      window.dispatchEvent(
        new CustomEvent(EXAM_FOCUS_LOST_EVENT, { detail: { reason } }),
      );
    };

    const leave = (reason: FocusLossReason) => {
      if (offFocus) return;
      offFocus = true;
      count(reason);
    };

    const clearBlurTimer = () => {
      if (blurTimer) clearTimeout(blurTimer);
      blurTimer = null;
    };

    const onVisibility = () => {
      if (document.hidden) {
        clearBlurTimer();
        leave("tab_hidden");
      } else if (document.hasFocus()) {
        offFocus = false;
      }
    };

    const onBlur = () => {
      clearBlurTimer();
      if (filePickerOpen()) {
        pickerOpen = true;
        return;
      }
      blurTimer = setTimeout(() => {
        blurTimer = null;
        if (pickerOpen || document.hidden || document.hasFocus()) return;
        leave("window_blur");
      }, BLUR_SETTLE_MS);
    };

    const onFocus = () => {
      clearBlurTimer();
      pickerOpen = false;
      if (!document.hidden) offFocus = false;
    };

    const onFullscreenChange = () => {
      const on = fullscreenElement() !== null;
      setIsFullscreen(on);
      if (on) {
        fullscreenSeen = true;
        return;
      }
      // Only leaving a fullscreen this attempt had is a departure, and not
      // when the learner is already counted as away (some systems drop
      // fullscreen when another window takes focus).
      if (fullscreenSeen && !offFocus && !document.hidden && canRequireFullscreen()) {
        count("fullscreen_exit");
      }
    };

    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener("blur", onBlur);
    window.addEventListener("focus", onFocus);
    FULLSCREEN_EVENTS.forEach((name) =>
      document.addEventListener(name, onFullscreenChange),
    );
    return () => {
      clearBlurTimer();
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("blur", onBlur);
      window.removeEventListener("focus", onFocus);
      FULLSCREEN_EVENTS.forEach((name) =>
        document.removeEventListener(name, onFullscreenChange),
      );
    };
  }, [enabled]);

  // One Esc press leaves fullscreen, and leaving fullscreen counts as leaving
  // the test. A spreadsheet answer takes Esc to cancel a cell edit, as Excel
  // does, so learners lost strikes while typing. While this test requires
  // fullscreen and has it, Esc goes to the page.
  useEffect(() => {
    if (!requireFullscreen || !isFullscreen) return;
    return lockEscapeKey();
  }, [requireFullscreen, isFullscreen]);

  /**
   * Must run from a click. If the browser refuses fullscreen (a policy, an
   * embed without allowfullscreen), stop requiring it for this attempt rather
   * than lock the learner out of their test.
   */
  const enterFullscreen = useCallback(() => {
    // Never on iPhone or in the apps (the iOS app shows a "swipe down to
    // exit" banner over the question), same as triggerFullscreen.
    if (!canRequireFullscreen()) return;
    const body = document.body as HTMLElement & {
      webkitRequestFullscreen?: () => Promise<void> | void;
      mozRequestFullScreen?: () => Promise<void> | void;
      msRequestFullscreen?: () => Promise<void> | void;
    };
    const request =
      body.requestFullscreen ||
      body.webkitRequestFullscreen ||
      body.mozRequestFullScreen ||
      body.msRequestFullscreen;
    if (!request) {
      setFullscreenAllowed(false);
      return;
    }
    body.style.overflowY = "auto";
    try {
      const result = request.call(body);
      if (result && typeof result.then === "function") {
        result.catch(() => setFullscreenAllowed(false));
      }
    } catch {
      setFullscreenAllowed(false);
    }
  }, []);

  return {
    /** Cover the test: fullscreen is required here and is currently off. */
    needsFullscreen: requireFullscreen && !isFullscreen,
    enterFullscreen,
  } as const;
}
