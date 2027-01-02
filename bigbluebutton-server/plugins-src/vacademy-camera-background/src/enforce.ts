/**
 * Keeps one fixed background on the camera in BBB's camera screen.
 *
 * The class is created with a settings file that lists only the institute's image, as the
 * single "default" background, and no uploads (see BbbCameraBackgroundService). This code
 * does the rest: it picks that image whenever the camera screen opens, and hides None,
 * Blur, upload and removal so it cannot be changed.
 *
 * Everything goes through BBB's own buttons (by their data-test names), never its internals.
 * If a BBB upgrade renames them, nothing is picked or hidden and the camera works as stock.
 */
const MODAL = '[data-test="webcamSettingsModal"]';
const GROUP = '[data-test="virtualBackground"]';
const IMAGE_BUTTON = '[data-test="selectDefaultBackground"]';
const STYLE_ID = "vacademy-camera-bg-style";
const HIDDEN_ATTR = "data-vcb-hidden";
const NOTE_ATTR = "data-vcb-note";
const NOTE_TEXT = "Your institute has set this background. It cannot be changed.";
const ESCAPE_ATTR = "data-vcb-escape";
const ESCAPE_TEXT = "Camera black or not working? Turn this background off";
/** How long the image check may take before it counts as failed. */
const PREFLIGHT_MS = 8000;
/** How long to keep trying to pick the image when the camera screen opens. */
const GIVE_UP_MS = 6000;
const STEP_MS = 150;
/** The camera screen is kept out of sight this long while it is being set up. */
const COVER_MS = 1500;

// Hidden only when the institute's image is in the picker, so a picker without it stays as BBB made it.
const CSS = `[${HIDDEN_ATTR}] { display: none !important; }`;

/**
 * Where BBB will load the institute's image from, read from the settings the class was created
 * with. Null when this BBB version does not expose them (the check is then skipped).
 */
export const imageUrlFromSettings = (win: unknown): string | null => {
  const vb = (win as { meetingClientSettings?: { public?: { virtualBackgrounds?: { imagesPath?: unknown; fileNames?: unknown } } } })
    ?.meetingClientSettings?.public?.virtualBackgrounds;
  const base = vb?.imagesPath;
  const file = Array.isArray(vb?.fileNames) ? vb?.fileNames[0] : null;
  if (typeof base !== "string" || typeof file !== "string" || !base || !file) return null;
  return base.endsWith("/") ? base + file : `${base}/${file}`;
};

/**
 * True when this device can fetch the image the way BBB does (cross-origin). A network or
 * CORS failure here is what turns the camera black, so a failure releases the lock.
 */
export const canLoadImage = async (
  url: string,
  fetchImpl: (input: string, init?: RequestInit) => Promise<Pick<Response, "ok" | "blob">> = (input, init) => fetch(input, init),
  timeoutMs: number = PREFLIGHT_MS
): Promise<boolean> => {
  const controller = typeof AbortController === "undefined" ? null : new AbortController();
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    const response = await fetchImpl(url, { mode: "cors", cache: "no-store", signal: controller?.signal });
    if (!response.ok) return false;
    const blob = await response.blob();
    return blob.size > 0;
  } catch {
    return false;
  } finally {
    if (timer) clearTimeout(timer);
  }
};

/** Everything in the picker except the institute's image is hidden. */
export const lockPicker = (group: Element, onRelease?: () => void): void => {
  const image = group.querySelector(IMAGE_BUTTON);
  if (!image) return;
  // The picker's direct children are one wrapper per choice; keep the one holding the image.
  let keep: Element = image;
  while (keep.parentElement && keep.parentElement !== group) keep = keep.parentElement;
  for (const child of Array.from(group.children)) {
    if (child !== keep && !child.hasAttribute(NOTE_ATTR)) child.setAttribute(HIDDEN_ATTR, "");
  }
  if (!group.parentElement?.querySelector(`[${NOTE_ATTR}]`)) {
    const note = group.ownerDocument.createElement("div");
    note.setAttribute(NOTE_ATTR, "");
    note.style.cssText = "margin-top: 0.5rem; font-size: 0.85rem; opacity: 0.75;";
    note.textContent = NOTE_TEXT;
    if (onRelease) {
      // A way out for a camera that shows black: the lock exists to keep a good background, not to trap a broken one.
      const escape = group.ownerDocument.createElement("button");
      escape.type = "button";
      escape.setAttribute(ESCAPE_ATTR, "");
      escape.textContent = ESCAPE_TEXT;
      escape.style.cssText = "display: block; margin-top: 0.4rem; padding: 0; background: none; border: 0; color: inherit; text-decoration: underline; cursor: pointer; font-size: inherit;";
      escape.addEventListener("click", onRelease);
      note.appendChild(escape);
    }
    group.after(note);
  }
};

/**
 * BBB's "None" choice in the picker: by name when it has one, else the first choice (BBB lists
 * None, then Blur, then the images). Never the institute's image.
 */
