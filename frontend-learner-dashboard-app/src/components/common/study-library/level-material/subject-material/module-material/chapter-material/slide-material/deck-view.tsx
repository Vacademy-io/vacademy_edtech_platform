import { Spinner } from "@phosphor-icons/react";
import DeckPlayer from "./deck-player";
import DeckPages from "./deck-pages";
import { useClassNotesPagesView } from "./class-notes/use-class-notes";

interface DeckViewProps {
  baseUrl: string;
  slideId: string;
}

/**
 * A converted deck for the learner: the animated player, or — when the
 * institute shows decks as pages — the stacked pages with class notes.
 * Waits for that answer so the player never flashes before the pages.
 */
export default function DeckView({ baseUrl, slideId }: DeckViewProps) {
  const pagesView = useClassNotesPagesView(slideId);

  if (pagesView === "loading") {
    return (
      <div className="flex aspect-video w-full items-center justify-center rounded-lg border border-neutral-200 bg-neutral-50">
        <Spinner size={28} className="animate-spin text-neutral-400" />
      </div>
    );
  }
  if (pagesView) {
    return <DeckPages baseUrl={baseUrl} slideId={slideId} />;
  }
  // aspect-video gives the player an intrinsic 16:9 height so it never
  // depends on the parent resolving a height.
  return (
    <div className="flex h-full w-full items-center justify-center">
      <div className="aspect-video w-full overflow-hidden rounded-lg border border-neutral-200">
        <DeckPlayer baseUrl={baseUrl} slideId={slideId} />
      </div>
    </div>
  );
}
