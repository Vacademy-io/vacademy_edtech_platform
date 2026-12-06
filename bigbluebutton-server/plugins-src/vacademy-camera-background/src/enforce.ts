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
/** How long to keep trying to pick the image when the camera screen opens. */
const GIVE_UP_MS = 6000;
const STEP_MS = 150;
/** The camera screen is kept out of sight this long while it is being set up. */
const COVER_MS = 1500;

// Hidden only when the institute's image is in the picker, so a picker without it stays as BBB made it.
const CSS = `[${HIDDEN_ATTR}] { display: none !important; }`;

/** Everything in the picker except the institute's image is hidden. */
export const lockPicker = (group: Element): void => {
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
    group.after(note);
  }
};

const isSelected = (element: Element | undefined | null): boolean =>
  !!element && element.getAttribute("aria-selected") === "true";

/**
 * Picks the image in one camera screen. The picker lives on the second tab and is only built
 * while that tab is open, so the tab is opened briefly and the first tab restored after.
 */
const pickImage = (modal: HTMLElement): (() => void) => {
  const started = Date.now();
  const tabs = Array.from(modal.querySelectorAll<HTMLElement>('[role="tab"]'));
  const original = tabs.find(isSelected);
  let switched = false;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let cancelled = false;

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
    if (image) {
      if (image.getAttribute("aria-pressed") === "true") {
        finish();
        return;
      }
      if (!image.disabled) image.click();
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

  const sync = () => {
    try {
      doc.querySelectorAll(GROUP).forEach(lockPicker);
      const modal = doc.querySelector<HTMLElement>(MODAL);
      if (modal && !handled.has(modal)) {
        handled.add(modal);
        running.push(pickImage(modal));
      }
    } catch (error) {
      console.warn("[camera-background] could not enforce the background", error);
    }
  };

  const observer = new MutationObserver(sync);
  observer.observe(doc.body, { childList: true, subtree: true, attributes: true, attributeFilter: ["aria-selected", "aria-pressed"] });
  sync();

  return () => {
    observer.disconnect();
    running.forEach((stop) => stop());
    style.remove();
    doc.querySelectorAll(`[${HIDDEN_ATTR}]`).forEach((el) => el.removeAttribute(HIDDEN_ATTR));
    doc.querySelectorAll(`[${NOTE_ATTR}]`).forEach((el) => el.remove());
  };
};