export const findNoneButton = (root: ParentNode): HTMLButtonElement | null => {
  const group = root.querySelector(GROUP);
  if (!group) return null;
  const buttons = Array.from(group.querySelectorAll<HTMLButtonElement>("button")).filter((b) => !b.matches(IMAGE_BUTTON));
  const named = buttons.find((b) => /none|no.?background|remove/i.test(`${b.getAttribute("data-test") ?? ""} ${b.getAttribute("aria-label") ?? ""}`));
  return named ?? buttons[0] ?? null;
};

const isSelected = (element: Element | undefined | null): boolean =>
  !!element && element.getAttribute("aria-selected") === "true";

/**
 * Picks the image (or, for `mode` "none", BBB's None) in one camera screen. The picker lives
 * on the second tab and is only built while that tab is open, so the tab is opened briefly and
 * the first tab restored after.
 */
const pickBackground = (modal: HTMLElement, mode: "image" | "none" = "image"): (() => void) => {
  const started = Date.now();
  const tabs = Array.from(modal.querySelectorAll<HTMLElement>('[role="tab"]'));
  const original = tabs.find(isSelected);
  let switched = false;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let cancelled = false;
  let clicked = false;

  modal.style.visibility = "hidden";
  const reveal = () => {
    modal.style.visibility = "";
  };
  const coverTimer = setTimeout(reveal, COVER_MS);

  const finish = () => {
    clearTimeout(coverTimer);
    if (switched && original && modal.isConnected) original.click();
    reveal();
  };

  const step = () => {
    if (cancelled) return;
    if (!modal.isConnected) return;
    const image = modal.querySelector<HTMLButtonElement>(IMAGE_BUTTON);
    const target = mode === "image" ? image : findNoneButton(modal);
    if (target) {
      const imageOn = image?.getAttribute("aria-pressed") === "true";
      if (mode === "image" ? imageOn : target.getAttribute("aria-pressed") === "true" || (clicked && !imageOn)) {
        finish();
        return;
      }
      if (!target.disabled) {
        target.click();
        clicked = true;
      }
    } else if (!switched && tabs.length > 1 && !isSelected(tabs[1])) {
      switched = true;
      tabs[1]?.click();
    }
    if (Date.now() - started > GIVE_UP_MS) {
      finish();
      return;
    }
    timer = setTimeout(step, STEP_MS);
  };
  step();

  return () => {
    cancelled = true;
    if (timer) clearTimeout(timer);
    clearTimeout(coverTimer);
    reveal();
  };
};

/** Starts watching; the returned function stops and undoes everything. */
export const attachCameraBackground = (doc: Document): (() => void) => {
  const style = doc.createElement("style");
  style.id = STYLE_ID;
  style.textContent = CSS;
  doc.head.appendChild(style);

  const handled = new WeakSet<Element>();
  const running: Array<() => void> = [];
  // Once released (image cannot load here, or the person turned it off) the picker is stock BBB
  // for the rest of the class.
  let released = false;

  const unlock = () => {
    doc.querySelectorAll(`[${HIDDEN_ATTR}]`).forEach((el) => el.removeAttribute(HIDDEN_ATTR));
    doc.querySelectorAll(`[${NOTE_ATTR}]`).forEach((el) => el.remove());
  };
  // True when the image could not load here: a camera screen then gets None, not a broken image.
  let noneInstead = false;
  const release = (reason: string, switchToNone = false) => {
    if (released) return;
    released = true;
    noneInstead = switchToNone;
    console.warn(`[camera-background] background released: ${reason}`);
    running.forEach((stop) => stop());
    unlock();
    if (switchToNone) {
      // A camera screen that is already open may have picked the image before this was known.
      const open = doc.querySelector<HTMLElement>(MODAL);
      if (open) {
        handled.add(open);
        pickBackground(open, "none");
      }
    }
  };

  const sync = () => {
    if (released) {
      // Image unusable on this device: every camera screen opened from now on gets None.
      if (!noneInstead) return;
      try {
        const modal = doc.querySelector<HTMLElement>(MODAL);
        if (modal && !handled.has(modal)) {
          handled.add(modal);
          pickBackground(modal, "none");
        }
      } catch (error) {
        console.warn("[camera-background] could not switch the background off", error);
      }
      return;
    }
    try {
      doc.querySelectorAll(GROUP).forEach((group) => lockPicker(group, () => release("turned off by the user")));
      const modal = doc.querySelector<HTMLElement>(MODAL);
      if (modal && !handled.has(modal)) {
        handled.add(modal);
        running.push(pickBackground(modal));
      }
    } catch (error) {
      console.warn("[camera-background] could not enforce the background", error);
    }
  };

  const observer = new MutationObserver(sync);
  observer.observe(doc.body, { childList: true, subtree: true, attributes: true, attributeFilter: ["aria-selected", "aria-pressed"] });
  sync();

  const imageUrl = imageUrlFromSettings(doc.defaultView);
  if (imageUrl) {
    void canLoadImage(imageUrl).then((ok) => {
      if (!ok) release("image could not be loaded on this device", true);
    });
  }

  return () => {
    observer.disconnect();
    running.forEach((stop) => stop());
    style.remove();
    doc.querySelectorAll(`[${HIDDEN_ATTR}]`).forEach((el) => el.removeAttribute(HIDDEN_ATTR));
    doc.querySelectorAll(`[${NOTE_ATTR}]`).forEach((el) => el.remove());
  };
};
