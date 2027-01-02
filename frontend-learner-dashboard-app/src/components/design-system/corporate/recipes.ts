/**
 * Corporate skin: the few class recipes its screens share.
 *
 * Corporate wears the default screens, so its own look is written as `corp:`
 * classes (html.ui-corporate &) beside the default ones. A `corp:` class only
 * ever adds: every other skin keeps exactly what it had.
 *
 * The look: white cards on a cool canvas, one quiet edge and a contact shadow,
 * sentence-case labels, semibold (never bold) titles, the institute's colour
 * on the one primary action and on figures that carry progress.
 */

/** A card that sits straight on the canvas. */
export const CORP_CARD =
  "corp:rounded-xl corp:border corp:border-border corp:bg-card corp:shadow-xs";

/** The title of a card. */
export const CORP_CARD_TITLE =
  "corp:text-base corp:font-semibold corp:normal-case corp:leading-snug corp:tracking-normal corp:text-foreground";

/** The line under a card title, and any secondary line. */
export const CORP_MUTED = "corp:text-caption corp:font-normal corp:text-muted-foreground";

/** A label above a figure or a block: sentence case, never tracked capitals. */
export const CORP_LABEL =
  "corp:text-caption corp:font-medium corp:normal-case corp:tracking-normal corp:text-muted-foreground";

/** The small square an icon sits in: neutral, so colour is left to mean something. */
export const CORP_ICON_TILE =
  "corp:rounded-lg corp:bg-muted corp:text-muted-foreground corp:ring-0";

/** Rows of one list inside a card: divided, not boxed. */
export const CORP_LIST = "corp:space-y-0 corp:divide-y corp:divide-border";
export const CORP_LIST_ROW =
  "corp:rounded-none corp:border-0 corp:bg-transparent corp:px-0 corp:py-3 corp:shadow-none first:corp:pt-0 last:corp:pb-0";

/** A quiet text link in a card header ("View all"). */
export const CORP_LINK =
  "corp:h-auto corp:rounded-md corp:px-2 corp:py-1 corp:text-caption corp:font-medium corp:normal-case corp:tracking-normal corp:text-primary corp:hover:bg-primary/5";

/** A neutral chip (a level, a duration, a count). */
export const CORP_CHIP =
  "corp:rounded-md corp:border corp:border-border corp:bg-card corp:px-2 corp:py-0.5 corp:text-caption corp:font-medium corp:normal-case corp:tracking-normal corp:text-muted-foreground";

/** A thin progress track and its fill. */
export const CORP_TRACK = "corp:h-1.5 corp:rounded-full corp:bg-muted";

/**
 * Page-level tabs: a row of labels on the canvas, the open one underlined in
 * the institute's colour. For a shadcn TabsList / TabsTrigger pair. The list
 * does not set its own width: add `corp:w-full` where the rule should span
 * the page.
 */
export const CORP_TABS_LIST =
  "corp:flex corp:h-auto corp:items-end corp:justify-start corp:gap-6 corp:overflow-x-auto corp:rounded-none corp:border-b corp:border-border corp:bg-transparent corp:p-0";
export const CORP_TAB =
  "corp:-mb-px corp:flex-none corp:rounded-none corp:border-b-2 corp:border-transparent corp:bg-transparent corp:px-0.5 corp:pb-2.5 corp:pt-1 corp:text-sm corp:font-medium corp:normal-case corp:tracking-normal corp:text-muted-foreground corp:shadow-none corp:hover:text-foreground corp:data-[state=active]:border-primary corp:data-[state=active]:bg-transparent corp:data-[state=active]:font-medium corp:data-[state=active]:text-foreground corp:data-[state=active]:shadow-none";
/** The small count beside a tab label. */
export const CORP_TAB_COUNT =
  "corp:h-5 corp:min-w-5 corp:rounded-md corp:bg-muted corp:px-1.5 corp:text-xs corp:font-medium corp:tabular-nums corp:text-muted-foreground";
