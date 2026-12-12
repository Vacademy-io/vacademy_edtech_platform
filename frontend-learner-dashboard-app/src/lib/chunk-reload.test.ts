import { describe, expect, it } from "vitest";
import { isLazyResolverError } from "./chunk-reload";

const typeError = (message: string) => new TypeError(message);

describe("isLazyResolverError", () => {
    it.each([
        // React.lazy (default export)
        "Cannot read properties of undefined (reading 'default')",
        "can't access property \"default\" of undefined",
        "can't access property \"default\", e is undefined",
        "undefined is not an object (evaluating 'e.default')",
        // TanStack Router code-split routes (component export)
        "Cannot read properties of undefined (reading 'component')",
        "can't access property \"component\", X is undefined",
        "can't access property \"component\" of undefined",
        "undefined is not an object (evaluating 'n.component')",
    ])("matches %s", (message) => {
        expect(isLazyResolverError(typeError(message))).toBe(true);
    });

    it.each([
        "Cannot read properties of undefined (reading 'name')",
        "can't access property \"components\", X is undefined",
        "can't access property \"length\", X is undefined",
        "undefined is not an object (evaluating 'n.componentDidMount')",
    ])("ignores %s", (message) => {
        expect(isLazyResolverError(typeError(message))).toBe(false);
    });

    it("ignores errors that are not TypeErrors", () => {
        const err = new Error("can't access property \"component\", X is undefined");
        expect(isLazyResolverError(err)).toBe(false);
    });

    it("ignores empty input", () => {
        expect(isLazyResolverError(undefined)).toBe(false);
        expect(isLazyResolverError(null)).toBe(false);
    });
});
