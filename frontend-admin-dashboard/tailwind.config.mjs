const flowbiteReact = require("flowbite-react/plugin/tailwindcss");

// One palette for the whole product. Every Tailwind colour family reads a CSS
// variable (src/styles/look.css), so bg-emerald-50 is the house green and
// text-gray-500 the house ink wherever they are written. Previews of the learner
// site put the stock values back (src/styles/learner-true.css).
const SHADES = [50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 950];
const shades = (family) =>
    Object.fromEntries(SHADES.map((s) => [s, `hsl(var(--c-${family}-${s}) / <alpha-value>)`]));
const GREYS = ['neutral', 'gray', 'slate', 'zinc', 'stone'];
const HUES = [
    'red', 'rose', 'pink', 'orange', 'amber', 'yellow', 'lime', 'green', 'emerald',
    'teal', 'cyan', 'sky', 'blue', 'indigo', 'violet', 'purple', 'fuchsia',
];
const PALETTE = Object.fromEntries([...GREYS, ...HUES].map((f) => [f, shades(f)]));

// Text needs more depth than a fill of the same step. These steps, used as text,
// read the darker "ink" of the same colour so they pass 4.5:1 on white.
const TEXT_COLOURS = {
    ...Object.fromEntries(GREYS.map((f) => [f, { 400: 'hsl(var(--ink-faint) / <alpha-value>)' }])),
    primary: {
        DEFAULT: 'hsl(var(--primary-ink))',
        400: 'hsl(var(--primary-ink))',
        500: 'hsl(var(--primary-ink))',
    },
    danger: { 500: 'hsl(var(--danger-600))' },
    success: { 500: 'hsl(var(--success-600))' },
    warning: { 500: 'hsl(var(--warning-600))' },
    info: { 500: 'hsl(var(--info-600))' },
};

