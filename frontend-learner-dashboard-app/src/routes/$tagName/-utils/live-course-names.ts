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
 */

const HOOK = '[data-vacademy="course-name"]';
const HOOK_IN_MARKUP = /data-vacademy\s*=\s*["']?course-name\b/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface CourseNameRow {
  id?: string | null;
  package_id?: string | null;
  package_name?: string | null;
}

/** Whether the markup marks any course name (only then is the course list read). */
export const hasCourseNameHooks = (html: string | null | undefined): boolean => HOOK_IN_MARKUP.test(html || "");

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

/** Puts the current name into every marked course name under root. */
export const applyLiveCourseNames = (root: ParentNode, names: Map<string, string> | null | undefined): void => {
  if (!names?.size) return;
  root.querySelectorAll<HTMLElement>(HOOK).forEach((el) => {
    const own = el.getAttribute("data-course");
    const id = own ? own.toLowerCase() : courseIdOfLink(el.closest("a[href]")?.getAttribute("href"));
    const name = id ? names.get(id) : undefined;
    if (name && el.textContent !== name) el.textContent = name;
  });
};
