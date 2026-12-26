/**
 * What a session recording sent with an error report may hold.
 *
 * The admin app shows names, contact details, marks, fees and login details.
 * A recording keeps the layout of the screen, so a bug can be followed, and
 * none of that content: text is replaced by placeholders, typed values are
 * hidden, and pictures, video and audio are left out.
 *
 * Keep all three on. A single element that is safe to read can opt in with
 * the `data-sentry-unmask` attribute.
 */
export const REPLAY_PRIVACY = {
    maskAllText: true,
    maskAllInputs: true,
    blockAllMedia: true,
} as const;
