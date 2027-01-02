// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAfterIdle } from "./use-after-idle";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const Probe = ({ log }: { log: boolean[] }) => {
    log.push(useAfterIdle(1500));
    return null;
};

describe("useAfterIdle", () => {
    let host: HTMLDivElement;
    let root: Root;
    beforeEach(() => {
        vi.useFakeTimers();
        host = document.createElement("div");
        root = createRoot(host);
    });
    afterEach(() => {
        act(() => root.unmount());
        vi.useRealTimers();
        vi.restoreAllMocks();
        delete (window as { requestIdleCallback?: unknown }).requestIdleCallback;
    });

    it("is false at first and true after the timeout when there is no requestIdleCallback", () => {
        vi.spyOn(document, "readyState", "get").mockReturnValue("complete");
        const log: boolean[] = [];
        act(() => root.render(<Probe log={log} />));
        expect(log.at(-1)).toBe(false);
        act(() => {
            vi.advanceTimersByTime(1499);
        });
        expect(log.at(-1)).toBe(false);
        act(() => {
            vi.advanceTimersByTime(2);
        });
        expect(log.at(-1)).toBe(true);
    });

    it("waits for the page load event before it even schedules", () => {
        vi.spyOn(document, "readyState", "get").mockReturnValue("loading");
        const log: boolean[] = [];
        act(() => root.render(<Probe log={log} />));
        act(() => {
            vi.advanceTimersByTime(10_000);
        });
        expect(log.at(-1)).toBe(false);
        act(() => {
            window.dispatchEvent(new Event("load"));
            vi.advanceTimersByTime(1600);
        });
        expect(log.at(-1)).toBe(true);
    });

    it("uses requestIdleCallback (with the timeout) when the browser has it", () => {
        vi.spyOn(document, "readyState", "get").mockReturnValue("complete");
        const ric = vi.fn((cb: () => void) => {
            setTimeout(cb, 5);
            return 1;
        });
        (window as unknown as { requestIdleCallback: typeof ric }).requestIdleCallback = ric;
        const log: boolean[] = [];
        act(() => root.render(<Probe log={log} />));
        expect(ric).toHaveBeenCalledWith(expect.any(Function), { timeout: 1500 });
        act(() => {
            vi.advanceTimersByTime(10);
        });
        expect(log.at(-1)).toBe(true);
    });

    it("does nothing if it unmounts before it fires", () => {
        vi.spyOn(document, "readyState", "get").mockReturnValue("complete");
        const log: boolean[] = [];
        act(() => root.render(<Probe log={log} />));
        act(() => root.unmount());
        const before = log.length;
        act(() => {
            vi.advanceTimersByTime(5000);
        });
        expect(log.length).toBe(before);
        root = createRoot(host);
    });
});