/** @type {import('tailwindcss').Config} */
module.exports = {
    darkMode: ['class'],
    // Catalogue type-scale utilities live in catalogue-tokens.css @layer
    // utilities (byte-synced with the learner app); safelist so the canvas
    // emits them even when no admin source file references the literals.
    safelist: ['catalogue-display', 'catalogue-h1', 'catalogue-h2', 'catalogue-h3', 'catalogue-lead', 'catalogue-card-glass', 'catalogue-card-gradient-border', 'catalogue-card-tinted', 'catalogue-text-gradient', 'catalogue-eyebrow', 'catalogue-marquee-nopause', 'catalogue-carousel-bleed', 'catalogue-no-scrollbar', 'catalogue-hairline-grid', 'catalogue-block-anchor', 'catalogue-measure-start'],
    content: [
        './pages/**/*.{ts,tsx}',
        './components/**/*.{ts,tsx}',
        './app/**/*.{ts,tsx}',
        './src/**/*.{ts,tsx}',
        ".flowbite-react/class-list.json",
        ".flowbite-react\\class-list.json"
    ],
    prefix: '',
    theme: {
        container: {
            center: true,
            padding: '2rem',
            screens: {
                '2xl': '1400px',
            },
        },
        extend: {
            zIndex: {
                'popover-above-modal': '1200',
                // For popovers/menus inside the few dialogs that stack at 10000
                // (edit course, image cropper). The 1200 tier is not enough there.
                'popover-above-top-modal': '10001',
            },
            height: {
                // AI intake chat surface inside the create-page dialog — a
                // named token because the design system bans arbitrary values.
                'dialog-chat': 'min(65vh, 42rem)',
                // Sandboxed live previews of the public audience form. Named for
                // the same reason: the inline one sits beside the controls, the
                // dialog one is the "show me properly" view.
                'preview-inline': '22rem',
                'preview-dialog': 'min(72vh, 44rem)',
                // Full-height document dialogs (the answer-sheet viewer): a
                // fixed height, not just a cap, so the PDF viewer inside has
                // something to fill. Mirrors maxHeight.dialog-tall.
                'dialog-tall': 'min(88vh, 56rem)',
                // Code editor inside a scrolling dialog (blog post Custom HTML):
                // sized to the screen so its bottom edge is always reachable.
                'code-editor': 'min(65vh, 48rem)',
            },
            maxHeight: {
                // Tall dialogs that scroll their own body (section-variant
                // previews). Named for the same reason as dialog-chat above.
                'dialog-tall': 'min(88vh, 56rem)',
                // A file / row list inside a dialog: scrolls itself so a
                // 200-file upload never pushes the dialog's buttons off-screen.
                'list-md': '16rem',
                // The scroll box of a data table (MyTable): the header stays put
                // while up to 70% of the viewport of rows scrolls under it.
                'table-scroll': '70vh',
            },
            width: {
                // DialogContent's base class is `w-[400px] max-w-[90vw]` — a
                // FIXED width. Passing max-w-* therefore does nothing: it raises
                // a ceiling the dialog never reaches. These override the width
                // itself (tailwind-merge replaces w-[400px]) and fold the
                // small-screen guard into the same min(), so no second class is
                // needed and nothing is left as an arbitrary value.
                // Full width of the page beside the assistant panel (--assistant-room is 0
                // when it is closed). MyDialog uses this instead of w-full so its own
                // max-w-* still applies; capping max-width globally overrode every one.
                'dialog-fit': 'min(100%, calc(100vw - var(--assistant-room, 0px) - 2rem))',
                'dialog-md': 'min(92vw, 42rem)',
                'dialog-lg': 'min(92vw, 48rem)',
                'dialog-xl': 'min(94vw, 64rem)',
                // The internal sidebar shell: the desktop panel and the drawer
                // it becomes on mobile. Named because several places (the
                // slides footer bar among them) have to match the panel exactly
                // — guessing the width is what made that footer misalign.
                'internal-sidebar': '307px',
                'internal-sidebar-drawer': '280px',
            },
            minWidth: {
                // Floors for the slide-type dialogs in the slides sidebar. These
                // are minimums, unlike the width.dialog-* tokens above which are
                // viewport-capped fixed widths — hence the separate names.
                'slide-dialog-sm': '25rem',
                'slide-dialog-md': '31.25rem',
                'slide-dialog-lg': '32.5rem',
                // A data table inside an overflow-x-auto wrapper: below this it
                // scrolls sideways instead of crushing its columns on a phone.
                'table-sm': '40rem',
            },
            minHeight: {
                // Floor for the multi-step send/compose dialogs, whose steps
                // differ wildly in height. Without it the panel is only as tall
                // as a closed template picker, so opening the list or moving to
                // the message preview makes the whole dialog jump. Always below
                // maxHeight.dialog-tall, at every viewport.
                'dialog-md': 'min(80vh, 40rem)',
            },
            fontFamily: {
                // --app-font-family is the house stack (look.css); theme-provider.tsx
                // replaces it with the institute's own font when one is saved, so
                // `font-sans` and `font-app` both follow the institute everywhere,
                // portals included.
                sans: ['var(--app-font-family, "Plus Jakarta Sans")', 'Plus Jakarta Sans', 'sans-serif'],
                app: ['var(--app-font-family, "Plus Jakarta Sans")', 'Plus Jakarta Sans', 'sans-serif'],
                // The AI checker's handwriting faces (ai_service copy_check/fonts),
                // for the pen preview in PenStylePicker. Kalam comes from index.html;
                // the picker loads the other two when it opens.
                'hand-kalam': ['Kalam', 'cursive'],
                'hand-patrick': ['"Patrick Hand"', 'cursive'],
                'hand-architects': ['"Architects Daughter"', 'cursive'],
                'hand-dawning': ['"Dawning of a New Day"', 'cursive'],
                'hand-covered': ['"Covered By Your Grace"', 'cursive'],
                'hand-rainbow': ['"Over the Rainbow"', 'cursive'],
                'hand-caveat': ['Caveat', 'cursive'],
                'hand-cedarville': ['"Cedarville Cursive"', 'cursive'],
            },
            // One scale under two sets of names: text-sm is text-body, text-xl is
            // text-h3, and so on (sizes in look.css). Titles carry their weight and
            // tracking, so a heading needs no extra classes.
            fontSize: {
                xs: ['var(--fs-xs)', { lineHeight: 'var(--lh-xs)' }],
                sm: ['var(--fs-sm)', { lineHeight: 'var(--lh-sm)' }],
                base: ['var(--fs-base)', { lineHeight: 'var(--lh-base)' }],
                lg: ['var(--fs-lg)', { lineHeight: 'var(--lh-lg)', letterSpacing: 'var(--track-title)' }],
                xl: ['var(--fs-xl)', { lineHeight: 'var(--lh-xl)', letterSpacing: 'var(--track-title)' }],
                '2xl': ['var(--fs-2xl)', { lineHeight: 'var(--lh-2xl)', letterSpacing: 'var(--track-head)' }],
                '3xl': ['var(--fs-3xl)', { lineHeight: 'var(--lh-3xl)', letterSpacing: 'var(--track-head)' }],
                // The one big number a dashboard opens with. At most once on a page.
                display: ['40px', { lineHeight: '46px', letterSpacing: '-0.028em', fontWeight: '600' }],
                h1: ['26px', { lineHeight: '34px', letterSpacing: '-0.018em', fontWeight: '600' }],
                h2: ['22px', { lineHeight: '30px', letterSpacing: '-0.018em', fontWeight: '600' }],
                h3: ['18px', { lineHeight: '26px', letterSpacing: '-0.011em', fontWeight: '600' }],
                title: ['16px', { lineHeight: '24px', letterSpacing: '-0.011em', fontWeight: '600' }],
                subtitle: ['15px', { lineHeight: '23px', fontWeight: '400' }],
                body: ['14px', { lineHeight: '22px', fontWeight: '400' }],
                // Menu lines: between body and caption, always medium.
                nav: ['13px', { lineHeight: '18px', fontWeight: '500' }],
                caption: ['12px', { lineHeight: '18px', fontWeight: '400' }],
                '2xs': ['11px', { lineHeight: '15px', fontWeight: '400' }],
                'h1-semibold': ['26px', { lineHeight: '34px', letterSpacing: '-0.018em', fontWeight: '600' }],
                'h2-semibold': ['22px', { lineHeight: '30px', letterSpacing: '-0.018em', fontWeight: '600' }],
                'h3-semibold': ['18px', { lineHeight: '26px', letterSpacing: '-0.011em', fontWeight: '600' }],
            },
            fontWeight: {
                regular: '400',
            },
            boxShadow: {
                button: 'var(--shadow-button)',
                // A hairline around a cell; neighbours share it (StatStrip).
                line: '0 0 0 1px hsl(var(--border))',
                // The line under a row of tabs; the picked tab draws over it.
                baseline: 'inset 0 -1px 0 hsl(var(--border))',
                sm: 'var(--shadow-sm)',
                DEFAULT: 'var(--shadow-base)',
                md: 'var(--shadow-md)',
                lg: 'var(--shadow-lg)',
                xl: 'var(--shadow-xl)',
                '2xl': 'var(--shadow-2xl)',
            },
            textColor: TEXT_COLOURS,
            backgroundColor: {
                // A solid brand fill carries white text, so it is the brand a touch
                // deeper (theme-provider.tsx). Borders, tints and marks keep the
                // exact brand colour.
                primary: { DEFAULT: 'hsl(var(--primary-solid))', 500: 'hsl(var(--primary-solid))' },
                // The exact brand colour as a fill, for marks with no text on them: a bar
                // in a meter, the stroke beside the open menu item.
                mark: 'hsl(var(--primary-500))',
            },
            colors: {
                ...PALETTE,
                desk: 'hsl(var(--desk))',
                control: 'hsl(var(--control))',
        catalogue: {
          "text-primary": "hsl(var(--catalogue-text-primary))",
          "text-secondary": "hsl(var(--catalogue-text-secondary))",
          "text-muted": "hsl(var(--catalogue-text-muted))",
          bg: "hsl(var(--catalogue-bg))",
          // Raised surface (cards, canvas, dialogs) — sits above --catalogue-bg.
          // Mirrors the learner config; the CSS vars already exist in
          // catalogue-tokens.css for both light and dark.
          "bg-elevated": "hsl(var(--catalogue-bg-elevated))",
          "bg-subtle": "hsl(var(--catalogue-bg-subtle))",
          "bg-muted": "hsl(var(--catalogue-bg-muted))",
          "interactive-hover": "hsl(var(--catalogue-interactive-hover))",
          border: "hsl(var(--catalogue-border))",
          "border-subtle": "hsl(var(--catalogue-border-subtle))",
          "border-strong": "hsl(var(--catalogue-border-strong))",
          "brand-ink": "hsl(var(--catalogue-brand-ink))",
        },
                border: 'hsl(var(--border))',
                input: 'hsl(var(--input))',
                ring: 'hsl(var(--ring))',
                background: 'hsl(var(--background))',
                foreground: 'hsl(var(--foreground))',
                sidebar: {
                    background: `hsl(var(--sidebar-background))`,
                },
                primary: {
                    DEFAULT: 'hsl(var(--primary-500))',
                    50: 'hsl(var(--primary-50))',
                    100: 'hsl(var(--primary-100))',
                    200: 'hsl(var(--primary-200))',
                    300: 'hsl(var(--primary-300))',
                    400: 'hsl(var(--primary-400))',
                    500: 'hsl(var(--primary-500))',
                    600: 'hsl(var(--primary-600))',
                    700: 'hsl(var(--primary-700))',
                    800: 'hsl(var(--primary-800))',
                    900: 'hsl(var(--primary-900))',
                    solid: 'hsl(var(--primary-solid))',
                    'solid-hover': 'hsl(var(--primary-solid-hover))',
                    foreground: 'hsl(var(--primary-foreground))',
                },
                secondary: {
                    DEFAULT: 'hsl(var(--secondary))',
                    foreground: 'hsl(var(--secondary-foreground))',
                },
                nav: {
                    surface: 'hsl(var(--nav-surface) / <alpha-value>)',
                    'surface-hover': 'hsl(var(--nav-surface-hover))',
                    active: 'hsl(var(--nav-active))',
                    'active-text': 'hsl(var(--nav-active-text))',
                    text: 'hsl(var(--nav-text) / <alpha-value>)',
                    mark: 'hsl(var(--nav-mark))',
                },
                'brand-deep': 'hsl(var(--brand-deep))',
                destructive: {
                    DEFAULT: 'hsl(var(--destructive))',
                    foreground: 'hsl(var(--destructive-foreground))',
                },
                muted: {
                    DEFAULT: 'hsl(var(--muted))',
                    foreground: 'hsl(var(--muted-foreground))',
                },
                accent: {
                    DEFAULT: 'hsl(var(--accent))',
                    foreground: 'hsl(var(--accent-foreground))',
                },
                popover: {
                    DEFAULT: 'hsl(var(--popover))',
                    foreground: 'hsl(var(--popover-foreground))',
                },
                card: {
                    DEFAULT: 'hsl(var(--card))',
                    foreground: 'hsl(var(--card-foreground))',
                },
                warning: {
                    50: 'hsl(var(--warning-50))',
                    100: 'hsl(var(--warning-100))',
                    200: 'hsl(var(--warning-200))',
                    300: 'hsl(var(--warning-300))',
                    400: 'hsl(var(--warning-400))',
                    500: 'hsl(var(--warning-500))',
                    600: 'hsl(var(--warning-600))',
                    700: 'hsl(var(--warning-700))',
                },
                success: {
                    50: 'hsl(var(--success-50))',
                    100: 'hsl(var(--success-100))',
                    200: 'hsl(var(--success-200))',
                    300: 'hsl(var(--success-300))',
                    400: 'hsl(var(--success-400))',
                    500: 'hsl(var(--success-500))',
                    600: 'hsl(var(--success-600))',
                    700: 'hsl(var(--success-700))',
                },
                info: {
                    50: 'hsl(var(--info-50))',
                    100: 'hsl(var(--info-100))',
                    200: 'hsl(var(--info-200))',
                    300: 'hsl(var(--info-300))',
                    400: 'hsl(var(--info-400))',
                    500: 'hsl(var(--info-500))',
                    600: 'hsl(var(--info-600))',
                    700: 'hsl(var(--info-700))',
                },
                danger: {
                    50: 'hsl(var(--danger-50))',
                    100: 'hsl(var(--danger-100))',
                    200: 'hsl(var(--danger-200))',
                    300: 'hsl(var(--danger-300))',
                    400: 'hsl(var(--danger-400))',
                    500: 'hsl(var(--danger-500))',
                    600: 'hsl(var(--danger-600))',
                    700: 'hsl(var(--danger-700))',
                },
            },
            // Catalogue design tokens — MUST mirror the learner app's group
            // (frontend-learner-dashboard-app/tailwind.config.js). Without these the
            // editor canvas silently drops every text-catalogue-*/bg-catalogue-* class.
            // Tailwind configs are hand-mirrored, NOT byte-synced.

            borderRadius: {
        "catalogue-xs": "var(--catalogue-radius-xs)",
        "catalogue-sm": "var(--catalogue-radius-sm)",
        "catalogue-md": "var(--catalogue-radius-md)",
        "catalogue-lg": "var(--catalogue-radius-lg)",
        "catalogue-xl": "var(--catalogue-radius-xl)",
        "catalogue-2xl": "var(--catalogue-radius-2xl)",
        "catalogue-full": "var(--catalogue-radius-full)",
                DEFAULT: 'var(--radius-base)',
                xs: 'var(--radius-xs)',
                sm: 'calc(var(--radius) - 4px)',
                md: 'calc(var(--radius) - 2px)',
                lg: 'var(--radius)',
                xl: 'var(--radius-xl)',
                '2xl': 'var(--radius-2xl)',
                '3xl': 'var(--radius-3xl)',
            },
            keyframes: {
                'accordion-down': {
                    from: {
                        height: '0',
                    },
                    to: {
                        height: 'var(--radix-accordion-content-height)',
                    },
                },
                'accordion-up': {
                    from: {
                        height: 'var(--radix-accordion-content-height)',
                    },
                    to: {
                        height: '0',
                    },
                },
                'border-beam': {
                    '100%': {
                        'offset-distance': '100%',
                    },
                },
                'shimmer-slide': {
                    to: {
                        transform: 'translate(calc(100cqw - 100%), 0)',
                    },
                },
                'spin-around': {
                    '0%': {
                        transform: 'translateZ(0) rotate(0)',
                    },
                    '15%, 35%': {
                        transform: 'translateZ(0) rotate(90deg)',
                    },
                    '65%, 85%': {
                        transform: 'translateZ(0) rotate(270deg)',
                    },
                    '100%': {
                        transform: 'translateZ(0) rotate(360deg)',
                    },
                },
            },
            animation: {
                'accordion-down': 'accordion-down 0.2s ease-out',
                'accordion-up': 'accordion-up 0.2s ease-out',
                'border-beam': 'border-beam calc(var(--duration)*1s) infinite linear',
                'shimmer-slide': 'shimmer-slide var(--speed) ease-in-out infinite alternate',
                'spin-around': 'spin-around calc(var(--speed) * 2) infinite linear',
            },
        },
    },
    plugins: [require('tailwindcss-animate'), flowbiteReact],
};