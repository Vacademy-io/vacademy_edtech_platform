/**
 * When the catalogue's lead form (`globalSettings.leadCollection`) opens by itself.
 *
 * - `"site"` (the default, and any unknown value): as it always has. The
 *   catalogue and sub pages open it (at once when mandatory, else after some
 *   scrolling) and a course page opens it two seconds after loading.
 * - `"course"`: only a course page opens it, as soon as the course is shown.
 *   Visitors browse the catalogue freely and give their details on the course
 *   they open, before they can enrol; the lead carries that course.
 *
 * Either way one submit is remembered for the site in this browser, so the form
 * is not asked for again.
 */
export type LeadFormShowOn = "site" | "course";

export function leadFormShowOn(
  settings: { showOn?: unknown } | null | undefined,
): LeadFormShowOn {
  return settings?.showOn === "course" ? "course" : "site";
}

/** The localStorage key every catalogue page reads to skip the form. */
export function leadFormSubmittedKey(
  instituteId: string | null | undefined,
  tagName: string | null | undefined,
): string {
  return `leadCollectionSubmitted_${instituteId}_${tagName}`;
}

export function hasSubmittedLeadForm(
  instituteId: string | null | undefined,
  tagName: string | null | undefined,
): boolean {
  try {
    return localStorage.getItem(leadFormSubmittedKey(instituteId, tagName)) === "true";
  } catch {
    return false;
  }
}

export function rememberLeadFormSubmitted(
  instituteId: string | null | undefined,
  tagName: string | null | undefined,
): void {
  try {
    localStorage.setItem(leadFormSubmittedKey(instituteId, tagName), "true");
  } catch {
    // storage unavailable (private mode): the form may be asked for again
  }
}
