import { useEffect } from "react";
import { useSlideContentProtection } from "@/hooks/useSlideContentProtection";

/** Text fields keep their own menu (paste, spellcheck): blocking it only gets in the way of typing. */
function isEditable(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) return false;
  const el = target.closest("input, textarea, select, [contenteditable=''], [contenteditable='true']");
  return el !== null;
}

/**
 * Settings → Content Protection "Disable right-click & inspect shortcuts", applied on every page
 * of the app (slides keep their stricter SlideProtectionGuard, which also covers DevTools).
 * Blocks the context menu outside text fields, and Ctrl+U / F12 / Ctrl+Shift+I/J/C (Cmd+Option on
 * macOS) where the browser lets a page block them. Per role; `?access=dev` turns it off.
 */
export function AppRightClickGuard({ pathname }: { pathname: string }) {
  const { protectionEnabled } = useSlideContentProtection({ pathname });

  useEffect(() => {
    if (!protectionEnabled) return;
    const blockContextMenu = (e: MouseEvent) => {
      if (!isEditable(e.target)) e.preventDefault();
    };
    const blockKeys = (e: KeyboardEvent) => {
      // e.code, not e.key: holding Option on macOS changes e.key.
      const code = e.code;
      const cmdOrCtrl = e.ctrlKey || e.metaKey;
      const isF12 = e.key === "F12" || code === "F12";
      const isViewSource = cmdOrCtrl && code === "KeyU";
      const isDevTools =
        cmdOrCtrl && (e.shiftKey || e.altKey) && ["KeyI", "KeyJ", "KeyC"].includes(code);
      if (isF12 || isViewSource || isDevTools) {
        e.preventDefault();
        e.stopPropagation();
      }
    };
    document.addEventListener("contextmenu", blockContextMenu);
    document.addEventListener("keydown", blockKeys, true);
    return () => {
      document.removeEventListener("contextmenu", blockContextMenu);
      document.removeEventListener("keydown", blockKeys, true);
    };
  }, [protectionEnabled]);

  return null;
}
