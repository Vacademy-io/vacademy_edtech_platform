import { useEffect, useState } from "react";

/**
 * True once the page has finished loading and the browser is idle (or `timeoutMs` after
 * that, on a page that never goes idle). For things that are not needed to paint the page
 * and should not compete with it for bandwidth or the main thread.
 */
export const useAfterIdle = (timeoutMs = 1500): boolean => {
    const [ready, setReady] = useState(false);

    useEffect(() => {
        if (ready) return;
        let cancelled = false;
        let handle: number | undefined;
        let timer: ReturnType<typeof setTimeout> | undefined;
        const w = window as Window & {
            requestIdleCallback?: (cb: () => void, opts?: { timeout: number }) => number;
            cancelIdleCallback?: (id: number) => void;
        };

        const schedule = () => {
            if (cancelled) return;
            if (typeof w.requestIdleCallback === "function") {
                handle = w.requestIdleCallback(() => !cancelled && setReady(true), { timeout: timeoutMs });
            } else {
                timer = setTimeout(() => !cancelled && setReady(true), timeoutMs);
            }
        };

        if (document.readyState === "complete") schedule();
        else window.addEventListener("load", schedule, { once: true });

        return () => {
            cancelled = true;
            window.removeEventListener("load", schedule);
            if (handle !== undefined && typeof w.cancelIdleCallback === "function") w.cancelIdleCallback(handle);
            if (timer !== undefined) clearTimeout(timer);
        };
    }, [ready, timeoutMs]);

    return ready;
};
