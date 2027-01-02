import React, { Suspense, useCallback, useEffect, useMemo, useRef, useState } from "react";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { useTranslation } from "react-i18next";
import { ArrowRight, CheckCircle, Lock, SpinnerGap, X } from "@phosphor-icons/react";
import { sanitizeHtml } from "@/lib/utils";
import { lazyNamed } from "@/lib/lazy-named";
import { emitLeadCaptured, sendCatalogueEvent } from "../../-utils/catalogue-tracking";
import type { DocumentViewerEngineLabels } from "../components/DocumentViewerEngine";
import { recordLessonForLead, submitFreePreviewLead, useFreeLessonContent, type FreeLesson } from "./free-preview-api";
import { needsDetails, readVisitor, rememberLead, rememberOpened, type FreePreviewGate } from "./free-preview-gate";
import { lessonHash } from "./free-preview-page";
import { FreeLessonDetailsForm } from "./FreeLessonDetailsForm";
import { FreeTag, freeLessonLimitText } from "./FreeTag";

// Each viewer loads only when a lesson of its kind is opened.
const DocumentViewerEngine = React.lazy(() => import("../components/DocumentViewerEngine"));
const FreeLessonVideo = lazyNamed(() => import("./FreeLessonVideo"), "FreeLessonVideo");
const FreeLessonScorm = lazyNamed(() => import("./FreeLessonScorm"), "FreeLessonScorm");
const HtmlSlideIframe = lazyNamed(
  () => import("@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/html-slide-iframe"),
  "HtmlSlideIframe",
);

export interface FreeLessonPlayerProps {
  instituteId: string;
  courseId: string;
  courseTitle: string;
  /** The course's free lessons, in order. */
  lessons: FreeLesson[];
  /** The open lesson, or null when the player is closed. */
  lessonId: string | null;
  onLessonChange: (slideId: string | null) => void;
  gate: FreePreviewGate;
  /** The course page's address (its free lessons are listed on a lead by it). */
  coursePath: string;
  /** Opens the course's own way to enrol. */
  onJoin: () => void;
  joinLabel: string;
  /** The course's price, when the page shows one. */
  priceText?: string;
  /** The site's list of every free lesson, when there is more than this course's. */
  allLessonsHref?: string;
}

const Loading: React.FC = () => {
  const { t } = useTranslation("coursePlayerB");
  return (
    <div role="status" className="flex min-h-64 flex-1 items-center justify-center text-catalogue-text-muted">
      <SpinnerGap className="size-8 animate-spin" aria-hidden />
      <span className="sr-only">{t("freePreview.opening", "Opening…")}</span>
    </div>
  );
};

/**
 * One free lesson over the page. It asks for the visitor's details when the
 * site's rule says so, shows the lesson up to its limit, and ends on what
 * enrolling opens next.
 */
