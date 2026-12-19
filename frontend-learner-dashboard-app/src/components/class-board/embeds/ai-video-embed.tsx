import { useEffect, useState } from "react";
import { AIVideoPlayer } from "@/components/ai-video-player";
import { fetchHtmlVideoUrls } from "@/utils/htmlVideoService";
import type { AiVideoEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

/**
 * An AI-made video on the board, in the app's own player for them, loaded with
 * the same call the lesson screen makes. The player has its own buttons: "Use
 * it" on the strip lets the learner tap them.
 */
export function AiVideoEmbed({ id, data, runtime }: { id: string; data: AiVideoEmbedData; runtime: BoardRuntime }) {
  const videoId = data.source.video_id;
  const [urls, setUrls] = useState<{ htmlUrl: string; audioUrl: string } | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setUrls(null);
    setFailed(false);
    fetchHtmlVideoUrls(videoId).then(
      (found) => {
        if (cancelled) return;
        if (found.htmlUrl) {
          setUrls(found);
          runtime.publish(id, { ready: true, failed: false });
        } else {
          setFailed(true);
          runtime.publish(id, { failed: true, ready: false });
        }
      },
      () => {
        if (cancelled) return;
        setFailed(true);
        runtime.publish(id, { failed: true, ready: false });
      }
    );
    return () => {
      cancelled = true;
    };
  }, [videoId, id, runtime]);

  if (failed) return <UnavailableCard title={data.title} />;
  if (!urls) return <EmbedLoading />;
  return (
    <div className="size-full overflow-auto bg-neutral-900">
      <AIVideoPlayer timelineUrl={urls.htmlUrl} audioUrl={urls.audioUrl || undefined} className="w-full" />
    </div>
  );
}
