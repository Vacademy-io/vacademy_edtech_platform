/**
 * Built-in designs for the public live-class page.
 *
 * Each design is one self-contained .html file in ./designs: markup + a <style> block, with {{session.*}},
 * {{institute.*}} and {{label.*}} placeholders and two spots the app mounts live widgets into —
 * data-vacademy="registration-form" and data-vacademy="countdown". They are loaded as raw text (not TypeScript)
 * because a design needs real colour values of its own; theme colour still flows in through --vx-primary.
 */
import classicSplit from "./designs/classic-split.html?raw";
import spotlightHero from "./designs/spotlight-hero.html?raw";
import editorial from "./designs/editorial.html?raw";
import midnightEvent from "./designs/midnight-event.html?raw";
import ticketPass from "./designs/ticket-pass.html?raw";
import bentoGrid from "./designs/bento-grid.html?raw";
import mobileFirst from "./designs/mobile-first.html?raw";
import fullBleedPhoto from "./designs/full-bleed-photo.html?raw";
import posterStage from "./designs/poster-stage.html?raw";
import splitScreen from "./designs/split-screen.html?raw";
import glassOverBlur from "./designs/glass-over-blur.html?raw";
import longRead from "./designs/long-read.html?raw";
import courseOverview from "./designs/course-overview.html?raw";

export const BUILTIN_TEMPLATE_IDS = [
  "classic-split",
  "spotlight-hero",
  "editorial",
  "midnight-event",
  "ticket-pass",
  "bento-grid",
  "mobile-first",
  "full-bleed-photo",
  "poster-stage",
  "split-screen",
  "glass-over-blur",
  "long-read",
  "course-overview",
] as const;

export type BuiltinTemplateId = (typeof BUILTIN_TEMPLATE_IDS)[number];

const SOURCES: Record<BuiltinTemplateId, string> = {
  "classic-split": classicSplit,
  "spotlight-hero": spotlightHero,
  editorial,
  "midnight-event": midnightEvent,
  "ticket-pass": ticketPass,
  "bento-grid": bentoGrid,
  "mobile-first": mobileFirst,
  "full-bleed-photo": fullBleedPhoto,
  "poster-stage": posterStage,
  "split-screen": splitScreen,
  "glass-over-blur": glassOverBlur,
  "long-read": longRead,
  "course-overview": courseOverview,
};

const STYLE_RE = /<style>([\s\S]*?)<\/style>/g;
const COMMENT_RE = /<!--[\s\S]*?-->\s*/g;

/** The sanitiser drops <style> tags, so a design's styles travel as the css half. */
const split = (source: string): { html: string; css: string } => ({
  css: Array.from(source.matchAll(STYLE_RE), (m) => m[1].trim()).join("\n"),
  html: source.replace(STYLE_RE, "").replace(COMMENT_RE, "").trim(),
});

export const BUILTIN_TEMPLATES: Record<
  BuiltinTemplateId,
  { html: string; css: string }
> = Object.fromEntries(
  BUILTIN_TEMPLATE_IDS.map((id) => [id, split(SOURCES[id])]),
) as Record<BuiltinTemplateId, { html: string; css: string }>;
