import React, { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { useSearch } from "@tanstack/react-router";
import { FilePdf, FileText, Package, PlayCircle, SpeakerHigh } from "@phosphor-icons/react";
import { getPublicUrlWithoutLogin } from "@/services/upload_file";
import { RouteMatcher } from "../../-services/route-matcher";
import { useSiteNavigate } from "../../-utils/catalogue-route-search";
import { useSiteT } from "../../-utils/catalogue-locale";
import { FREE_LESSONS_ROUTE, useInstituteFreeLessons, type CourseFreeLessons, type FreeLesson } from "./free-preview-api";
import { readGate } from "./free-preview-gate";
import { FreeLessonPlayer } from "./FreeLessonPlayer";
import { FreeTag, freeLessonLimitText } from "./FreeTag";

export const LESSON_ICON: Record<FreeLesson["kind"], React.ElementType> = {
  VIDEO: PlayCircle,
  AUDIO: SpeakerHigh,
  SCORM: Package,
  PDF: FilePdf,
  DOC: FileText,
  HTML: FileText,
};

const CourseCover: React.FC<{ fileId?: string; alt: string }> = ({ fileId, alt }) => {
  const [url, setUrl] = useState("");
  useEffect(() => {
    let alive = true;
    if (!fileId) return;
    getPublicUrlWithoutLogin(fileId)
      .then((u) => alive && u && setUrl(u))
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, [fileId]);
  return (
    // self-start: in the row layout the card would otherwise stretch this to the lesson list's height, which overrides aspect-video and crops the cover
    <div className="aspect-video w-full self-start overflow-hidden rounded-xl bg-catalogue-bg-muted sm:w-64 sm:shrink-0">
      {url && <img src={url} alt={alt} className="size-full object-cover" />}
    </div>
  );
};

/**
 * Every free lesson of the site, by course: the "/free-lessons" page (built
 * in, see withFreeLessonsPage) and the same thing as a page section.
 */
export const FreeLessonsSection: React.FC<{
  instituteId?: string;
  tagName?: string;
  globalSettings?: unknown;
  heading?: string;
  subheading?: string;
}> = ({ instituteId = "", tagName = "", globalSettings, heading, subheading }) => {
  const { t } = useTranslation("coursePlayerB");
  const siteT = useSiteT();
  const siteNavigate = useSiteNavigate();
  const { data: allCourses, isLoading, isError } = useInstituteFreeLessons(instituteId);
  // "/free-lessons?course=<course id>": only that course's lessons. A course with none (or an id that matches nothing) shows an empty note, never the other courses.
  const search = useSearch({ strict: false }) as Record<string, unknown>;
  const courseParam = typeof search?.course === "string" ? search.course.trim() : "";
  const courses = courseParam ? allCourses?.filter((c) => c.course_id === courseParam) : allCourses;
  const filtered = !!courseParam;
  const [open, setOpen] = useState<{ course: CourseFreeLessons; slideId: string } | null>(null);
  const coursePath = (id: string) => `${RouteMatcher.basePath(tagName)}/${id}`;
  const goTo = (path: string) => void siteNavigate(path);

  return (
    <section className="mx-auto w-full max-w-6xl px-4 py-10 sm:px-6 lg:py-14">
      <h1 className="text-3xl font-bold text-catalogue-text-primary">{heading || t("freePreview.pageTitle", "Free lessons")}</h1>
      <p className="mt-2 text-base text-catalogue-text-secondary">{subheading || t("freePreview.pageText", "See how we teach before you join.")}</p>

      {isLoading && (
        <div className="mt-8 space-y-6" aria-hidden>
          {[0, 1].map((k) => (
            <div key={k} className="h-44 animate-pulse rounded-2xl bg-catalogue-bg-muted" />
          ))}
        </div>
      )}
      {!isLoading && (isError || !courses?.length) && (
        <div className="mt-8 rounded-2xl border border-catalogue-border px-6 py-12 text-center">
          <p className="text-catalogue-text-secondary">
            {isError
              ? t("freePreview.pageError", "The free lessons could not be loaded. Please refresh the page.")
              : filtered && allCourses?.length
                ? t("freePreview.courseEmpty", "This course has no free lessons yet.")
                : t("freePreview.pageEmpty", "There are no free lessons right now.")}
          </p>
          {filtered && !isError && allCourses?.length ? (
            <a href={RouteMatcher.pagePath(tagName, FREE_LESSONS_ROUTE)} className="mt-4 inline-block font-semibold text-palette-primary hover:underline">
              {t("freePreview.allCoursesFree", "See free lessons from all courses")}
            </a>
          ) : (
            <button type="button" onClick={() => goTo(RouteMatcher.pagePath(tagName))} className="mt-4 font-semibold text-palette-primary hover:underline">
              {t("freePreview.seeCourses", "See all courses")}
            </button>
          )}
        </div>
      )}

      {filtered && !!courses?.length && (allCourses?.length ?? 0) > 1 && (
        <a
          href={RouteMatcher.pagePath(tagName, FREE_LESSONS_ROUTE)}
          className="mt-4 inline-block text-sm font-semibold text-palette-primary hover:underline"
        >
          {t("freePreview.allCoursesFree", "See free lessons from all courses")}
        </a>
      )}

      <div className="mt-8 space-y-6">
        {courses?.map((course) => {
          const name = siteT(course.course_name || "");
          return (
            <article key={course.course_id} className="flex flex-col gap-5 rounded-2xl border border-catalogue-border bg-catalogue-bg-elevated p-5 sm:flex-row">
              <CourseCover fileId={course.image_file_id} alt={name} />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
                  <h2 className="text-lg font-bold text-catalogue-text-primary">{name}</h2>
                  <a
                    href={coursePath(course.course_id)}
                    onClick={(e) => {
                      if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
                      e.preventDefault();
                      goTo(coursePath(course.course_id));
                    }}
                    className="text-sm font-semibold text-palette-primary hover:underline"
                  >
                    {t("freePreview.viewCourse", "View course")}
                  </a>
                </div>
                <ul className="mt-3 space-y-2">
                  {course.lessons.map((lesson) => {
                    const Icon = LESSON_ICON[lesson.kind];
                    const limit = freeLessonLimitText(t, lesson);
                    return (
                      <li key={lesson.slide_id}>
                        <button
                          type="button"
                          onClick={() => setOpen({ course, slideId: lesson.slide_id })}
                          className="flex w-full items-center gap-3 rounded-lg border border-catalogue-border px-4 py-3 text-start transition-colors hover:border-primary-300 hover:bg-catalogue-bg-subtle focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
                        >
                          <Icon size={22} weight="duotone" className="shrink-0 text-palette-primary" aria-hidden />
                          <span className="min-w-0 flex-1">
                            <span className="line-clamp-2 text-sm font-medium text-catalogue-text-primary">{siteT(lesson.title)}</span>
                            {limit && <span className="block text-xs text-catalogue-text-muted">{limit}</span>}
                          </span>
                          <FreeTag />
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </div>
            </article>
          );
        })}
      </div>

      <FreeLessonPlayer
        instituteId={instituteId}
        courseId={open?.course.course_id ?? ""}
        courseTitle={siteT(open?.course.course_name || "")}
        lessons={open?.course.lessons ?? []}
        lessonId={open?.slideId ?? null}
        onLessonChange={(slideId) => setOpen((o) => (o && slideId ? { ...o, slideId } : null))}
        gate={readGate(globalSettings)}
        coursePath={coursePath(open?.course.course_id ?? "")}
        onJoin={() => open && goTo(coursePath(open.course.course_id))}
        joinLabel={t("freePreview.seeCourse", "See fees and join")}
      />
    </section>
  );
};
