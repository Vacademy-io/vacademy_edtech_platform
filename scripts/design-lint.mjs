#!/usr/bin/env node
/**
 * Vacademy design-system lint — deterministic checker for UI drift.
 *
 * Flags violations of docs/design-system (raw hex, arbitrary Tailwind values,
 * inline styles, banned icon libraries, learner primary-600..950 no-op classes,
 * raw palette hues) in React/CSS files.
 *
 * Usage:
 *   node scripts/design-lint.mjs <file|dir> [<file|dir> ...]   # CLI / CI / lint-staged
 *   node scripts/design-lint.mjs --hook                        # reads Claude Code hook JSON from stdin
 *   node scripts/design-lint.mjs --all <file|dir>              # also lists what the baseline allows
 *   node scripts/design-lint.mjs --update-baseline             # lowers the baseline to what is left now
 *   node scripts/design-lint.mjs --accept <file> ...           # takes a file's counts as they are (moved files)
 *
 * The baseline (scripts/design-lint-baseline.json) holds, for each file of the admin app, how many
 * times it already broke a rule when the rule came in. A file may have that many and no more, so
 * old pages can be edited and new ones start clean. The numbers only go down: fix some, then run
 * --update-baseline and commit the result.
 *
 * Exit codes: 0 = clean, 2 = violations found (non-zero fails CI/lint-staged and
 * feeds the message back to Claude when used as a PostToolUse hook).
 *
 * Source of truth: frontend-admin-dashboard/docs/design-system/*
 */

import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const REPO_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BASELINE_FILE = path.join(REPO_ROOT, 'scripts', 'design-lint-baseline.json');

const SCANNABLE = /\.(tsx|ts|css)$/;
// Only police files inside a frontend app's src/ (skip configs, tests dirs, node_modules, etc.)
const IN_APP_SRC = /[\\/](frontend-admin-dashboard|frontend-learner-dashboard-app)[\\/]src[\\/]/;
const SKIP_DIR = /[\\/](node_modules|dist|build|\.storybook|coverage|\.turbo)[\\/]/;

// Arbitrary-VALUE class prefixes (property utilities). Deliberately excludes arbitrary
// VARIANTS like data-[...], aria-[...], group-[...], peer-[...], has-[...], supports-[...]
// and [&_...] selectors, which are legitimate.
const ARBITRARY_PREFIXES = [
  'bg', 'text', 'fill', 'stroke', 'border', 'ring', 'outline', 'shadow',
  'from', 'via', 'to', 'p', 'px', 'py', 'pt', 'pb', 'pl', 'pr',
  'm', 'mx', 'my', 'mt', 'mb', 'ml', 'mr', 'w', 'h',
  'min-w', 'max-w', 'min-h', 'max-h', 'gap', 'gap-x', 'gap-y',
  'space-x', 'space-y', 'rounded', 'z', 'inset', 'top', 'left', 'right', 'bottom',
  'size', 'leading', 'tracking', 'opacity',
];

// Parts of the admin app with a look of their own: other products, the classroom TV, what the
// learner will see, games, print. The look rules leave them alone; the token rules do not.
const OWN_LOOK = new RegExp(
  [
    'src[\\\\/](?:panel|classroom-phone|classroom-shared|svgs|features|styles)[\\\\/]',
    'src[\\\\/]routes[\\\\/](?:evalezy|telleo|landing|vim|pricing|year-review)(?:[\\\\/.-]|$)',
    'src[\\\\/]components[\\\\/](?:landing|pricing|magicui|icons)[\\\\/]',
    'manage-pages[\\\\/]-(?:utils|components[\\\\/](?:blocks|renderers|sections))',
    'catalogue|game-theme|game-show|skin-previews|PhoneFrame|Previews?\\.tsx$|CanvasRenderer',
    'export-offline|[Pp]rint|payslip|builtin-certificate|StudentReport',
    '__tests__|__fixtures__|(?:^|[\\\\/.])(?:test|spec|stories)\\.tsx?$|routeTree',
  ].join('|')
);
const ADMIN_LOOK = {
  severity: 'error',
  appliesTo: /frontend-admin-dashboard[\\/]src[\\/].*\.tsx$/,
  look: true,
};

