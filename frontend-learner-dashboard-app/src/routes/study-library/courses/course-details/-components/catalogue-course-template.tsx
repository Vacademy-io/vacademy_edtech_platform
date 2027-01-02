import { Suspense } from "react";
import { lazyNamed } from "@/lib/lazy-named";
import { CatalogueTagContext } from "@/routes/$tagName/-components/CatalogueTagContext";

// The website's own course page component, loaded only when an institute asks
// for its template inside the enrolled course page.
const CourseDetailsPage = lazyNamed(
  () => import("@/routes/$tagName/$courseId/-components/CourseDetailsPage"),
  "CourseDetailsPage",
);

/**
 * The course page the institute's website shows for this course (its html
 * `course-details` template), shown above the content on the enrolled course
 * page so the app and the website read the same.
 *
 * It is the website's page component itself in `embedded` mode, so the two
 * cannot drift: same data, same tokens, same design. Header, footer, enrol
 * buttons and price are left out (the learner already owns the course). When
 * the site has no template for the course it renders nothing.
 */
export function CatalogueCourseTemplate({
  instituteId,
  courseId,
  tagName,
}: {
  instituteId: string;
  courseId: string;
  tagName: string;
}) {
  if (!instituteId || !courseId || !tagName) return null;
  return (
    <CatalogueTagContext.Provider value={tagName}>
      <Suspense fallback={null}>
        <CourseDetailsPage
          embedded
          courseId={courseId}
          tagName={tagName}
          instituteId={instituteId}
        />
      </Suspense>
    </CatalogueTagContext.Provider>
  );
}