export const FreeLessonPlayer: React.FC<FreeLessonPlayerProps> = (props) => {
  const { instituteId, courseId, courseTitle, lessons, lessonId, onLessonChange, gate, coursePath, onJoin, joinLabel, priceText, allLessonsHref } = props;
  const { t } = useTranslation("coursePlayerB");
  const { t: tViewer } = useTranslation("coursePlayerA");
  const index = lessons.findIndex((l) => l.slide_id === lessonId);
  const lesson = index >= 0 ? lessons[index]! : null;
  const nextFree = index >= 0 ? lessons[index + 1] : undefined;

  const anchor = useRef<HTMLSpanElement>(null);
  const [host, setHost] = useState<HTMLElement | null>(null);
  // Portal into the site's theme wrapper, where its colours are defined.
  useEffect(() => setHost(anchor.current?.closest<HTMLElement>("[data-catalogue-theme]") ?? document.body), []);

  const [ended, setEnded] = useState(false);
  // Bumped when the visitor's details are saved, to read the rule again.
  const [unlocks, setUnlocks] = useState(0);
  useEffect(() => setEnded(false), [lessonId]);
  const asks = useMemo(
    () => !!lesson && needsDetails(gate, readVisitor(instituteId), lesson.slide_id),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [gate, instituteId, lesson?.slide_id, unlocks],
  );
  const content = useFreeLessonContent(courseId, lesson?.slide_id ?? null, !asks);
  const shown = !!lesson && !asks && !!content.data;

  // Count a lesson once it is really on screen.
  const counted = useRef<string | null>(null);
  useEffect(() => {
    if (!shown || !lesson || counted.current === lesson.slide_id) return;
    counted.current = lesson.slide_id;
    sendCatalogueEvent({ instituteId, pageRoute: "free-lesson", eventType: "PREVIEW", entityId: courseId, entityName: lesson.title });
    const url = `${window.location.origin}${coursePath}${lessonHash(lesson.slide_id)}`;
    const isNew = rememberOpened(instituteId, { id: lesson.slide_id, title: lesson.title, url });
    const { lead } = readVisitor(instituteId);
    if (lead && isNew) recordLessonForLead({ instituteId, ...lead, title: lesson.title, url });
  }, [shown, lesson, instituteId, courseId, coursePath]);

  const saveDetails = async ({ fullName, mobileNumber }: { fullName: string; mobileNumber: string }) => {
    const audienceId = await submitFreePreviewLead({ instituteId, courseId, fullName, mobileNumber });
    const before = readVisitor(instituteId).opened;
    rememberLead(instituteId, { audienceId, mobileNumber });
    // The lessons opened before we knew who this was belong to the lead too.
    before.forEach((l) => recordLessonForLead({ instituteId, audienceId, mobileNumber, title: l.title, url: l.url }));
    emitLeadCaptured({ audienceId, sourceType: "FREE_PREVIEW", sourceId: courseId, contact: { phone: mobileNumber, fullName } });
    setUnlocks((n) => n + 1);
  };

  const finish = useCallback(() => setEnded(true), []);
  const join = () => {
    onLessonChange(null);
    onJoin();
  };

  const viewerLabels = useMemo<DocumentViewerEngineLabels>(
    () => ({
      previousPage: tViewer("jsonRenderer.documentViewer.previousPage"),
      nextPage: tViewer("jsonRenderer.documentViewer.nextPage"),
      zoomIn: tViewer("jsonRenderer.documentViewer.zoomIn"),
      zoomOut: tViewer("jsonRenderer.documentViewer.zoomOut"),
      loading: tViewer("jsonRenderer.documentViewer.loading"),
      loadFailed: tViewer("jsonRenderer.documentViewer.loadFailed"),
      openInNewTab: tViewer("jsonRenderer.documentViewer.openInNewTab"),
      pageOf: (current, total) => tViewer("jsonRenderer.documentViewer.pageOf", { current, total }),
    }),
    [tViewer],
  );

  const limitText = lesson ? freeLessonLimitText(t, lesson) : "";

  const body = (() => {
    if (!lesson) return null;
    if (asks) return <FreeLessonDetailsForm key={lesson.slide_id} lessonTitle={lesson.title} onSubmit={saveDetails} />;
    if (content.isError) {
      return (
        <div className="flex flex-1 flex-col items-center justify-center gap-3 px-6 py-16 text-center">
          <p className="text-catalogue-text-secondary">{t("freePreview.unavailable", "This lesson could not be opened.")}</p>
          <button type="button" onClick={() => void content.refetch()} className="font-semibold text-palette-primary underline underline-offset-4">
            {t("freePreview.tryAgain", "Try again")}
          </button>
        </div>
      );
    }
    const data = content.data;
    if (!data) return <Loading />;
    if (ended) {
      return (
        <div className="mx-auto flex w-full max-w-xl flex-1 flex-col justify-center gap-5 px-6 py-10">
          <div className="text-center">
            <CheckCircle size={40} weight="duotone" className="mx-auto text-palette-primary" aria-hidden />
            <h3 className="mt-2 text-xl font-bold text-catalogue-text-primary">{t("freePreview.endTitle", "That was the free part")}</h3>
            <p className="mt-1 text-sm text-catalogue-text-secondary">
              {t("freePreview.endText", { course: courseTitle, defaultValue: "Join {{course}} to continue." })}
            </p>
          </div>
          {data.next.length > 0 && (
            <div>
              <p className="mb-2 text-xs font-semibold uppercase tracking-wide text-catalogue-text-muted">
                {t("freePreview.upNext", "Next in the course")}
              </p>
              <ul className="divide-y divide-catalogue-border rounded-lg border border-catalogue-border">
                {data.next.map((n, i) => (
                  <li key={`${i}-${n.title}`} className="flex items-center gap-3 px-4 py-3 text-sm text-catalogue-text-secondary">
                    <Lock size={16} className="shrink-0 text-catalogue-text-muted" aria-hidden />
                    <span className="min-w-0 flex-1 truncate">{n.title}</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
          <button type="button" onClick={join} className="h-12 w-full rounded-lg bg-palette-primary px-5 font-semibold text-white transition hover:opacity-90">
            {priceText ? `${joinLabel} · ${priceText}` : joinLabel}
          </button>
          <div className="flex flex-wrap items-center justify-center gap-x-6 gap-y-2 text-sm font-medium text-palette-primary">
            <button type="button" onClick={() => setEnded(false)} className="hover:underline">
              {t("freePreview.again", "Watch again")}
            </button>
            {nextFree && (
              <button type="button" onClick={() => onLessonChange(nextFree.slide_id)} className="hover:underline">
                {t("freePreview.nextFree", "Next free lesson")}
              </button>
            )}
            {allLessonsHref && (
              <a href={allLessonsHref} className="hover:underline">
                {t("freePreview.allFree", "All free lessons")}
              </a>
            )}
          </div>
        </div>
      );
    }
    return (
      <Suspense fallback={<Loading />}>
        {lesson.kind === "VIDEO" && data.video_url && (
          <div className="relative aspect-video w-full bg-black">
            <FreeLessonVideo
              key={lesson.slide_id}
              url={data.video_url}
              title={lesson.title}
              limitSeconds={lesson.limit_value ? lesson.limit_value * 60 : null}
              onFinished={finish}
            />
          </div>
        )}
        {lesson.kind === "AUDIO" && data.audio_url && (
          <div className="flex flex-1 items-center justify-center px-6 py-12">
            <audio key={lesson.slide_id} src={data.audio_url} controls preload="metadata" onEnded={finish} className="w-full max-w-xl">
              <track kind="captions" />
            </audio>
          </div>
        )}
        {lesson.kind === "SCORM" && data.scorm_url && (
          <FreeLessonScorm key={lesson.slide_id} url={data.scorm_url} title={lesson.title} />
        )}
        {lesson.kind === "PDF" && data.document_url && (
          <DocumentViewerEngine key={lesson.slide_id} url={data.document_url} labels={viewerLabels} className="h-[65vh]" /> // design-lint-ignore: document area sized to the screen
        )}
        {lesson.kind === "HTML" && data.html && (
          <div className="max-h-[65vh] overflow-y-auto"> {/* design-lint-ignore: document area sized to the screen */}
            <HtmlSlideIframe key={lesson.slide_id} html={data.html} title={lesson.title} />
          </div>
        )}
        {lesson.kind === "DOC" && data.html && (
          <div
            className="richtext-content max-h-[65vh] overflow-y-auto px-6 py-6 text-catalogue-text-secondary" // design-lint-ignore: document area sized to the screen
            dangerouslySetInnerHTML={{ __html: sanitizeHtml(data.html) }}
          />
        )}
      </Suspense>
    );
  })();

  return (
    <>
      <span ref={anchor} hidden />
      {host && (
        <DialogPrimitive.Root open={!!lesson} onOpenChange={(open) => !open && onLessonChange(null)}>
          <DialogPrimitive.Portal container={host}>
            <DialogPrimitive.Overlay className="fixed inset-0 z-50 bg-black/70" />
            <DialogPrimitive.Content
              aria-describedby={undefined}
              className="fixed inset-0 z-50 flex flex-col overflow-hidden bg-catalogue-bg shadow-2xl focus:outline-none sm:bottom-auto sm:top-1/2 sm:mx-auto sm:max-h-[92vh] sm:w-[min(94vw,64rem)] sm:-translate-y-1/2 sm:rounded-2xl" // design-lint-ignore: dialog sized to the screen
            >
              <div className="flex items-start gap-3 border-b border-catalogue-border px-5 py-3.5">
                <div className="min-w-0 flex-1">
                  <p className="flex items-center gap-2 text-xs font-medium text-catalogue-text-muted">
                    <FreeTag />
                    {lessons.length > 1 &&
                      t("freePreview.position", { number: index + 1, total: lessons.length, defaultValue: "Lesson {{number}} of {{total}}" })}
                    {limitText && <span>· {limitText}</span>}
                  </p>
                  <DialogPrimitive.Title className="mt-1 line-clamp-2 text-base font-bold leading-snug text-catalogue-text-primary">
                    {lesson?.title}
                  </DialogPrimitive.Title>
                </div>
                <DialogPrimitive.Close
                  aria-label={t("freePreview.close", "Close")}
                  className="rounded-full p-2 text-catalogue-text-muted hover:bg-catalogue-bg-subtle hover:text-catalogue-text-primary focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
                >
                  <X size={18} aria-hidden />
                </DialogPrimitive.Close>
              </div>

              <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">{body}</div>

              {shown && !ended && (
                <div className="flex flex-col gap-3 border-t border-catalogue-border px-5 py-3 sm:flex-row sm:items-center">
                  <p className="min-w-0 flex-1 text-sm text-catalogue-text-secondary">{limitText || t("freePreview.free", "This lesson is free")}</p>
                  <div className="flex items-center gap-3">
                    {nextFree && (
                      <button
                        type="button"
                        onClick={() => onLessonChange(nextFree.slide_id)}
                        className="inline-flex h-10 flex-1 items-center justify-center gap-1.5 rounded-lg border border-catalogue-border px-4 text-sm font-semibold text-catalogue-text-primary hover:bg-catalogue-bg-subtle sm:flex-none"
                      >
                        {t("freePreview.nextFree", "Next free lesson")}
                        <ArrowRight size={14} className="rtl:rotate-180" aria-hidden />
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={join}
                      className="h-10 flex-1 rounded-lg bg-palette-primary px-5 text-sm font-semibold text-white transition hover:opacity-90 sm:flex-none"
                    >
                      {joinLabel}
                    </button>
                  </div>
                </div>
              )}
            </DialogPrimitive.Content>
          </DialogPrimitive.Portal>
        </DialogPrimitive.Root>
      )}
    </>
  );
};