const RULES = [
  {
    id: 'arbitrary-tailwind-value',
    severity: 'error',
    test: /(?<![\w-])(?:bg|text|fill|stroke|border|ring|outline|shadow|from|via|to|px|py|pt|pb|pl|pr|p|mx|my|mt|mb|ml|mr|m|min-w|max-w|min-h|max-h|w|h|gap-x|gap-y|gap|space-x|space-y|rounded|z|inset|top|left|right|bottom|size|leading|tracking|opacity)-\[[^\]]+\]/g,
    appliesTo: /\.(tsx|ts)$/,
    msg: 'Arbitrary Tailwind value — use a design token (see docs/design-system/01-foundations.md).',
  },
  {
    id: 'raw-hex-color',
    severity: 'error',
    test: /#[0-9a-fA-F]{6}\b|#[0-9a-fA-F]{3}\b/g,
    appliesTo: /\.(tsx|ts)$/,
    msg: 'Raw hex color — use a color token like text-danger-600 / bg-primary-500.',
  },
  {
    id: 'inline-style',
    severity: 'warn',
    test: /style=\{\{/g,
    appliesTo: /\.(tsx)$/,
    msg: 'Inline style — use Tailwind tokens. Only allowed for genuinely dynamic/user-generated values (isolate + comment).',
  },
  {
    id: 'banned-icon-library',
    severity: 'error',
    test: /from\s+['"](lucide-react|react-icons[^'"]*|phosphor-react)['"]/g,
    appliesTo: /\.(tsx|ts)$/,
    msg: "Banned icon library — use '@phosphor-icons/react' only (see docs/design-system/06-governance.md).",
  },
  {
    id: 'catalogue-raw-gray',
    severity: 'warn',
    // Raw gray/white chrome in catalogue renderers blocks themes + dark mode
    // from reaching the content. Intentional whites (over author-colored
    // surfaces) can stay — annotate the line with design-lint-ignore.
    test: /(?<![\w/-])(?:text|bg|border|divide)-gray-\d{2,3}\b|(?<![\w/-])bg-white(?![/\w-])/g,
    appliesTo: /frontend-learner-dashboard-app[\\/]src[\\/]routes[\\/]\$tagName[\\/].*\.tsx$/,
    msg: 'Catalogue renderer: prefer catalogue tokens (text-catalogue-text-*, bg-catalogue-bg*, border-catalogue-border*) so institute themes & dark mode apply.',
  },
  {
    id: 'learner-primary-out-of-scale',
    severity: 'error',
    // The learner tailwind.config.js defines primary 50..500 ONLY, so
    // primary-600..950 compile to nothing (a silent no-op). An ERROR in the
    // engagement code, which is clean; a warning elsewhere, where ~300 legacy
    // uses exist and a whole-file error would block unrelated commits.
    test: /(?<![\w-])(?:bg|text|border(?:-[xytrbse])?|ring(?:-offset)?|from|via|to|fill|stroke|outline|divide|shadow|accent|caret|decoration|placeholder)-primary-(?:600|700|800|900|950)(?!\d)/g,
    appliesTo: /frontend-learner-dashboard-app[\\/]src[\\/]routes[\\/](?:engagement|dashboard[\\/]-components[\\/]engagement)[\\/].*\.(tsx|ts)$/,
    msg: 'Learner primary scale is 50..500 only — primary-600..950 compile to nothing. Use primary-500 (strongest), or a semantic token (text-foreground, text-neutral-*).',
  },
  {
    id: 'learner-primary-out-of-scale-legacy',
    severity: 'warn',
    test: /(?<![\w-])(?:bg|text|border(?:-[xytrbse])?|ring(?:-offset)?|from|via|to|fill|stroke|outline|divide|shadow|accent|caret|decoration|placeholder)-primary-(?:600|700|800|900|950)(?!\d)/g,
    appliesTo: /frontend-learner-dashboard-app[\\/]src[\\/](?!routes[\\/](?:engagement|dashboard[\\/]-components[\\/]engagement)[\\/]).*\.(tsx|ts)$/,
    msg: 'Learner primary scale is 50..500 only — primary-600..950 compile to nothing.',
  },
  {
    id: 'raw-palette-family',
    severity: 'warn',
    // Raw Tailwind palette hues bypass the institute theme (primary/secondary/
    // tertiary) and the semantic scales (success/warning/danger/info), and
    // their dark-mode pairing must be hand-maintained. Keep them for genuinely
    // categorical color (chart series, subject tags) and annotate with
    // design-lint-ignore; otherwise use a token.
    test: /(?<![\w-])(?:bg|text|border(?:-[xytrbse])?|ring(?:-offset)?|from|via|to|fill|stroke|outline|divide|shadow|accent|caret|decoration|placeholder)-(?:sky|violet|amber|teal|emerald|rose|orange|indigo|fuchsia|cyan|pink)-(?:50|[1-9]00|950)(?!\d)/g,
    appliesTo: /frontend-learner-dashboard-app[\\/]src[\\/].*\.(tsx|ts)$/,
    msg: 'Raw palette hue — prefer theme tokens (primary-*, secondary-*) or semantic scales (success-*, warning-*, danger-*, info-*). Categorical use: annotate with design-lint-ignore.',
  },
  {
    id: 'arbitrary-grid-template',
    severity: 'warn',
    // grid-cols-[...] / grid-rows-[...] are not in ARBITRARY_PREFIXES, so a
    // hand-tuned track list slipped through. Warn only: a few layouts
    // (tables with a fixed first column) genuinely need one.
    test: /(?<![\w-])grid-(?:cols|rows)-\[[^\]]+\]/g,
    appliesTo: /\.(tsx|ts)$/,
    msg: 'Arbitrary grid template — prefer grid-cols-N / flex, or a named layout; annotate with design-lint-ignore if the track list is essential.',
  },
  // -------------------------------------------------------------------------
  // The admin look (docs/design-system). Each of these was a habit that made
  // pages look as if different people had built them.
  // -------------------------------------------------------------------------
  {
    id: 'look-stock-hue',
    ...ADMIN_LOOK,
    test: /(?<![\w-])(?:bg|text|border(?:-[xytrbse])?|ring(?:-offset)?|from|via|to|fill|stroke|outline|divide|shadow|accent|caret|decoration|placeholder)-(?:red|rose|pink|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia)-(?:50|[1-9]00|950)(?!\d)/g,
    msg: 'Tailwind colour name. Good, attention, bad, information: success-*, warning-*, danger-*, info-*. Everything else: neutral-*. Kinds of thing in a chart: chartColor(n).',
  },
  {
    id: 'look-missing-shade',
    ...ADMIN_LOOK,
    test: /(?<![\w-])(?:(?:bg|text|border(?:-[xytrbse])?|ring|from|via|to|fill|stroke|divide)-(?:(?:danger|success|warning|info)-(?:800|900|950)|(?:secondary|tertiary)-\d{2,3}|(?:primary|neutral)-(?:25|75))|text-(?:h[4-6]|md)|border-(?:3|5))(?![\w-])/g,
    msg: 'This class does not exist in the admin app and draws nothing. Meanings go from 50 to 700; after text-h3 comes text-title.',
  },
  {
    id: 'glued-class',
    severity: 'error',
    appliesTo: /frontend-admin-dashboard[\\/]src[\\/].*\.tsx$/,
    wholeText: true,
    // `p-6${over ? 'bg-primary-50' : ''}` is one unknown word; types and tests do not notice.
    test: /[\w\]]\$\{[^{}`?]*\?\s*(?:(['"])[a-z][\w:]*-[^'"]*\1\s*:|(['"])\2\s*:\s*['"][a-z][\w:]*-)/g,
    msg: 'Two class names run into one. Put a space before ${, or use cn().',
  },
  {
    id: 'look-gradient',
    ...ADMIN_LOOK,
    test: /(?<![\w-])bg-gradient-to-[a-z]{1,2}\b/g,
    msg: 'No gradients. A plain surface: bg-card, bg-neutral-50. If the gradient is data (a colour picker, a fade over scrolling text), add design-lint-ignore with the reason.',
  },
  {
    id: 'look-white-on-brand',
    ...ADMIN_LOOK,
    test: /(?<![\w:-])bg-primary(?:-[3-9]00|-solid)?(?![\w/-])[^"'`]*(?<![\w:-])text-white(?![\w/-])|(?<![\w:-])text-white(?![\w/-])[^"'`]*(?<![\w:-])bg-primary(?:-[3-9]00|-solid)?(?![\w/-])/g,
    msg: "Words and icons on the institute's colour are text-primary-foreground: on a yellow brand nobody can read white.",
  },
  {
    id: 'look-glass',
    ...ADMIN_LOOK,
    test: /(?<![\w-])backdrop-blur(?:-\w+)?(?![\w-])/g,
    msg: 'No frosted glass. A window is white with a hairline; behind a dialog it is bg-neutral-900/50.',
  },
  {
    id: 'look-own-label',
    ...ADMIN_LOOK,
    test: /(?<=["'`])(?![^"'`]*(?:hover:|cursor-pointer|font-mono|rounded-sm bg-neutral-100 px-1 py-0\.5))(?=[^"'`]*(?<![\w:-])rounded(?:-(?:sm|md|lg|xl|full))?(?![\w-]))(?=[^"'`]*(?<![\w:-])px-(?:1|1\.5|2|2\.5|3)(?![\w.-]))(?=[^"'`]*(?<![\w:-])py-(?:0|0\.5|1|px)(?![\w.-]))(?=[^"'`]*(?<![\w:-])text-(?:xs|2xs|caption)(?![\w-]))(?=[^"'`]*(?<![\w:-])bg-(?:neutral|primary|info|success|warning|danger)-(?:50|100|200)(?![\w-]))(?!(?=[^"'`]*(?<![\w:-])rounded-full(?![\w-]))(?=[^"'`]*(?<![\w:-])px-2(?![\w.-]))(?=[^"'`]*(?<![\w:-])py-0\.5(?![\w.-]))(?=[^"'`]*(?<![\w:-])text-caption(?![\w-]))(?=[^"'`]*(?<![\w:-])font-medium(?![\w-]))(?![^"'`]*(?<![\w:-])border(?![\w-])))[^"'`]+/g,
    msg: 'Small labels have one shape: StatusPill for a state, otherwise rounded-full px-2 py-0.5 text-caption font-medium, grey unless it is a state.',
  },
  {
    id: 'look-blue-note',
    ...ADMIN_LOOK,
    test: /(?<=["'`])(?=[^"'`]*(?<![\w:-])bg-(?:info|blue|sky)-(?:50|100)(?![\w-]))(?=[^"'`]*(?<![\w:-])rounded(?:-(?:sm|md|lg|xl|2xl))?(?![\w-]))(?=[^"'`]*(?<![\w:-])(?:p-(?:2|2\.5|3|4|5|6)|px-(?:3|4|5)|py-(?:2|2\.5|3|4))(?![\w.-]))[^"'`]+/g,
    msg: 'A note is a grey box, not a blue one: rounded-lg border border-neutral-200 bg-neutral-50 p-3 text-neutral-700.',
  },
  {
    id: 'look-weight',
    ...ADMIN_LOOK,
    test: /(?<![\w-])font-(?:thin|extralight|light|bold|extrabold|black)(?![\w-])/g,
    msg: 'Three weights: 400, font-medium, font-semibold; nothing thinner, nothing heavier. Titles (text-title, text-h2 …) carry their own.',
  },
  {
    id: 'look-capitals',
    ...ADMIN_LOOK,
    test: /(?<![\w-])uppercase(?![\w-])[^"'`]*(?<![\w-])tracking-[a-z]+|(?<![\w-])tracking-[a-z]+[^"'`]*(?<![\w-])uppercase(?![\w-])/g,
    msg: 'No spaced capitals. A small label is text-caption text-neutral-600, written like a sentence.',
  },
  {
    id: 'look-hover-motion',
    ...ADMIN_LOOK,
    test: /(?<![\w-])(?:group-)?hover:(?:scale-\d+|-translate-y-[\w.]+|-?rotate-\d+|shadow-(?:lg|xl|2xl))(?![\w-])/g,
    msg: 'Nothing lifts or grows on hover. A row: hover:bg-neutral-50. A card: hover:border-neutral-300.',
  },
  {
    id: 'look-heavy-shadow',
    ...ADMIN_LOOK,
    except: /src[\\/]components[\\/]ui[\\/]/,
    test: /(?<![\w:-])shadow-(?:xl|2xl)(?![\w-])/g,
    msg: 'Only dialogs have this shadow, and they bring it themselves. What lies on the page has a border.',
  },
  {
    id: 'look-coloured-edge',
    ...ADMIN_LOOK,
    test: /(?<![\w-])border-[ls]-(?:2|4|8)(?![\w-])/g,
    msg: 'No coloured edge at the side of a card or a row. Say the state in words (StatusPill, Highlights).',
  },
  {
    id: 'look-icon-tile',
    ...ADMIN_LOOK,
    test: /(?<![\w-])(?:size|h)-(?:8|9|10|11|12|14)(?![\w.-])[^"'`]*\bitems-center justify-center rounded[^"'`]*\bbg-(?:primary|info|success|warning|danger)-(?:50|100)(?!\d)/g,
    msg: 'No icon on a coloured tile. A title is type alone; use SectionCard, Stat or Highlights.',
  },
  {
    id: 'look-icon-box',
    ...ADMIN_LOOK,
    wholeText: true,
    // A grey box with nothing in it but an icon. A person or a group may have one.
    test: /<(div|span)\b[^>]*className="(?=[^"]*\b(?:size|h)-(?:8|9|10|11|12|14|16|20)\b)(?=[^"]*\bjustify-center\b)(?=[^"]*\brounded)(?=[^"]*\bbg-(?:neutral-(?:50|100)|gray-(?:50|100)|muted)(?![\w-]))(?![^"]*\bw-full\b)[^"]*"[^>]*>\s*(?:<(?!User|Initials|CircleNotch|Spinner|FormField|BadgeVisual|img)[A-Z]\w*\b[^<>]*\/>|\{icon\})\s*<\/\1>/g,
    msg: 'No box around an icon. The icon alone, size-5 text-neutral-500; an empty place is <EmptyState>, an upload area <DropHint>.',
  },
  {
    id: 'look-own-tick-box',
    ...ADMIN_LOOK,
    except: /src[\\/]components[\\/]ui[\\/]/,
    wholeText: true,
    test: /<Checkbox\b(?:[^>]|(?<==)>)*?\bclassName=(?:"[^"]*?|\{[^}]*?)(?<![\w:-])(?:rounded|border|shadow|bg|text)(?:-[\w-]+)?(?![\w-])/g,
    msg: 'One tick box everywhere: <Checkbox> gets margins from outside, never a corner, frame, colour or shadow of its own.',
  },
  {
    id: 'look-magic-icon',
    ...ADMIN_LOOK,
    test: /<(?:Sparkle|MagicWand|Robot)\b/g,
    msg: "Work the AI does is marked with AiMark from '@/components/design-system/ai-mark'.",
  },
  {
    id: 'look-duotone',
    ...ADMIN_LOOK,
    test: /weight=\{?["']duotone["']/g,
    msg: 'Icons are regular; fill marks a state. No duotone.',
  },
  {
    id: 'look-emoji',
    ...ADMIN_LOOK,
    appliesTo: /frontend-admin-dashboard[\\/]src[\\/].*\.(tsx|ts)$/,
    except: /design-system[\\/]glyph\.tsx$/,
    inLogs: false,
    test: /(?![©®™↔↕▶◀★☆☑✔✖☎✉✏])\p{Extended_Pictographic}/gu,
    msg: 'No emoji in the interface. A Phosphor icon if it helps, otherwise the word alone. One that comes with saved data goes through <Glyph of={…}>.',
  },
  {
    id: 'look-own-date',
    ...ADMIN_LOOK,
    appliesTo: /frontend-admin-dashboard[\\/]src[\\/].*\.(tsx|ts)$/,
    except: /src[\\/]lib[\\/]formatters\.ts$/,
    test: /\.toLocale(?:Date|Time)String\(/g,
    msg: "Dates and times come from '@/lib/formatters': formatDate, formatTime, formatDateTime, formatDay, formatRelative.",
  },
  {
    id: 'look-own-heading',
    ...ADMIN_LOOK,
    except: /page-header\.tsx$/,
    test: /<h1\b/g,
    msg: "The page title is <PageHeader> from '@/components/design-system/page-header'. A block's title is <SectionCard title>.",
  },
  {
    id: 'look-raw-table',
    ...ADMIN_LOOK,
    except: /components[\\/](?:ui|design-system)[\\/]table2?\.tsx$/,
    test: /<table\b/g,
    msg: "Use MyTable, or Table from '@/components/ui/table'. For something printed or pasted into an e-mail add design-lint-ignore with the reason.",
  },
  {
    id: 'look-own-search',
    ...ADMIN_LOOK,
    except: /search-field\.tsx$/,
    wholeText: true,
    test: /<MagnifyingGlass\b[^>]*\babsolute\b[^>]*>/g,
    msg: "A search box is <SearchField> from '@/components/design-system/search-field'.",
  },
];

// Lines we never flag for hex (token definitions / dynamic editor values opt-out).
const IGNORE_LINE = /(eslint-disable|design-lint-ignore|--[a-z0-9-]+:\s)/i;
const COMMENT_LINE = /^\s*(?:\/\/|\/?\*|\{\/\*)/;
const LOG_CALL = /\b(?:console|logger)\.\w+\(/;
/** Is this line part of a console call, on its first line or in its arguments? */
function inLog(lines, i) {
  if (LOG_CALL.test(lines[i])) return true;
  for (let j = i - 1; j >= Math.max(0, i - 4); j--) {
    if (LOG_CALL.test(lines[j])) return !/\);?\s*$/.test(lines.slice(j, i).join('\n'));
  }
  return false;
}

function scanFile(file) {
  let text;
  try {
    text = fs.readFileSync(file, 'utf8');
  } catch {
    return [];
  }
  const lines = text.split(/\r?\n/);
  const violations = [];
  const ownLook = OWN_LOOK.test(file);
  for (const rule of RULES) {
    if (!rule.appliesTo.test(file)) continue;
    if (rule.look && ownLook) continue;
    if (rule.except && rule.except.test(file)) continue;
    if (rule.wholeText) {
      for (const m of text.matchAll(rule.test)) {
        const line = text.slice(0, m.index).split('\n').length;
        if (IGNORE_LINE.test(lines[line - 1])) continue;
        violations.push({
          file, line, col: 1, id: rule.id, severity: rule.severity,
          match: m[0].replace(/\s+/g, ' ').slice(0, 60), msg: rule.msg,
        });
      }
      continue;
    }
    lines.forEach((line, i) => {
      if (IGNORE_LINE.test(line)) return;
      if (rule.look && COMMENT_LINE.test(line)) return;
      // What a developer reads, a log line or a comment, is not the interface.
      if (rule.inLogs === false && inLog(lines, i)) return;
      if (rule.inLogs === false) line = line.replace(/(^|[\s;,{}()])\/\/.*$/, '$1');
      const re = new RegExp(rule.test.source, rule.test.flags);
      let m;
      while ((m = re.exec(line)) !== null) {
        violations.push({
          file,
          line: i + 1,
          col: m.index + 1,
          id: rule.id,
          severity: rule.severity,
          match: m[0].slice(0, 60),
          msg: rule.msg,
        });
        if (m.index === re.lastIndex) re.lastIndex++;
      }
    });
  }
  return violations;
}

function walk(target, out) {
  let stat;
  try {
    stat = fs.statSync(target);
  } catch {
    return;
  }
  if (stat.isDirectory()) {
    if (SKIP_DIR.test(target + path.sep)) return;
    for (const entry of fs.readdirSync(target)) walk(path.join(target, entry), out);
  } else if (SCANNABLE.test(target) && !SKIP_DIR.test(target)) {
    out.push(target);
  }
}

function collectTargets(paths) {
  const files = [];
  for (const p of paths) walk(path.resolve(p), files);
  // Only police app source files.
  return files.filter((f) => IN_APP_SRC.test(f));
}

/** "frontend-admin-dashboard/src/…" for a file anywhere on disk; null for other apps. */
function adminKey(file) {
  const p = file.replace(/\\/g, '/');
  const at = p.lastIndexOf('/frontend-admin-dashboard/src/');
  return at < 0 ? null : p.slice(at + 1);
}

function readBaseline() {
  try {
    return JSON.parse(fs.readFileSync(BASELINE_FILE, 'utf8')).files ?? {};
  } catch {
    return {};
  }
}

/** One file per line, sorted, so two people lowering different files do not collide. */
function writeBaseline(files) {
  const rows = Object.keys(files)
    .filter((k) => Object.keys(files[k]).length > 0)
    .sort()
    .map((k) => {
      const counts = Object.fromEntries(Object.entries(files[k]).sort(([a], [b]) => (a < b ? -1 : 1)));
      return `    ${JSON.stringify(k)}: ${JSON.stringify(counts)}`;
    });
  const note = 'What each file may still have of the old habits. Numbers only go down: node scripts/design-lint.mjs --update-baseline';
  fs.writeFileSync(BASELINE_FILE, `{\n  "note": ${JSON.stringify(note)},\n  "files": {\n${rows.join(',\n')}\n  }\n}\n`);
}

function countErrors(violations) {
  const counts = {};
  for (const v of violations) if (v.severity === 'error') counts[v.id] = (counts[v.id] ?? 0) + 1;
  return counts;
}

/** Lines this working copy adds to the file, so the report can point at the new ones first. */
function addedLines(file) {
  try {
    const diff = execFileSync('git', ['diff', 'HEAD', '-U0', '--', file], {
      cwd: path.dirname(file), encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'],
    });
    const added = new Set();
    for (const m of diff.matchAll(/^@@ -\S+ \+(\d+)(?:,(\d+))? @@/gm)) {
      const from = Number(m[1]);
      for (let i = 0; i < Number(m[2] ?? 1); i++) added.add(from + i);
    }
    return added;
  } catch {
    return new Set();
  }
}

/** Leaves out what the baseline allows. A rule that went over its number is reported, new lines first. */
function applyBaseline(file, violations, baseline) {
  const allowed = baseline[adminKey(file) ?? ''];
  if (!allowed) return { shown: violations, known: 0 };
  const counts = countErrors(violations);
  const over = new Set(Object.keys(counts).filter((id) => counts[id] > (allowed[id] ?? 0)));
  const shown = [];
  let known = 0;
  const fresh = over.size > 0 ? addedLines(file) : new Set();
  for (const v of violations) {
    if (v.severity !== 'error') shown.push(v);
    else if (!over.has(v.id)) known++;
    else {
      const before = allowed[v.id] ?? 0;
      const newLines = violations.filter((x) => x.id === v.id && fresh.has(x.line));
      // Point at the lines this change added; without git, at all of them.
      if (newLines.length > 0 && !fresh.has(v.line)) known++;
      else shown.push(before > 0 ? { ...v, msg: `${v.msg} (this file had ${before}, now ${counts[v.id]})` } : v);
    }
  }
  return { shown, known };
}

function updateBaseline() {
  const before = readBaseline();
  const next = {};
  let lowered = 0;
  for (const [key, allowed] of Object.entries(before)) {
    const file = path.join(REPO_ROOT, key);
    if (!fs.existsSync(file)) {
      lowered++;
      continue;
    }
    const counts = countErrors(scanFile(file));
    next[key] = {};
    for (const [id, n] of Object.entries(allowed)) {
      const now = Math.min(n, counts[id] ?? 0);
      if (now < n) lowered++;
      if (now > 0) next[key][id] = now;
    }
  }
  writeBaseline(next);
  console.log(`design-lint: baseline lowered in ${lowered} place(s).`);
}

function acceptFiles(paths) {
  const baseline = readBaseline();
  for (const file of collectTargets(paths)) {
    const key = adminKey(file);
    if (key) baseline[key] = countErrors(scanFile(file));
  }
  writeBaseline(baseline);
  console.log('design-lint: baseline takes these files as they are.');
}

async function readStdin() {
  const chunks = [];
  for await (const c of process.stdin) chunks.push(c);
  return Buffer.concat(chunks).toString('utf8');
}

async function main() {
  const args = process.argv.slice(2);
  let targets = [];

  if (args.includes('--update-baseline')) return updateBaseline();
  if (args.includes('--accept')) return acceptFiles(args.filter((a) => !a.startsWith('--')));
  const showAll = args.includes('--all');

  if (args.includes('--hook')) {
    // Claude Code PostToolUse payload arrives as JSON on stdin.
    try {
      const payload = JSON.parse((await readStdin()) || '{}');
      const fp = payload?.tool_input?.file_path;
      if (fp) targets = [fp];
    } catch {
      process.exit(0); // never block on malformed hook input
    }
    if (targets.length === 0) process.exit(0);
  } else {
    const paths = args.filter((a) => !a.startsWith('--'));
    targets = paths.length ? paths : ['frontend-admin-dashboard/src', 'frontend-learner-dashboard-app/src'];
  }

  const files = collectTargets(targets);
  const baseline = showAll ? {} : readBaseline();
  const all = [];
  let known = 0;
  for (const f of files) {
    const found = applyBaseline(f, scanFile(f), baseline);
    all.push(...found.shown);
    known += found.known;
  }

  const errors = all.filter((v) => v.severity === 'error');
  const warns = all.filter((v) => v.severity === 'warn');

  if (all.length === 0) {
    if (!args.includes('--hook')) console.log('design-lint: clean ✓');
    process.exit(0);
  }

  const out = [];
  out.push('Vacademy design-system violations (see docs/design-system/):');
  for (const v of all) {
    const rel = path.relative(process.cwd(), v.file);
    out.push(`  [${v.severity}] ${rel}:${v.line}:${v.col}  ${v.id}  "${v.match}"`);
    out.push(`         → ${v.msg}`);
  }
  out.push(`Summary: ${errors.length} error(s), ${warns.length} warning(s).${known > 0 ? ` ${known} older one(s) allowed by the baseline (--all lists them).` : ''}`);
  const report = out.join('\n');

  // Set exitCode instead of calling process.exit(): exit() does not wait for a
  // large report to drain into a pipe (`| grep`, CI log capture), so the
  // report used to be silently truncated at ~64 KB.
  if (errors.length > 0) {
    process.stderr.write(report + '\n');
    process.exitCode = 2; // fails CI/lint-staged; surfaces feedback to Claude via hook
  } else {
    process.stdout.write(report + '\n');
    process.exitCode = 0; // warnings only — don't block
  }
}

main();
