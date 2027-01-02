/**
 * Sidebar tabs whose pages were deleted. Institutes may still have them saved
 * (the old Planning menu, removed 2026-12-14), so they are dropped instead of
 * showing a link to a page that no longer exists.
 */
const REMOVED_SIDEBAR_TAB_IDS = new Set<string>(["planning"]);

export function isLiveSidebarTab(tab: { id: string }): boolean {
  return !REMOVED_SIDEBAR_TAB_IDS.has(tab.id);
}
