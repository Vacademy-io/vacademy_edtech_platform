// Tailwind config for the Vacademy Classroom panel bundle (vite.panel.config.ts).
// Same jiti-loaded CommonJS-in-.mjs style as tailwind.config.mjs: it reuses the
// admin theme and narrows `content` to what the panel graph renders, so
// dist-panel CSS stays small.
//
// 10-foot type scale (review finding ux10ft-1): the admin type tokens (text-h1 …
// text-caption, 2xs, *-semibold) are fixed px, so html.panel-root's larger root
// font-size (panel.css) grew boxes but not text. Here every px size / line-height
// of those tokens is re-expressed in rem (px / 16) with the same weights: at the
// default 16px root (Android TV 960x540) text renders exactly as before, and on
// big panels it scales with the boxes. The admin config itself is untouched.
const base = require('./tailwind.config.mjs');

const PX = /^(-?\d+(?:\.\d+)?)px$/;
function toRem(value) {
    if (typeof value !== 'string') return value;
    const match = PX.exec(value.trim());
    if (!match) return value;
    return `${Number(match[1]) / 16}rem`;
}

function remFontSize(entry) {
    if (Array.isArray(entry)) {
        const [size, options] = entry;
        if (options && typeof options === 'object') {
            return [toRem(size), { ...options, lineHeight: toRem(options.lineHeight) }];
        }
        return [toRem(size), options === undefined ? undefined : toRem(options)].filter(
            (part) => part !== undefined
        );
    }
    return toRem(entry);
}

// The admin pages are read at a desk and use smaller headings since the new look. From across a
// room the panel keeps the larger steps.
const PANEL_STEPS = {
    h1: ['30px', '38px'],
    h2: ['24px', '32px'],
    h3: ['20px', '28px'],
    title: ['18px', '26px'],
    subtitle: ['16px', '24px'],
};
function panelStep(name, entry) {
    const step = PANEL_STEPS[name.replace('-semibold', '')];
    return step ? [step[0], { ...entry[1], lineHeight: step[1] }] : entry;
}

const baseTheme = base.theme || {};
const baseExtend = baseTheme.extend || {};
const baseFontSize = baseExtend.fontSize || {};
const panelFontSize = Object.fromEntries(
    Object.entries(baseFontSize).map(([name, entry]) => [name, remFontSize(panelStep(name, entry))])
);

/** @type {import('tailwindcss').Config} */
module.exports = {
    ...base,
    theme: {
        ...baseTheme,
        extend: {
            ...baseExtend,
            fontSize: panelFontSize,
        },
    },
    safelist: [],
    content: [
        './src/panel/**/*.{ts,tsx}',
        './src/components/ui/**/*.{ts,tsx}',
        './src/components/design-system/{button,input,dialog,dropdown,select-field,status-chips,my-label,meter,empty-state,segmented}.tsx',
        './src/components/common/slides/components/{ResponseOverlay,LeaderboardModal,ResponseDistributionModal,WordCloudModal,SessionLeaderboardModal,ClassicRanking}.tsx',
        './src/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/{deck-player,file-video-player}.tsx',
        './src/providers/theme/**/*.tsx',
        // Game Show stage + options shared with the web presenter
        './src/components/common/slides/game-show/**/*.{ts,tsx}',
        './src/components/common/slides/game-theme/**/*.{ts,tsx}',
    ],
};
