/**
 * The avatar SDK (@spatius/avatarkit) is one per page and is started in one of
 * two modes: `direct` (the one-to-one tutor) or `rtc` (an AI class). Whether it
 * can change mode inside a page load is not known, so it never does: the page
 * is loaded again instead, at most once in a while.
 */
export type AvatarSdkMode = "direct" | "rtc";

const RELOADED_KEY = "avatar-sdk-mode-reloaded-at";
/** A second reload this soon would be a loop: go without the face instead. */
const NO_LOOP_MS = 30_000;

let mode: AvatarSdkMode | null = null;

/** The page has already started the SDK in the other mode. */
export const avatarSdkModeClashes = (wanted: AvatarSdkMode): boolean => mode !== null && mode !== wanted;

/**
 * Call before starting the SDK (or on opening a screen that will).
 * `ok`: go ahead. `reloading`: the page is being loaded again, do nothing more.
 * `blocked`: it was reloaded a moment ago and clashes again: do without the face.
 */
export function claimAvatarSdkMode(
  wanted: AvatarSdkMode, reload: () => void = () => window.location.reload(),
): "ok" | "reloading" | "blocked" {
  const free = freeAvatarSdkMode(wanted, reload);
  if (free === "ok") mode = wanted;
  return free;
}

/** The same check and reload, without starting anything: `ok` leaves the mode open. */
export function freeAvatarSdkMode(
  wanted: AvatarSdkMode, reload: () => void = () => window.location.reload(),
): "ok" | "reloading" | "blocked" {
  if (!avatarSdkModeClashes(wanted)) return "ok";
  try {
    const last = Number(sessionStorage.getItem(RELOADED_KEY));
    if (last && Math.abs(Date.now() - last) < NO_LOOP_MS) return "blocked";
    sessionStorage.setItem(RELOADED_KEY, String(Date.now()));
  } catch {
    return "blocked"; // no storage: a loop could not be told apart
  }
  reload();
  return "reloading";
}
