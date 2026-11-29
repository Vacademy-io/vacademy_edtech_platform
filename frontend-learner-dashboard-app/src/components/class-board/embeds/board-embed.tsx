import { memo } from "react";
import { embedSourceKey, type BoardEmbedItem } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { DeckEmbed } from "./deck-embed";
import { PdfEmbed } from "./pdf-embed";
import { VideoEmbed } from "./video-embed";
import { UnavailableCard } from "./unavailable-card";

interface BoardEmbedProps {
  item: BoardEmbedItem;
  runtime: BoardRuntime;
  /** The board's zoom once it has settled. */
  zoom: number;
}

function BoardEmbedInner({ item, runtime, zoom }: BoardEmbedProps) {
  const { data } = item;
  if (!data) return <UnavailableCard title={item.title} />;
  if (data.kind === "deck") return <DeckEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "pdf") return <PdfEmbed id={item.id} data={data} runtime={runtime} zoom={zoom} />;
  return <VideoEmbed id={item.id} data={data} runtime={runtime} />;
}

/**
 * One placed item's player. The board re-renders on every pan and zoom frame;
 * this only re-renders when it points at different content or, for a PDF, when
 * the zoom has settled at a new level (to redraw the page sharper).
 */
export const BoardEmbed = memo(BoardEmbedInner, (before, after) => {
  if (before.item.id !== after.item.id || before.runtime !== after.runtime) return false;
  const a = before.item.data;
  const b = after.item.data;
  if (!a || !b) return a === b;
  if (embedSourceKey(a) !== embedSourceKey(b)) return false;
  return a.kind !== "pdf" || before.zoom === after.zoom;
});
