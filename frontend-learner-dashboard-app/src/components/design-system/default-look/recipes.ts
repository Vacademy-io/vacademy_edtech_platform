/**
 * Default look: the few class recipes its screens share.
 *
 * The default look is what a learner sees when the institute has picked no
 * skin. Every skin is drawn over the same base classes, so the default look's
 * own finish is written as `dflt:` classes beside them (tailwind.config.js). A
 * `dflt:` class only ever adds: every skin keeps exactly what it had.
 *
 * The look: white cards on a soft canvas (styles/default-theme.css), bold
 * titles, and the institute's colour as the accent, on icons, bars and the one
 * primary action. Labels stay in ink, so a pale brand colour is still readable.
 */

/**
 * Page-level tabs: one segmented control, the open tab a white pill on a muted
 * track with its icon in the institute's colour. For a shadcn TabsList /
 * TabsTrigger pair. The recipe sets no width or display: a track that should
 * be only as wide as its tabs adds `dflt:inline-flex dflt:w-fit`.
 */
export const DFLT_TABS_LIST =
  "dflt:h-auto dflt:max-w-full dflt:items-center dflt:gap-1 dflt:overflow-x-auto dflt:rounded-xl dflt:border-0 dflt:bg-muted dflt:p-1 dflt:shadow-none";
export const DFLT_TAB =
  "dflt:mb-0 dflt:rounded-lg dflt:border-0 dflt:bg-transparent dflt:px-3.5 dflt:py-1.5 dflt:text-sm dflt:font-semibold dflt:text-muted-foreground dflt:shadow-none dflt:hover:text-foreground dflt:data-[state=active]:bg-card dflt:data-[state=active]:text-foreground dflt:data-[state=active]:rounded-lg dflt:data-[state=active]:border-b-0 dflt:data-[state=active]:shadow-sm dflt:data-[state=active]:[&_svg]:text-primary-500";
/** The small count beside a tab label. */
export const DFLT_TAB_COUNT =
  "dflt:h-5 dflt:min-w-5 dflt:rounded-full dflt:bg-primary-50 dflt:px-1.5 dflt:text-xs dflt:font-semibold dflt:tabular-nums dflt:text-foreground";

/**
 * The icon of an empty or unavailable state that a screen draws by hand (not
 * through the shared EmptyState): the same tinted disc EmptyState uses, put on
 * the icon itself, so the other skins get no extra wrapper. An <svg> takes a
 * background and padding like any box, and a CSS size beats the width/height
 * attributes Phosphor writes from its `size` prop.
 */
export const DFLT_EMPTY_ICON =
  "dflt:size-14 dflt:rounded-full dflt:bg-primary-50 dflt:p-3.5 dflt:text-primary-500";
