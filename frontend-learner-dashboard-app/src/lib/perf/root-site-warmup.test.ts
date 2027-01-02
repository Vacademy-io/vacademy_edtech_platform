import { beforeEach, describe, expect, it, vi } from "vitest";

const tag = vi.hoisted(() => ({ value: "home" as string | null }));
const memo = vi.hoisted(() => vi.fn());
const pageLoaded = vi.hoisted(() => vi.fn());

vi.mock("@/services/domain-routing", () => ({ getCachedRootCatalogueTag: () => tag.value }));
vi.mock("@/routes/$tagName/-services/course-catalogue-service", () => ({
    CourseCatalogueService: { getCourseCatalogueByTagMemo: memo },
}));
vi.mock("@/routes/$tagName/-components/CourseCataloguePage", () => {
    pageLoaded();
    return { CourseCataloguePage: () => null };
});

// A fresh module registry per test: the mocked page module is cached after its first import,
// so without this the "page code was loaded" and "nothing was loaded" assertions could not tell.
const load = async () => {
    vi.resetModules();
    return (await import("./root-site-warmup")).warmRootSite;
};

const settle = () => new Promise((r) => setTimeout(r, 0));

describe("warmRootSite", () => {
    beforeEach(() => {
        tag.value = "home";
        memo.mockReset();
        memo.mockResolvedValue({});
    });

    it("starts the catalogue through the shared memo with the institute and the root tag, and loads the page's code", async () => {
        (await load())("inst-1");
        await settle();
        expect(memo).toHaveBeenCalledTimes(1);
        expect(memo).toHaveBeenCalledWith("inst-1", "home");
        // The first import of the mocked page module in this file is the one above (vitest keeps a
        // mock factory's result across registry resets), so this is the only place it can show.
        expect(pageLoaded).toHaveBeenCalledTimes(1);
    });

    it("does nothing without an institute", async () => {
        const warmRootSite = await load();
        warmRootSite(null);
        warmRootSite(undefined);
        warmRootSite("");
        await settle();
        expect(memo).not.toHaveBeenCalled();
    });

    it("does nothing for a host with no root catalogue", async () => {
        tag.value = null;
        (await load())("inst-1");
        await settle();
        expect(memo).not.toHaveBeenCalled();
    });

    it("swallows a failing catalogue request (the page then fetches it as it always did)", async () => {
        memo.mockRejectedValue(new Error("offline"));
        const unhandled = vi.fn();
        process.on("unhandledRejection", unhandled);
        const warmRootSite = await load();
        expect(() => warmRootSite("inst-1")).not.toThrow();
        await settle();
        await settle();
        process.off("unhandledRejection", unhandled);
        expect(unhandled).not.toHaveBeenCalled();
    });
});
