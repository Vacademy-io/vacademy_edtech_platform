import React, { useCallback, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { ArrowSquareOut } from "@phosphor-icons/react";

/** Only a web address may go in the frame. */
const safeUrl = (raw: string): URL | null => {
  try {
    const url = new URL(raw);
    return url.protocol === "https:" || url.protocol === "http:" ? url : null;
  } catch {
    return null;
  }
};

/**
 * A free SCORM lesson, played in our player wrapper (it carries the SCORM API).
 * A visitor has no learner record, so the wrapper is started with empty data
 * and nothing is tracked, as on the catalogue's `scormViewer` section.
 */
export const FreeLessonScorm: React.FC<{ url: string; title: string }> = ({ url, title }) => {
  const { t } = useTranslation("coursePlayerA");
  const frame = useRef<HTMLIFrameElement>(null);
  const [loaded, setLoaded] = useState(false);
  const target = useMemo(() => safeUrl(url), [url]);

  // Start the package now instead of after the wrapper's own fallback timer.
  const onLoad = useCallback(() => {
    setLoaded(true);
    if (!target) return;
    try {
      frame.current?.contentWindow?.postMessage({ type: "vacademy_scorm_init", cmiData: {} }, target.origin);
    } catch {
      /* the wrapper starts by itself */
    }
  }, [target]);

  if (!target) {
    return (
      <div className="flex flex-1 items-center justify-center px-6 py-16 text-sm text-catalogue-text-muted">
        {t("jsonRenderer.scormViewer.noPackage")}
      </div>
    );
  }

  return (
    <div className="flex flex-1 flex-col">
      <div className="relative h-[70vh] w-full bg-catalogue-bg-muted"> {/* design-lint-ignore: lesson area sized to the screen */}
        {!loaded && (
          <div role="status" className="absolute inset-0 flex items-center justify-center text-sm text-catalogue-text-muted">
            {t("jsonRenderer.scormViewer.loading")}
          </div>
        )}
        <iframe
          ref={frame}
          src={target.href}
          title={title || t("jsonRenderer.scormViewer.defaultTitle")}
          onLoad={onLoad}
          allow="fullscreen; autoplay"
          allowFullScreen
          // The package runs on the media CDN's origin; it may not navigate the site away.
          sandbox="allow-scripts allow-same-origin allow-popups allow-popups-to-escape-sandbox allow-forms"
          className="absolute inset-0 size-full border-0"
        />
      </div>
      <a
        href={target.href}
        target="_blank"
        rel="noopener noreferrer"
        className="inline-flex items-center justify-center gap-1.5 py-2 text-sm font-medium text-palette-primary hover:underline"
      >
        <ArrowSquareOut size={16} aria-hidden />
        {t("jsonRenderer.scormViewer.openInNewTab")}
      </a>
    </div>
  );
};
