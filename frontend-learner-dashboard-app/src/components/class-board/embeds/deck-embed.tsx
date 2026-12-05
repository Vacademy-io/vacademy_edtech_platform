import { useEffect, useMemo, useRef, useState } from "react";
import DeckPlayer, {
  type DeckPlayerHost,
} from "@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/deck-player";
import type { DeckEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { UnavailableCard } from "./unavailable-card";

/**
 * An animated deck on the board: the app's own deck player in host mode, so
 * builds, exits and transitions are the real ones. Opens on the saved step as
 * it rests, and is stepped from the board's strip.
 */
export function DeckEmbed({ id, data, runtime }: { id: string; data: DeckEmbedData; runtime: BoardRuntime }) {
  const controlsRef = useRef<{ go: (delta: number) => void } | null>(null);
  const [failed, setFailed] = useState(false);

  // One host object for the life of the player (it reads these once / by ref).
  const host = useMemo<DeckPlayerHost>(
    () => ({
      initialIndex: data.state.index,
      controlsRef,
      onStep: (step) =>
        runtime.publish(id, {
          ready: true,
          failed: false,
          current: step.slideIndex + 1,
          total: step.slideCount,
          atStart: step.index <= 0,
          atEnd: step.index >= step.stepCount - 1,
        }),
      onError: () => {
        setFailed(true);
        runtime.publish(id, { failed: true, ready: false });
      },
    }),
    // The saved step is only where the player OPENS.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [id, runtime]
  );

  useEffect(() => {
    runtime.setControls(id, { step: (delta) => controlsRef.current?.go(delta) });
    return () => runtime.setControls(id, null);
  }, [id, runtime]);

  if (failed) return <UnavailableCard title={data.title} />;
  return <DeckPlayer baseUrl={data.source.base_url} host={host} />;
}
