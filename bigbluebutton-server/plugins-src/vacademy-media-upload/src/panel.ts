/**
 * Adds "Upload video or MP3" to BBB's "Share an external video" popup.
 *
 * The plugin SDK has no extension point inside that popup, so this watches the page
 * for its link box (#video-modal-input) and inserts a block under it. If a BBB
 * upgrade renames the box, nothing is added and the popup works as stock.
 */
import { HELP_TEXT, checkFile, errorMessage } from "./files";
import { UploadError, uploadMedia, type UploadAccess } from "./upload";

const INPUT_ID = "video-modal-input";
const SHARE_BUTTON = '[data-test="startNewVideo"]';
const PANEL_ATTR = "data-vacademy-media-upload";
const PRIMARY = "var(--color-primary, #0f70d7)";

/**
 * BBB's input is React-managed: assigning .value directly is invisible to React, so
 * go through the native setter and fire the event React listens for.
 */
export const fillInput = (input: HTMLInputElement, value: string): void => {
  const view = input.ownerDocument.defaultView as (Window & typeof globalThis) | null;
  const setter = view && Object.getOwnPropertyDescriptor(view.HTMLInputElement.prototype, "value")?.set;
  if (setter) setter.call(input, value);
  else input.value = value;
  input.dispatchEvent(new Event("input", { bubbles: true }));
};

/**
 * BBB pins its share button to the foot of a popup that scrolls, so on a short screen
 * (a phone held sideways) it would sit on top of anything added above it. While our
 * block is there the button flows after it instead. Returns the undo.
 */
const unpinShareButton = (content: Element): (() => void) | null => {
  const button = content.querySelector<HTMLElement>(SHARE_BUTTON);
  if (!button) return null;
  const { position, margin } = button.style;
  button.style.position = "static";
  button.style.margin = "1rem auto 0";
  return () => {
    button.style.position = position;
    button.style.margin = margin;
  };
};

interface Panel {
  element: HTMLElement;
  dispose: () => void;
}

const make = <K extends keyof HTMLElementTagNameMap>(
  doc: Document,
  tag: K,
  style: string,
  text?: string
): HTMLElementTagNameMap[K] => {
  const element = doc.createElement(tag);
  element.style.cssText = style;
  if (text) element.textContent = text;
  return element;
};

const buildPanel = (doc: Document, input: HTMLInputElement, access: UploadAccess): Panel => {
  const element = make(doc, "div", "margin: 0.75rem 2px 0; text-align: center;");
  element.setAttribute(PANEL_ATTR, "");
  element.setAttribute("data-test", "vacademyMediaUpload");

  const divider = make(doc, "div", "opacity: 0.6; font-size: 0.85rem; margin-bottom: 0.6rem;", "— or —");
  const button = make(
    doc,
    "button",
    `cursor: pointer; padding: 0.5rem 1.1rem; border-radius: 4px; font: inherit; font-weight: 600;` +
      `border: 1px solid ${PRIMARY}; color: ${PRIMARY}; background: transparent;`,
    "⬆ Upload video or MP3"
  );
  button.type = "button";
  const picker = make(doc, "input", "display: none;");
  picker.type = "file";
  picker.accept = ".mp3,.mp4,audio/mpeg,video/mp4";

  const track = make(doc, "div", "display: none; height: 6px; margin-top: 0.6rem; border-radius: 3px; background: rgba(128,128,128,0.25); overflow: hidden;");
  const bar = make(doc, "div", `height: 100%; width: 0; background: ${PRIMARY};`);
  track.appendChild(bar);
  const status = make(doc, "div", "margin-top: 0.5rem; font-size: 0.9rem; overflow-wrap: anywhere;");
  status.setAttribute("role", "status");
  const help = make(doc, "div", "margin-top: 0.6rem; font-size: 0.8rem; opacity: 0.75; text-align: left;", HELP_TEXT);

  element.append(divider, button, picker, track, status, help);

  let running: AbortController | null = null;
  const say = (text: string, color = "inherit") => {
    status.textContent = text;
    status.style.color = color;
  };
  const busy = (isBusy: boolean) => {
    button.disabled = isBusy;
    button.style.opacity = isBusy ? "0.5" : "1";
    track.style.display = isBusy ? "block" : "none";
  };

  button.addEventListener("click", () => picker.click());
  picker.addEventListener("change", () => {
    const file = picker.files?.[0];
    // Cleared so that picking the same file again after a failure fires "change".
    picker.value = "";
    if (!file || running) return;
    const problem = checkFile(file.name, file.size);
    if (problem) {
      say(errorMessage(problem), "#c62828");
      return;
    }
    const controller = new AbortController();
    running = controller;
    busy(true);
    bar.style.width = "0";
    say(`Uploading ${file.name}… keep this window open.`);
    uploadMedia(
      file,
      access,
      (fraction) => {
        const percent = Math.round(fraction * 100);
        bar.style.width = `${percent}%`;
        say(percent < 100 ? `Uploading ${file.name}… ${percent}% — keep this window open.` : "Creating the link…");
      },
      controller.signal
    )
      .then((url) => {
        if (controller.signal.aborted) return;
        fillInput(input, url);
        say(`✓ ${file.name} uploaded and the link is filled in. Now press the share button below.`, "#2e7d32");
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        console.warn("[media-upload] upload failed", error);
        say(errorMessage(error instanceof UploadError ? error.code : "storage_unavailable"), "#c62828");
      })
      .finally(() => {
        running = null;
        busy(false);
      });
  });

  return { element, dispose: () => running?.abort() };
};

/** Starts watching for the popup; the returned function removes everything. */
export const attachMediaUpload = (doc: Document, access: UploadAccess): (() => void) => {
  let panel: Panel | null = null;

  const sync = () => {
    try {
      const input = doc.getElementById(INPUT_ID) as HTMLInputElement | null;
      if (panel && (!panel.element.isConnected || !input)) {
        // Popup closed: stop an upload nobody can see any more.
        panel.dispose();
        panel.element.remove();
        panel = null;
      }
      if (panel || !input) return;
      // label → the block holding the box and BBB's note; our block goes right after it.
      const block = input.closest("label")?.parentElement;
      if (!block?.parentElement) return;
      const built = buildPanel(doc, input, access);
      block.after(built.element);
      const repin = unpinShareButton(block.parentElement);
      // Share button not found: keep clear of where BBB pins it.
      if (!repin) built.element.style.marginBottom = "4rem";
      panel = {
        element: built.element,
        dispose: () => {
          built.dispose();
          repin?.();
        },
      };
    } catch (error) {
      console.warn("[media-upload] could not add the upload button", error);
    }
  };

  const observer = new MutationObserver(sync);
  observer.observe(doc.body, { childList: true, subtree: true });
  sync();

  return () => {
    observer.disconnect();
    panel?.dispose();
    panel?.element.remove();
    panel = null;
  };
};
