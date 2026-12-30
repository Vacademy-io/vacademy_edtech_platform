/**
 * How the catalogue's lead form (`globalSettings.leadCollection`) is offered.
 *
 * `showOn`: when the form opens by itself.
 * - `"site"` (the default, and any unknown value): as it always has. The
 *   catalogue and sub pages open it (at once when mandatory, else after some
 *   scrolling) and a course page opens it two seconds after loading.
 * - `"course"`: only a course page opens it, as soon as the course is shown.
 *   Visitors browse the catalogue freely and give their details on the course
 *   they open, before they can enrol; the lead carries that course.
 * - `"never"`: it never opens by itself (use with `courseButton`).
 *
 * `courseButton`: an extra button on a paid course page.
 * - `"none"` (the default, and any unknown value): no extra button.
 * - `"beforeBuy"`: the buy button reads "More Details" and opens the form
 *   until the visitor has given their details; then it buys as usual.
 * - `"besideBuy"`: an "Enquire Now" button next to the buy button.
 * `courseButtonLabel` overrides the button's text.
 *
 * One submit is remembered for the site in this browser, so the form is not
 * asked for again. Not covered: a site-cart store (its own Add to cart / Buy
 * now buttons) and a course that redirects to its own site page.
 *
 * `mandatory` blocks closing only for a form that opened by itself: with
 * "course" or "never", a form the visitor opens from a button can be closed.
 */
export type LeadFormShowOn = "site" | "course" | "never";

export function leadFormShowOn(
  settings: { showOn?: unknown } | null | undefined,
): LeadFormShowOn {
  const v = settings?.showOn;
  return v === "course" || v === "never" ? v : "site";
}

export type LeadCourseButton = "none" | "beforeBuy" | "besideBuy";

export function leadCourseButton(
  settings: { courseButton?: unknown } | null | undefined,
): LeadCourseButton {
  const v = settings?.courseButton;
  return v === "beforeBuy" || v === "besideBuy" ? v : "none";
}

/** Whether the catalogue and sub pages may hold a visitor in the form (old "mandatory"). */
export function leadFormBlocksSitePages(
  settings: { mandatory?: unknown; showOn?: unknown } | null | undefined,
): boolean {
  return settings?.mandatory === true && leadFormShowOn(settings) === "site";
}

/** Whether the site uses showOn / courseButton, so every submit must be remembered. */
export function leadFormUsesCourseOptions(
  settings: { showOn?: unknown; courseButton?: unknown } | null | undefined,
): boolean {
  return leadFormShowOn(settings) !== "site" || leadCourseButton(settings) !== "none";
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
