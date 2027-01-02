/** Height of the top bar: one row, two on a phone. Defined in `index.css`. */
export const STAGE_TOP = 'var(--stage-bar)';

/**
 * The dark bars around a presented slide (top bar, slide controls, answers) share one look, so
 * a teacher finds every control in the same shape.
 */
export const STAGE_BUTTON =
    'h-9 gap-1.5 rounded-lg px-2 sm:px-3 text-body font-medium text-white hover:bg-white/15 hover:text-white focus-visible:ring-white/60 disabled:text-white/50';

/** The panel this button opens is open. */
export const STAGE_BUTTON_ON = 'bg-white/20';

export const STAGE_ICON_BUTTON =
    'size-10 rounded-lg text-white hover:bg-white/15 hover:text-white focus-visible:ring-white/60 disabled:text-white/40';

/** A bar that floats over the slide. */
export const STAGE_BAR = 'rounded-xl border border-white/10 bg-neutral-900 text-white shadow-lg';
