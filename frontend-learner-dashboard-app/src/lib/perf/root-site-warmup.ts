import { getCachedRootCatalogueTag } from "@/services/domain-routing";

/**
 * Starts, early, the two things a root-mounted site's home page waits for: the code of the
 * catalogue page (`CourseCataloguePage`, a lazy chunk) and the catalogue's own JSON.
 *
 * Without this the visit is a chain: look up the domain -> load the route -> render -> fetch
 * the page's chunk -> render -> fetch the catalogue. Each hop waits for the one before even
 * though none of them needs its result. Called from the root route's `beforeLoad`, as soon as
 * the institute is known, they run side by side with the route and with each other.
 *
 * Nothing here changes what is loaded, only when it starts:
 * - the chunk is the same dynamic import the page already uses (the browser keeps one copy);
 * - the catalogue goes through `getCourseCatalogueByTagMemo`, the in-flight memo the page
 *   itself calls with the same (institute, tag), so the page joins this request instead of
 *   making a second one.
 * Both are fire-and-forget and swallow errors: if either fails, the page does exactly what it
 * did before this existed.
 */
export const warmRootSite = (instituteId: string | null | undefined): void => {
    try {
        const tag = getCachedRootCatalogueTag();
        if (!instituteId || !tag) return;

        void import("@/routes/$tagName/-components/CourseCataloguePage").catch(() => {});
        void import("@/routes/$tagName/-services/course-catalogue-service")
            .then((m) => m.CourseCatalogueService.getCourseCatalogueByTagMemo(instituteId, tag))
            .catch(() => {});
    } catch {
        // Warm-up only.
    }
};
