import { useEffect, useRef } from "react";

/** A row that can hold the keyboard for the buttons in it. */
const ROW = '[tabindex="-1"]';

/**
 * Whoever goes by keyboard or screen reader keeps their place in this list: when the button or the box they are at
 * goes away (it was for once, or its row stands differently now), the row it was in has the keyboard, or the list
 * itself when that row went too. Without this they would begin at the top of the page again. (At a button that is
 * only switched off for a while the browser keeps their place, and what stands beside it is one step away.)
 */
export function useKeepPlace<T extends HTMLElement>(): React.RefObject<T> {
  const box = useRef<T>(null);
  useEffect(() => {
    const list = box.current;
    if (!list) return;
    let at: Element | null = null;
    let row: HTMLElement | null = null;
    const stands = (el: Element) => {
      at = el;
      row = el.closest<HTMLElement>(ROW);
    };
    const came = ({ target }: FocusEvent) => stands(target as Element);
    // Safari does not give a button the keyboard when it is pressed.
    const pressed = ({ target }: MouseEvent) => {
      const button = (target as Element).closest("button");
      if (button) stands(button);
    };
    const went = ({ relatedTarget }: FocusEvent) => {
      if (relatedTarget) at = null; // by themselves
    };
    const look = () => {
      if (!at || at.isConnected) return;
      const now = document.activeElement;
      const lost = !now || now.contains(list);
      at = null;
      if (lost) (row?.isConnected && list.contains(row) ? row : list).focus({ preventScroll: true });
    };
    const watch = new MutationObserver(look);
    watch.observe(list, { childList: true, subtree: true });
    list.addEventListener("focusin", came);
    list.addEventListener("focusout", went);
    list.addEventListener("click", pressed);
    return () => {
      watch.disconnect();
      list.removeEventListener("focusin", came);
      list.removeEventListener("focusout", went);
      list.removeEventListener("click", pressed);
    };
  }, []);
  return box;
}
