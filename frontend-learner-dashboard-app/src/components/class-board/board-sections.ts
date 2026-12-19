/**
 * The board's sections for studying: one per frame the teacher drew and one per
 * placed item, in reading order. Pure — see the tests.
 */
import type { BoardEmbedItem, BoardEmbedKind, BoardFrame } from "./board-scene";
import { boundsOfBox, type Rect } from "./board-viewport";

export interface BoardSection {
  id: string;
  kind: "frame" | BoardEmbedKind | "item";
  /** The teacher's name or the content's title; null when there is none (the UI supplies a label). */
  title: string | null;
  rect: Rect;
}

/**
 * Reading order: top to bottom, then left to right. Sections that start at
 * roughly the same height count as one row (within a third of the row's first
 * section's height), so two things side by side read left to right even when
 * one sits a few pixels lower.
 */
export function orderSections<T extends { rect: Rect }>(sections: readonly T[]): T[] {
  const byTop = sections
    .map((section, index) => ({ section, index }))
    .sort((a, b) => a.section.rect.y - b.section.rect.y || a.section.rect.x - b.section.rect.x || a.index - b.index);
  const out: T[] = [];
  let row: typeof byTop = [];
  let rowTop = 0;
  let tolerance = 0;
  const flush = () => {
    row.sort((a, b) => a.section.rect.x - b.section.rect.x || a.section.rect.y - b.section.rect.y || a.index - b.index);
    for (const entry of row) out.push(entry.section);
    row = [];
  };
  for (const entry of byTop) {
    if (row.length && entry.section.rect.y - rowTop > tolerance) flush();
    if (!row.length) {
      rowTop = entry.section.rect.y;
      tolerance = Math.max(0, entry.section.rect.height) / 3;
    }
    row.push(entry);
  }
  flush();
  return out;
}

export function buildSections(
  frames: readonly BoardFrame[],
  embeds: readonly BoardEmbedItem[]
): BoardSection[] {
  const sections: BoardSection[] = [];
  for (const frame of frames) {
    sections.push({ id: frame.id, kind: "frame", title: frame.name, rect: boundsOfBox(frame) });
  }
  for (const embed of embeds) {
    sections.push({
      id: embed.id,
      kind: embed.data?.kind ?? "item",
      title: embed.title.trim() || null,
      rect: boundsOfBox(embed),
    });
  }
  return orderSections(sections);
}

/** The section before / after `current` (−1 = none yet), or null at the ends. */
export function neighbourSection(count: number, current: number, delta: 1 | -1): number | null {
  if (!(count > 0)) return null;
  if (current < 0) return delta > 0 ? 0 : count - 1;
  const next = current + delta;
  return next >= 0 && next < count ? next : null;
}
