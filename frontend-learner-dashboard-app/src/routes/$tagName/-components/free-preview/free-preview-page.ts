import type { CourseCatalogueData } from "../../-types/course-catalogue-types";
import { FREE_LESSONS_ROUTE } from "./free-preview-api";

const clean = (v: unknown) => (typeof v === "string" ? v.trim().replace(/^\/+|\/+$/g, "").toLowerCase() : "");

/**
 * Every site answers on "/free-lessons" without the admin building a page. A
 * page the admin did build at that address is kept as it is.
 */
export const withFreeLessonsPage = (data: CourseCatalogueData): CourseCatalogueData => {
  if (!Array.isArray(data?.pages)) return data;
  const taken = data.pages.some((p) => clean(p?.route) === FREE_LESSONS_ROUTE || clean(p?.id) === FREE_LESSONS_ROUTE);
  if (taken) return data;
  const page = {
    id: FREE_LESSONS_ROUTE,
    route: FREE_LESSONS_ROUTE,
    title: "Free lessons",
    components: [{ id: "free-lessons-1", type: "freeLessons", enabled: true, props: {} }],
  } as unknown as CourseCatalogueData["pages"][number];
  return { ...data, pages: [...data.pages, page] };
};

/** "#free=<lesson id>" on a course page opens that lesson (shared links). */
export const lessonIdFromHash = (hash: string): string | null => /^#free=([\w-]{1,64})$/.exec(hash)?.[1] ?? null;

export const lessonHash = (slideId: string) => `#free=${slideId}`;
