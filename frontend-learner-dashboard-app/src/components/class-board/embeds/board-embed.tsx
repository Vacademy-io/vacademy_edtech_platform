import { memo } from "react";
import { embedSourceKey, type BoardEmbedItem } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { AiVideoEmbed } from "./ai-video-embed";
import { AudioEmbed } from "./audio-embed";
import { CardEmbed } from "./card-embed";
import { DeckEmbed } from "./deck-embed";
import { LinkVideoEmbed } from "./link-video-embed";
import { PageEmbed } from "./page-embed";
import { QuestionEmbed } from "./question-embed";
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
  if (data.kind === "video") return <VideoEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "html" || data.kind === "doc") return <PageEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "youtube") return <LinkVideoEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "ai_video") return <AiVideoEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "audio") return <AudioEmbed id={item.id} data={data} runtime={runtime} />;
  if (data.kind === "question" || data.kind === "quiz") {
    return <QuestionEmbed id={item.id} data={data} runtime={runtime} />;
  }
  if (data.kind === "card") return <CardEmbed id={item.id} data={data} runtime={runtime} />;
  // A kind added after this build: the quiet card, never a crash.
  return <UnavailableCard title={item.title} />;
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
