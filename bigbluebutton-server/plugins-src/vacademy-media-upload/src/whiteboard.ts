/**
 * Adds "Add blank whiteboard" to BBB's presentation upload window.
 *
 * It builds a PDF of blank pages in the browser, hands it to BBB's own file box and
 * presses BBB's own Upload button, so converting, showing and recording it work as
 * for any presentation. The SDK has no extension point in that window, so this finds
 * it by BBB's confirm button; if an upgrade renames it, nothing is added.
 */
import { BLANK_PAGES, blankPdf, whiteboardName } from "./blankPdf";

const CONFIRM_BUTTON = '[data-test="confirmManagePresentation"]';
const ITEM = '[data-test="presentationItem"]';
const PANEL_ATTR = "data-vacademy-whiteboard";
const PRIMARY = "var(--color-primary, #0f70d7)";
const POLL_MS = 100;
const POLL_LIMIT = 50;
const SCAN_MS = 250;

/** The window's document box: the file input that takes PDFs (phones also have an image one). */
const findFileInput = (doc: Document): HTMLInputElement | null => {
  const confirm = doc.querySelector(CONFIRM_BUTTON);
  for (let node = confirm?.parentElement; node && node !== doc.body; node = node.parentElement) {
    const input = node.querySelector<HTMLInputElement>('input[type="file"][accept*=".pdf"]');
    if (input) return input;
  }
  return null;
};

/** Every text in the file list; the file names are among them. */
const itemNames = (doc: Document): string[] =>
  Array.from(doc.querySelectorAll(`${ITEM} span`), (span) => span.textContent ?? "");

/** True once BBB lists the file and has made it the current one. */
const isSelected = (doc: Document, name: string): boolean =>
  Array.from(doc.querySelectorAll(ITEM)).some(
    (row) =>
      Array.from(row.querySelectorAll("span")).some((span) => span.textContent === name) &&
      row.querySelector<HTMLInputElement>('input[type="radio"]')?.checked === true
  );

/** Same effect as picking the file in BBB's own box. */
const handToBbb = (input: HTMLInputElement, name: string): void => {
  const view = input.ownerDocument.defaultView as Window & typeof globalThis;
  const transfer = new view.DataTransfer();
  transfer.items.add(new view.File([blankPdf(BLANK_PAGES)], name, { type: "application/pdf" }));
  input.files = transfer.files;
  input.dispatchEvent(new view.Event("change", { bubbles: true }));
};

const buildPanel = (doc: Document): { element: HTMLElement; dispose: () => void } => {
  const element = doc.createElement("div");
  element.setAttribute(PANEL_ATTR, "");
  element.setAttribute("data-test", "vacademyBlankWhiteboard");
  element.style.cssText = "margin: 0.75rem 0; text-align: center;";

  const button = doc.createElement("button");
  button.type = "button";
  button.textContent = `＋ Add blank whiteboard (${BLANK_PAGES} pages)`;
  button.style.cssText =
    `cursor: pointer; padding: 0.55rem 1.2rem; border-radius: 4px; font: inherit; font-weight: 600;` +
    `border: 1px solid ${PRIMARY}; color: ${PRIMARY}; background: transparent;`;

  const status = doc.createElement("div");
  status.setAttribute("role", "status");
  status.style.cssText = "margin-top: 0.4rem; font-size: 0.85rem;";
  element.append(button, status);

  let timer: ReturnType<typeof setInterval> | undefined;
  const stop = () => {
    if (timer !== undefined) clearInterval(timer);
    timer = undefined;
  };

  button.addEventListener("click", () => {
    const input = findFileInput(doc);
    if (!input || timer !== undefined) return;
    try {
      const name = whiteboardName(itemNames(doc));
      button.disabled = true;
      button.style.opacity = "0.5";
      status.textContent = "Adding the whiteboard…";
      handToBbb(input, name);
      let tries = 0;
      timer = setInterval(() => {
        tries += 1;
        const confirm = doc.querySelector<HTMLButtonElement>(CONFIRM_BUTTON);
        // BBB marks a disabled button with aria-disabled only, never `disabled`.
        if (confirm && confirm.getAttribute("aria-disabled") !== "true" && isSelected(doc, name)) {
          stop();
          confirm.click();
        } else if (tries >= POLL_LIMIT) {
          stop();
          status.textContent = "Press Upload at the top to open the whiteboard.";
        }
      }, POLL_MS);
    } catch (error) {
      console.warn("[whiteboard] could not add the blank pages", error);
      status.textContent = "Could not add the whiteboard. Please upload a file instead.";
    }
  });

  return { element, dispose: stop };
};

/** Starts watching for the upload window; the returned function removes everything. */
export const attachBlankWhiteboard = (doc: Document): (() => void) => {
  let panel: ReturnType<typeof buildPanel> | null = null;

  const remove = () => {
    panel?.dispose();
    panel?.element.remove();
    panel = null;
  };

  const sync = () => {
    try {
      const input = findFileInput(doc);
      if (panel && (!panel.element.isConnected || !input)) remove();
      // The input sits inside the drop area; the button goes just above that area.
      const dropArea = input?.parentElement;
      if (panel || !dropArea) return;
      panel = buildPanel(doc);
      dropArea.before(panel.element);
    } catch (error) {
      console.warn("[whiteboard] could not add the button", error);
    }
  };

  // The class page changes all the time (chat, drawing), so look a few times a second
  // at most instead of on every change.
  let pending: ReturnType<typeof setTimeout> | undefined;
  const observer = new MutationObserver(() => {
    if (pending !== undefined) return;
    pending = setTimeout(() => {
      pending = undefined;
      sync();
    }, SCAN_MS);
  });
  observer.observe(doc.body, { childList: true, subtree: true });
  sync();

  return () => {
    observer.disconnect();
    if (pending !== undefined) clearTimeout(pending);
    remove();
  };
};
