// @vitest-environment jsdom
/**
 * The store list is a large download that only one section's buttons wait on: it is
 * asked for as the visitor approaches the section, not when the page opens.
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { act, createElement } from "react";
import { createRoot, type Root } from "react-dom/client";
import { useNearViewport } from "./use-near-viewport";
import { storeSaleFrom } from "./store-sale";

declare global {
    var IS_REACT_ACT_ENVIRONMENT: boolean;
}
globalThis.IS_REACT_ACT_ENVIRONMENT = true;

let root: Root | null = null;
afterEach(() => {
    act(() => root?.unmount());
    root = null;
    vi.unstubAllGlobals();
});

const mount = (node: Element | null) => {
    const seen: boolean[] = [];
    const Probe = () => {
        seen.push(useNearViewport(node));
        return null;
    };
    root = createRoot(document.createElement("div"));
    act(() => root!.render(createElement(Probe)));
    return seen;
};

describe("useNearViewport", () => {
    it("stays false until the node comes near, then stays true", () => {
        let report: (near: boolean) => void = () => {};
        const disconnect = vi.fn();
        vi.stubGlobal(
            "IntersectionObserver",
            class {
                constructor(callback: (entries: { isIntersecting: boolean }[]) => void) {
                    report = (isIntersecting) => callback([{ isIntersecting }]);
                }
                observe() {}
                disconnect = disconnect;
            },
        );
        const seen = mount(document.createElement("section"));
        expect(seen.at(-1)).toBe(false);

        act(() => report(false));
        expect(seen.at(-1)).toBe(false);

        act(() => report(true));
        expect(seen.at(-1)).toBe(true);
        expect(disconnect).toHaveBeenCalled();
    });

    it("is true at once where there is no IntersectionObserver, so nothing is left unfetched", () => {
        vi.stubGlobal("IntersectionObserver", undefined);
        expect(mount(document.createElement("section")).at(-1)).toBe(true);
    });

    it("is false while there is no node yet", () => {
        expect(mount(null).at(-1)).toBe(false);
    });
});

describe("the section while its store list has not been asked for", () => {
    it("reads as loading, not as a site without a cart", () => {
        // Buttons wait on "loading"; "off" would offer the section's own checkout instead.
        expect(storeSaleFrom(true, { data: undefined, isError: false }).status).toBe("loading");
    });
});
