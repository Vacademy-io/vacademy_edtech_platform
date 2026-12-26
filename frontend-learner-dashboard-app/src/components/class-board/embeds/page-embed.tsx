import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { clampScroll, pageDocument, readPageHeight, scrollStep } from "../board-page";
import { looksLikeHtml } from "../board-question";
import type { PageEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { useBoardSlide } from "../use-board-slide";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

/** A frame that never reports its height is shown as it is after this long. */
const HEIGHT_WAIT_MS = 2500;

/**
 * An HTML or rich-text slide on the board: the published page, in a sandboxed
 * frame (scripts may run, with an opaque origin — nothing of the app is in
 * reach), shown whole and scrolled inside the item's box. Opens where the
 * teacher left it.
 */
export function PageEmbed({ id, data, runtime }: { id: string; data: PageEmbedData; runtime: BoardRuntime }) {
  const { t } = useTranslation("classBoard");
  const { slide, loading, missing } = useBoardSlide(data);
  const boxRef = useRef<HTMLDivElement>(null);
  const frameRef = useRef<HTMLIFrameElement>(null);
  const restored = useRef(false);
  const [height, setHeight] = useState(0);

  // Learners get the published page only.
  const published = slide?.document_slide?.published_data || "";
  const html = slide?.source_type === "DOCUMENT" && looksLikeHtml(published) ? published : "";
  const srcDoc = useMemo(() => (html ? pageDocument(html) : ""), [html]);
  const unavailable = !loading && (missing || !srcDoc);

  const publish = useCallback(() => {
    const box = boxRef.current;
    if (!box || !restored.current) return;
    const max = Math.max(0, box.scrollHeight - box.clientHeight);
    runtime.publish(id, {
      ready: true,
      failed: false,
      atStart: box.scrollTop <= 0,
      atEnd: box.scrollTop >= max - 1,
      canScrollUp: box.scrollTop > 0,
      canScrollDown: box.scrollTop < max - 1,
    });
  }, [id, runtime]);

  useEffect(() => {
    if (unavailable) runtime.publish(id, { failed: true, ready: false });
  }, [unavailable, id, runtime]);

  // The frame says how tall its document is.
  useEffect(() => {
    const onMessage = (event: MessageEvent) => {
      if (!frameRef.current || event.source !== frameRef.current.contentWindow) return;
      const next = readPageHeight(event.data);
      if (next !== null) setHeight(next);
    };
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, []);

  useEffect(() => {
    const box = boxRef.current;
    if (!box || height <= 0) return;
    if (!restored.current) {
      box.scrollTop = clampScroll(data.state.y, height, box.clientHeight);
      restored.current = true;
    }
    publish();
    // The saved position is only where the page OPENS.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [height, publish]);

  useEffect(() => {
    runtime.setControls(id, {
      step: (delta) => {
        const box = boxRef.current;
        if (!box) return;
        box.scrollTop = clampScroll(
          box.scrollTop + delta * scrollStep(box.clientHeight),
          box.scrollHeight,
          box.clientHeight
        );
      },
    });
    return () => runtime.setControls(id, null);
  }, [id, runtime]);

  const onFrameLoad = () => {
    window.setTimeout(() => {
      if (restored.current || !boxRef.current) return;
      restored.current = true;
      publish();
    }, HEIGHT_WAIT_MS);
  };

  // The frame is as tall as its document (reported by message): a runtime value.
  const frameStyle = useMemo(() => ({ height: height > 0 ? height : "100%" }), [height]);

  if (loading) return <EmbedLoading />;
  if (unavailable) return <UnavailableCard title={data.title} />;
  return (
    <div ref={boxRef} className="size-full overflow-y-auto overflow-x-hidden bg-white" onScroll={publish}>
      <iframe
        ref={frameRef}
        title={data.title || t(`sections.kind.${data.kind}`)}
        // Scripts only: no same-origin, no forms, no top navigation.
        sandbox="allow-scripts allow-popups"
        srcDoc={srcDoc}
        onLoad={onFrameLoad}
        className="block w-full border-0"
        style={frameStyle}
      />
    </div>
  );
}
