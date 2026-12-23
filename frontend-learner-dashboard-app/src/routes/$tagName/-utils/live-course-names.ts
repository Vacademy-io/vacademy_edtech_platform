/**
 * Live course names for course cards written as custom HTML (htmlBlock).
 *
 * Such a card holds the course name as plain text, so a course renamed in the
 * admin kept its old name on the card while its course page showed the new one.
 * The author marks the name, inside a link to the course:
 *
 *   <a href="/site/<courseId>?…"><p data-vacademy="course-name">Course name</p></a>
 *
 * (or names the course on the element itself with data-course="<courseId>"),
 * and the page puts the course's current name there, read from the site's
 * course list. The written text stays until that list loads, and stays for good
 * when the course is not in it (another institute's course, an outside link).
 *
 * Card images work the same way: the author marks the course's preview image
 *
 *   <img src="<cover url>" data-vacademy="course-image" data-media="<fileId>">
 *
 * and when the course's preview image is no longer that file, the page loads
 * the current one. data-media is the file the written src shows, so a card
 * that is up to date costs no request.
 */

const HOOK = '[data-vacademy="course-name"]';
const HOOK_IN_MARKUP = /data-vacademy\s*=\s*["']?course-name\b/;
const IMAGE_HOOK = 'img[data-vacademy="course-image"]';
const IMAGE_HOOK_IN_MARKUP = /data-vacademy\s*=\s*["']?course-image\b/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface CourseNameRow {
  id?: string | null;
  package_id?: string | null;
  package_name?: string | null;
  course_preview_image_media_id?: string | null;
}

/** Whether the markup marks any course name (only then is the course list read). */
export const hasCourseNameHooks = (html: string | null | undefined): boolean => HOOK_IN_MARKUP.test(html || "");

/** Whether the markup marks any course image. */
export const hasCourseImageHooks = (html: string | null | undefined): boolean =>
  IMAGE_HOOK_IN_MARKUP.test(html || "");

/** The course id a card link points at: the last path segment, when it is an id. */
export const courseIdOfLink = (href: string | null | undefined): string | null => {
  const path = (href || "").split(/[?#]/)[0] || "";
  const last = path.split("/").filter(Boolean).pop() || "";
  return UUID.test(last) ? last.toLowerCase() : null;
};

/** Course id → current name, from the site's course list (one row per listed version). */
export const courseNameMap = (rows: CourseNameRow[] | null | undefined): Map<string, string> => {
  const names = new Map<string, string>();
  for (const row of rows || []) {
    const id = (row?.id || row?.package_id || "").toLowerCase();
    const name = (row?.package_name || "").trim();
    if (id && name && !names.has(id)) names.set(id, name);
  }
  return names;
};

/** Course id → current preview image file id, from the site's course list. */
export const courseImageMap = (rows: CourseNameRow[] | null | undefined): Map<string, string> => {
  const images = new Map<string, string>();
  for (const row of rows || []) {
    const id = (row?.id || row?.package_id || "").toLowerCase();
    const media = (row?.course_preview_image_media_id || "").trim();
    if (id && media && !images.has(id)) images.set(id, media);
  }
  return images;
};

const courseIdOf = (el: Element): string | null => {
  const own = el.getAttribute("data-course");
  return own ? own.toLowerCase() : courseIdOfLink(el.closest("a[href]")?.getAttribute("href"));
};

/**
 * Loads the current preview image into every marked course image under scope
 * whose written file (data-media) is not the course's file now. When the URL
 * arrives, every marked image of that file under `root` (default: scope) gets
 * it, so copies made meanwhile (search results) follow too.
 */
export const applyLiveCourseImages = (
  scope: ParentNode,
  images: Map<string, string> | null | undefined,
  resolveUrl: (fileId: string) => Promise<string>,
  root: ParentNode = scope,
): void => {
  if (!images?.size) return;
  scope.querySelectorAll<HTMLImageElement>(IMAGE_HOOK).forEach((img) => {
    const id = courseIdOf(img);
    const media = id ? images.get(id) : undefined;
    if (!media || img.getAttribute("data-media") === media) return;
    img.setAttribute("data-media", media);
    resolveUrl(media)
      .then((url) => {
        if (!url) return;
        const targets = new Set<HTMLImageElement>([img]);
        root.querySelectorAll<HTMLImageElement>(IMAGE_HOOK).forEach((el) => {
          if (el.getAttribute("data-media") === media) targets.add(el);
        });
        targets.forEach((el) => {
          if (el.getAttribute("data-media") === media && el.getAttribute("src") !== url) el.setAttribute("src", url);
        });
      })
      .catch(() => {});
  });
};

/** Puts the current name into every marked course name under root. */
export const applyLiveCourseNames = (root: ParentNode, names: Map<string, string> | null | undefined): void => {
  if (!names?.size) return;
  root.querySelectorAll<HTMLElement>(HOOK).forEach((el) => {
    const id = courseIdOf(el);
    const name = id ? names.get(id) : undefined;
    if (name && el.textContent !== name) el.textContent = name;
  });
};
