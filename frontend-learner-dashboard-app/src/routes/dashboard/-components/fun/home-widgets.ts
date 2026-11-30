/**
 * A theme changes how the home looks, never what is on it: the home builder (or
 * the institute's widget switches) decides which widgets a learner sees. Every
 * switched-on widget shows on the Fun home. Most show as the standard widget,
 * styled by the Fun look.
 *
 * These four are the exception only in HOW they show: the Fun home draws each one
 * as its own card, so the standard widget is not mounted a second time. The Fun
 * cards follow the same switches (switch one off and its card goes too).
 */
export const FUN_DRAWS_OWN_CARD: ReadonlySet<string> = new Set([
  "todayTasks", // the goal card opens the same task runner
  "upcomingLiveClasses", // the live card above the hero and the class Today card
  "statsRow", // the tests Today card and the course tiles
  "gamification", // the streak pill and the goal ring
]);

/** False only for a widget the Fun home draws as its own card instead. */
export function funHomeKeeps(widgetId: string): boolean {
  return !FUN_DRAWS_OWN_CARD.has(widgetId);
}
