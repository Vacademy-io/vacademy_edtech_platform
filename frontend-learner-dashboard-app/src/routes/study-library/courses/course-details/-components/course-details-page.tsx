import { useRouter, useRouterState } from "@tanstack/react-router";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import { useContentRefusalStore } from "@/stores/content-access/use-content-refusal-store";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { zodResolver } from "@hookform/resolvers/zod";
import { useForm } from "react-hook-form";
import {
  CourseDetailsFormValues,
  makeCourseDetailsSchema,
} from "./course-details-schema";
import { useSuspenseQuery, useQuery } from "@tanstack/react-query";
import { handleGetSlideCountDetails } from "../-services/get-slides-count";
import { CourseDetailsRatingsComponent } from "./course-details-ratings-page";
import { transformApiDataToCourseData } from "../-utils/helper";
import {
  handleGetCourseInit,
  handleGetCourseDetails,
} from "../-services/get-course-details";
import {
  CourseStructureDetails,
  type CourseContentAccess,
} from "./course-structure-details";
import { DonationDialog } from "@/components/common/donation/DonationDialog";
import { EnrollmentPaymentDialog } from "./payment-dialogs/EnrollmentPaymentDialog";
import { EnrollmentPendingApprovalDialog } from "./payment-dialogs/EnrollmentPendingApprovalDialog";
import { useEnrollmentStatus } from "@/hooks/use-enrollment-status";
import { getSubjectDetails } from "@/routes/courses/course-details/-utils/helper";
import {
  ContentOnlyCourseDetailsSkeleton,
  CourseDetailsSkeleton,
} from "./course-details-skeleton";
import { CourseHeader } from "./course-header";
import { CourseSubscriptionCancel } from "./CourseSubscriptionCancel";
import { CertificateCompletionBanner } from "./certificate-completion-banner.tsx";
import { CertificateRequirementsCard } from "./certificate-requirements-card";
import { CourseEnrollment } from "./course-enrollment";
import { CourseSidebar } from "./course-sidebar";
import { CourseDetailsCollapsible } from "./course-details-collapsible";
import { mockCourses } from "../-utils/mock-courses";
import { processSlideCounts } from "../-utils/slide-counts";
import {
  derivePrimaryInstructorName,
  extractReadTimeMinutes,
  fillEnrolledSessionsFromInit,
  getCourseDepthFromInit,
  getFirstLevelSubjectsFromInit,
} from "../-utils/course-init-extract";
import type {
  PackageSessionSummary,
  SlideCountType,
} from "../-utils/course-details-types";
import { useCourseDetailsLoadingStates } from "../-hooks/use-loading-states";
import { useCourseDetailsNavHeading } from "../-hooks/use-course-details-nav-heading";
import { useUserContext } from "../-hooks/use-user-context";
import { useInstituteAndBatches } from "../-hooks/use-institute-and-batches";
import { usePaymentType } from "../-hooks/use-payment-type";
import { useCourseSelection } from "../-hooks/use-course-selection";
import { useCertificateGeneration } from "../-hooks/use-certificate-generation";
import { usePaymentStatusSync } from "../-hooks/use-payment-status-sync";
import { useCourseDisplaySettings } from "../-hooks/use-course-display-settings";
import { CatalogueCourseTemplate } from "./catalogue-course-template";
import { useEnrollmentActions } from "../-hooks/use-enrollment-actions";
import { TutorEntryCard } from "@/components/tutor/TutorEntryCard";
import { ChapterMasteryPanel } from "@/components/review-queue/ChapterMasteryPanel";
import { CourseCompanions } from "@/routes/companion/-components/CourseCompanions";
import { ClassBoardsEntryCard } from "@/components/class-board/class-boards-entry-card";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { useCoachingTheme } from "@/hooks/use-coaching-theme";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { usePlayContentBand } from "@/components/design-system/play/use-play-content-band";
import { useMediaQuery } from "@/hooks/use-media-query";
import { courseColourClass } from "@/components/design-system/fun/course-palette";
import { FunCourseBand, FunCourseBandSkeleton } from "./fun/FunCourseBand";
import { FunPickUpCard, type FunCurrentSlide } from "./fun/FunPickUpCard";
import {
  courseHeaderPercent,
  courseSizeCounts,
  levelSessionLine,
  listSnapshotPercent,
  plainText,
  totalSlides,
} from "./fun/course-outline";

export type {
  ChapterType,
  ModuleType,
  SubjectType,
} from "../-utils/course-details-types";

export const CourseDetailsPage = () => {
  const { i18n: i18nInstance } = useTranslation("courseDetailsA");
  const { t: tSlideCounts } = useTranslation("courseDetailsC");
  const { t: tLayout } = useTranslation("layoutCommonB");
  const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
  const courseDetailsSchema = useMemo(
    () => makeCourseDetailsSchema(),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [i18nInstance.language],
  );

  useCourseDetailsNavHeading();
  const isFun = useFunTheme();
  // Play puts the details column beside the outline only when the page has the
  // room for both, measured on the page itself, not the window (see the hook).
  const playBandRef = usePlayContentBand<HTMLDivElement>(usePlayTheme());
  // Fun on a laptop: the course's own video or image goes in the right column,
  // above the pick-up card, so the outline starts on the first screen.
  const funWide = useMediaQuery("(min-width: 1024px)");
  // Fun: the slide the outline marks as current, for the laptop side card.
  const [funCurrentSlide, setFunCurrentSlide] = useState<FunCurrentSlide | null>(null);

  // Coaching: with a subject or chapter open the outline is the page, and what
  // surrounds it steps aside (data-coach-drill, styles/coaching-theme.css).
  const isCoaching = useCoachingTheme();
  const coachDrill = useRouterState({ select: (s) => !!(s.location.search as { at?: string }).at }) && isCoaching;

  const router = useRouter();
  const searchParams = router.state.location.search;

  // Navigation helper function
  const navigateTo = (
    pathname: string,
    searchParamsObj: Record<string, string | undefined>,
  ) => router.navigate({ to: pathname, search: searchParamsObj });

  // Get selectedTab from route params, default to "ALL" if not provided
  const selectedTab = searchParams.selectedTab || "ALL";

  const {
    isLoading,
    updateLoadingState,
    handleModulesLoadingChange,
    handleRatingsLoadingChange,
  } = useCourseDetailsLoadingStates();

  const { instituteId, inviteCode, authToken } =
    useUserContext(updateLoadingState);

  // Enrollment state. Its service reads are memoized (30s TTL), so the two
  // instances on this route (page + course structure) share network calls.
  const {
    enrolledSessions: rawEnrolledSessions,
    addEnrolledSession,
    isLoading: isEnrollmentLoading,
  } = useEnrollmentStatus(instituteId);

  const { fetchedBatches, isBatchesFetched } = useInstituteAndBatches({
    instituteId,
    courseId: searchParams.courseId,
    updateLoadingState,
  });

  const paymentType = usePaymentType(instituteId);

  const form = useForm<CourseDetailsFormValues>({
    resolver: zodResolver(courseDetailsSchema),
    defaultValues: {
      courseData: {
        id: "",
        title: "",
        description: "",
        tags: [],
        imageUrl: "",
        courseStructure: 1,
        whatYoullLearn: "",
        whyLearn: "",
        whoShouldLearn: "",
        aboutTheCourse: "",
        packageName: "",
        status: "",
        isCoursePublishedToCatalaouge: false,
        coursePreviewImageMediaId: "",
        courseBannerMediaId: "",
        courseMediaId: "",
        courseHtmlDescription: "",
        instructors: [],
        sessions: [],
      },
      mockCourses: [],
    },
    mode: "onChange",
  });

  // Watch sessions so memos recompute when form.reset updates course data
  const watchedSessions = form.watch("courseData.sessions") || [];

  // Watch entire courseData to get stable reference for child components
  const watchedCourseData = form.watch();

  // Create a stable key based on session IDs to detect when data actually changes
  const sessionIdsKey = useMemo(
    () =>
      JSON.stringify(
        (watchedSessions || []).map(
          (s: { sessionDetails?: { id?: string } }) => s.sessionDetails?.id,
        ),
      ),
    [watchedSessions],
  );

  // Memoize the courseData to prevent new object reference on every render
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const stableCourseData = useMemo(() => watchedCourseData, [sessionIdsKey]);

  // Fetch single course details using the new scalable endpoint
  const { data: courseDetailsData, isLoading: isCourseDetailsLoading } =
    useSuspenseQuery(
      handleGetCourseInit({
        courseId: searchParams.courseId || "",
        instituteId: instituteId || "",
      }),
    );

  // Course depth from course-init API (so we show correct structure before form is reset)
  const courseStructureFromApi = getCourseDepthFromInit(courseDetailsData);

  // Subjects from course-init (first session, first level); used to call
  // modules-with-chapters and show content when form isn't ready
  const courseInitSubjectsFromCourseInit = useMemo(
    () => getFirstLevelSubjectsFromInit(courseDetailsData),
    [courseDetailsData],
  );

  // One enrolled-session list for everything on this page, with skeletal
  // entries (no package id) filled from course-init's package_sessions.
  const enrolledSessions = useMemo(
    () => fillEnrolledSessionsFromInit(rawEnrolledSessions, courseDetailsData),
    [rawEnrolledSessions, courseDetailsData],
  );

  // Find enrolled package_sessions for THIS course by matching student package_session_ids
  // against courseDetailsData.package_sessions (source of truth for level mapping)
  const enrolledPackageSessionsForCourse = useMemo(() => {
    const enrolledPkgSessionIds = (enrolledSessions || []).map((e) => e.id);

    const data = courseDetailsData as
      | { package_sessions?: PackageSessionSummary[] }
      | null
      | undefined;
    const packageSessions = Array.isArray(data?.package_sessions)
      ? data.package_sessions
      : [];

    // Match: only keep package_sessions the user is enrolled in
    return packageSessions.filter((ps) =>
      enrolledPkgSessionIds.includes(ps.id),
    );
  }, [enrolledSessions, courseDetailsData]);

  // Enrolled in THIS course (any batch). Drives the enrolled-first layout:
  // resume strip up top, shopper/marketing blocks demoted below content.
  const isEnrolledInCourseListed = useMemo(
    () =>
      (enrolledSessions || []).some(
        (enrolledSession) =>
          enrolledSession.package_dto.id === searchParams.courseId,
      ),
    [enrolledSessions, searchParams.courseId],
  );

  const {
    selectedSession,
    selectedLevel,
    selectedBatchId,
    levelOptions,
    packageSessionIdForCurrentLevel,
    sessionOptions,
    batchOptions,
    shouldShowBatchDropdown,
    handleBatchChange,
  } = useCourseSelection({
    form,
    courseId: searchParams.courseId,
    urlPackageSessionId: searchParams.packageSessionId,
    selectedTab,
    fetchedBatches,
    isBatchesFetched,
    courseDetailsData,
    enrolledSessions: enrolledSessions || [],
    enrolledPackageSessionsForCourse,
    isEnrollmentLoading,
    watchedSessions,
  });

  // Which content endpoints the outline may use for the selected batch. The
  // signed-in content routes serve only learners with a membership in that
  // exact package session, so the check is by package-session id, not by
  // course (a learner in one batch of a course is not in the others). Anyone
  // else gets the open outline the public course page uses. "pending" holds
  // the outline back until the enrolment list has loaded, so it never asks
  // the signed-in routes on a guess.
  // A batch the server refused lesson content for (the local enrolment list
  // can count a place that is not live, e.g. a purchase still unpaid) reads
  // the outline too, with a "join this course" notice.
  const refusedPackageSessionIds = useContentRefusalStore(
    (s) => s.refusedPackageSessionIds,
  );
  const contentRefused =
    !!packageSessionIdForCurrentLevel &&
    refusedPackageSessionIds.includes(packageSessionIdForCurrentLevel);
  // Refused by the server: not enrolled here, whatever the local list says.
  const isEnrolledInCourse = isEnrolledInCourseListed && !contentRefused;
  const contentAccess: CourseContentAccess = useMemo(() => {
    if (isEnrollmentLoading) return "pending";
    if (!packageSessionIdForCurrentLevel) return "outline";
    if (contentRefused) return "outline";
    return (enrolledSessions || []).some(
      (enrolled) => enrolled.id === packageSessionIdForCurrentLevel,
    )
      ? "enrolled"
      : "outline";
  }, [isEnrollmentLoading, packageSessionIdForCurrentLevel, enrolledSessions, contentRefused]);

  // Update course details loading state
  useEffect(() => {
    updateLoadingState("courseDetails", isCourseDetailsLoading);
  }, [isCourseDetailsLoading, updateLoadingState]);

  const {
    certificateUrl,
    showConfetti,
    completionPercentage,
    certificateThreshold,
    certificatesEnabled,
    certificateCriteriaMode,
    certificateEligibility,
    certificateIssued,
  } = useCertificateGeneration({
    packageSessionIdForCurrentLevel,
    courseDetailsData,
    searchParams,
  });

  useEffect(() => {
    const loadCourseData = async () => {
      if (
        (courseDetailsData as { course?: unknown } | null | undefined)?.course
      ) {
        try {
          const transformedData =
            await transformApiDataToCourseData(courseDetailsData);
          if (transformedData) {
            form.reset({
              courseData: transformedData,
              mockCourses: mockCourses,
            });
          }
        } catch {
          // Error transforming course data
        }
      }
    };

    loadCourseData();
  }, [courseDetailsData, form]);

  const [moduleStats, setModuleStats] = useState({
    totalModules: 0,
    totalChapters: 0,
    totalSubjects: 0,
  });

  // Calculate module statistics
  useEffect(() => {
    const currentSubjects = getSubjectDetails(
      form.getValues(),
      selectedSession,
      selectedLevel,
    );

    let totalModules = 0;
    let totalChapters = 0;
    const totalSubjects = currentSubjects.length;

    // Calculate modules and chapters for non-depth-5 courses
    if (form.getValues("courseData.courseStructure") !== 5) {
      currentSubjects.forEach((subject) => {
        const subj = subject as unknown as {
          modules?: Array<{ chapters?: Array<unknown> }>;
        };
        if (Array.isArray(subj.modules)) {
          totalModules += subj.modules.length;
          subj.modules.forEach((module) => {
            if (Array.isArray(module.chapters)) {
              totalChapters += module.chapters.length;
            }
          });
        }
      });
    }

    setModuleStats({
      totalModules,
      totalChapters,
      totalSubjects,
    });
  }, [selectedSession, selectedLevel, form]);

  // Fun skin: the header band counts modules and chapters at every depth, from
  // the outline the structure block loads (the stats above come from the form,
  // whose subjects carry no modules below depth 5).
  const [funStructureCounts, setFunStructureCounts] = useState<{
    modules: number;
    chapters: number;
  } | null>(null);

  // Function to update module statistics for depth 5 courses
  const updateModuleStats = (
    modulesData: Record<string, Array<{ chapters?: Array<unknown> }>>,
  ) => {
    if (form.getValues("courseData.courseStructure") === 5) {
      let totalModules = 0;
      let totalChapters = 0;

      Object.values(modulesData).forEach((modules) => {
        totalModules += modules.length;
        modules.forEach((module) => {
          if (module.chapters) {
            totalChapters += module.chapters.length;
          }
        });
      });

      setModuleStats((prev) => ({
        ...prev,
        totalModules,
        totalChapters,
      }));
    }
  };

  const funUpdateModuleStats = (
    modulesData: Record<string, Array<{ chapters?: Array<unknown> }>>,
  ) => {
    updateModuleStats(modulesData);
    let modules = 0;
    let chapters = 0;
    Object.values(modulesData).forEach((list) => {
      modules += list.length;
      list.forEach((mod) => {
        chapters += mod.chapters?.length ?? 0;
      });
    });
    setFunStructureCounts({ modules, chapters });
  };

  const slideCountQuery = useQuery({
    ...handleGetSlideCountDetails(packageSessionIdForCurrentLevel || ""),
    enabled: !!packageSessionIdForCurrentLevel,
  });

  // Update slide count loading state
  useEffect(() => {
    updateLoadingState("slideCount", slideCountQuery.isLoading);
  }, [slideCountQuery.isLoading, updateLoadingState]);

  // Fetch single course details to derive author/read time if needed
  const singleCourseQuery = useQuery({
    ...handleGetCourseDetails({
      packageId: (searchParams.courseId as string) || "",
    }),
    enabled: !!searchParams.courseId,
  });

  // read_time_in_minutes from package detail API (correct source of truth)
  const backendReadTimeMinutes = useMemo(
    () => extractReadTimeMinutes(singleCourseQuery.data),
    [singleCourseQuery.data],
  );

  // Custom slide count calculation to handle special document types
  const processedSlideCounts = useMemo(
    () =>
      processSlideCounts(
        slideCountQuery.data as SlideCountType[] | null,
        tSlideCounts,
      ),
    [slideCountQuery.data, tSlideCounts],
  );

  usePaymentStatusSync({
    packageSessionIdForCurrentLevel,
    authToken,
    courseId: searchParams.courseId,
    selectedSession,
    selectedLevel,
    sessionOptions,
    levelOptions,
    enrolledSessions: enrolledSessions || [],
    addEnrolledSession,
    form,
  });

  const {
    showCourseConfiguration,
    hideTags,
    overviewVisible,
    hideAuthorName,
    hideOverviewCard,
    hideProgressCard,
    showInstructors,
    enrolledLayout,
    chapterOpensFirstSlide: chapterOpensFirstSlideSetting,
    catalogueTemplateTag,
    contentCardImageFit,
  } = useCourseDisplaySettings();

  const {
    enrollmentDialogOpen,
    setEnrollmentDialogOpen,
    donationDialogOpen,
    setDonationDialogOpen,
    pendingApprovalDialogOpen,
    setPendingApprovalDialogOpen,
    handleEnrollmentSuccess,
    handleNavigationToSlides,
    handleDonationEnrollmentSuccess,
    onEnrollmentClick,
  } = useEnrollmentActions({
    form,
    courseId: searchParams.courseId,
    navigateTo,
    selectedSession,
    selectedLevel,
    sessionOptions,
    levelOptions,
    packageSessionIdForCurrentLevel,
    addEnrolledSession,
    authToken,
    paymentType,
  });

  // "contentOnly" strips this page down to the Content Structure card: no
  // right-hand overview card, no description/tags/media, no highlights or
  // enrollment configuration.
  //
  // This does NOT need a second `isEnrolledInCourse` check. THIS route is the
  // post-enrollment surface — the shopper-facing page is /courses/course-details
  // plus the catalogue, which are different components this setting never
  // touches. Gating on enrollment here only added a way for the setting to look
  // broken: enrolledSessions is merged from a Capacitor Preferences snapshot
  // and a learner-packages search, and legitimately comes back empty (or with a
  // package_dto.id that doesn't match) often enough that admins would flip the
  // toggle and see no change. Knowing the layout without waiting on that fetch
  // also lets the loading skeleton below match the layout it's loading into.
  const contentOnly = enrolledLayout === "contentOnly";

  // Opening a chapter straight into the viewer is its own preference, not a
  // fact about the layout — a full-page institute may still want the shortcut,
  // and a content-only one may still want the slide list. Unset follows the
  // layout so today's behaviour is unchanged either way.
  const chapterOpensFirstSlide = chapterOpensFirstSlideSetting ?? contentOnly;

  const hasRightSidebar = !contentOnly;

  const primaryInstructorName = derivePrimaryInstructorName({
    formInstructors: form.getValues("courseData").instructors as unknown as
      | Array<{ name?: string; full_name?: string }>
      | undefined,
    packageDetailData: singleCourseQuery.data,
    courseInitData: courseDetailsData,
  });

  // Show loading until essential data is ready; defer packageSessionId-dependent UI below
  if (isLoading || !instituteId || !courseDetailsData) {
    // Match the skeleton to the layout it resolves into — a full-page branded
    // spinner ahead of a title-plus-one-card page reads as a much heavier load
    // than it is, and makes the content visibly jump when it lands.
    if (isFun) return <FunCourseBandSkeleton />;
    return contentOnly ? (
      <ContentOnlyCourseDetailsSkeleton />
    ) : (
      <CourseDetailsSkeleton />
    );
  }

  // Fun skin header band: the batch's percent from any entry path, and the
  // level counts the sidebar would show (placeholder levels dropped).
  const funDepth =
    courseStructureFromApi ?? stableCourseData?.courseData?.courseStructure ?? 5;
  const funCourseData = isFun ? form.getValues("courseData") : null;
  const funPreviewImage = funCourseData?.coursePreviewImageMediaId ?? "";
  const funCourseId = String(searchParams.courseId ?? "");
  // The list's percent in the link counts only where it can be trusted: a 0
  // from the All tab may be a course the learner never joined.
  const funSearchPercent = listSnapshotPercent(
    typeof selectedTab === "string" ? selectedTab : null,
    searchParams.percentageCompleted,
  );
  // The session as the institute typed it (the select's label re-cases it),
  // so the band reads the same as the Learn row.
  const funSessionName =
    funCourseData?.sessions?.find(
      (s) => s.sessionDetails?.id === selectedSession,
    )?.sessionDetails?.session_name ??
    sessionOptions?.find((o) => o.value === selectedSession)?.label;

  return (
    <>
      {/* Donation Dialog for Enrollment */}
      <DonationDialog
        open={donationDialogOpen}
        onOpenChange={setDonationDialogOpen}
        packageSessionId={packageSessionIdForCurrentLevel || ""}
        instituteId={instituteId || ""}
        token={authToken}
        courseTitle={form.getValues("courseData").title}
        inviteCode={inviteCode}
        mode="enrollment"
        isUserEnrolled={false} // User is not enrolled yet in enrollment mode
        onEnrollmentSuccess={handleDonationEnrollmentSuccess}
      />

      {/* Enrollment Payment Dialog for Non-Donation Payment Types */}
      <EnrollmentPaymentDialog
        open={enrollmentDialogOpen}
        onOpenChange={setEnrollmentDialogOpen}
        packageSessionId={packageSessionIdForCurrentLevel || ""}
        instituteId={instituteId || ""}
        token={authToken}
        courseTitle={form.getValues("courseData").title}
        inviteCode={inviteCode}
        onEnrollmentSuccess={handleEnrollmentSuccess}
        onNavigateToSlides={handleNavigationToSlides}
      />

      {/* Pending Approval Dialog for Free Enrollments */}
      <EnrollmentPendingApprovalDialog
        open={pendingApprovalDialogOpen}
        onOpenChange={setPendingApprovalDialogOpen}
        courseTitle={form.getValues("courseData").title}
      />

      <div
        data-coach-drill={coachDrill ? "" : undefined}
        className={
          isFun
            ? "min-h-screen bg-background relative w-full max-w-full fun-course-page"
            : "min-h-screen bg-background relative w-full max-w-full corp:bg-transparent dflt:bg-transparent"
        }
      >
        {/* Course Header */}
        {isFun && funCourseData ? (
          <>
            <FunCourseBand
              courseId={funCourseId}
              title={funCourseData.title}
              eyebrow={levelSessionLine(
                levelOptions?.find((o) => o.value === selectedLevel)?.label,
                funSessionName,
              )}
              summary={contentOnly ? "" : plainText(funCourseData.description)}
              imageUrl={/^https?:\/\//i.test(funPreviewImage) ? funPreviewImage : null}
              counts={courseSizeCounts({
                depth: funDepth,
                subjects: getSubjectDetails(
                  form.getValues(),
                  selectedSession,
                  selectedLevel,
                ).length,
                modules: funStructureCounts?.modules ?? moduleStats.totalModules,
                chapters: funStructureCounts?.chapters ?? moduleStats.totalChapters,
                slides: totalSlides(processedSlideCounts),
              })}
              percent={courseHeaderPercent(
                courseDetailsData,
                packageSessionIdForCurrentLevel,
                funSearchPercent,
                isEnrolledInCourse,
              )}
              hidePercent={hideProgressCard}
            />
            {!contentOnly && !(funWide && hasRightSidebar) && (
              <CourseHeader
                courseData={funCourseData}
                minimal={false}
                hideTags
                mediaOnly
              />
            )}
          </>
        ) : coachDrill ? null : (
          <CourseHeader
            courseData={form.getValues("courseData")}
            showConfetti={showConfetti}
            minimal={contentOnly}
            hideTags={hideTags}
          />
        )}

        {/* Main Content Container */}
        <div ref={playBandRef} className="relative z-10 w-full px-2 sm:px-0 py-2 lg:py-3 corp:px-0 dflt:px-0">
          {/* The pw-* classes are Play's: with the side menu open a 1024px
              window leaves this grid about 690px, and a third of that folded
              every heading in the details column onto two lines. Below 840px
              of room the column goes under the outline instead. */}
          <div
            className={`grid grid-cols-1 ${
              hasRightSidebar ? "lg:grid-cols-3 pw-compact:grid-cols-1 pw-md-only:grid-cols-1 pw-lg:grid-cols-3" : ""
            } gap-3`}
          >
            {/* Left Column - Course Content (3/4) */}
            <div
              className={`${hasRightSidebar ? "lg:col-span-2 pw-compact:col-span-1 pw-md-only:col-span-1 pw-lg:col-span-2" : ""} space-y-3${isCoaching ? " coach-main" : ""}`}
            >
              {/* Certificate Completion Banner - Show above course structure if threshold is met */}
              <CertificateCompletionBanner
                certificateUrl={certificateUrl}
                courseTitle={form.getValues("courseData").title}
                sessionLabel={
                  sessionOptions?.find((o) => o.value === selectedSession)
                    ?.label
                }
                levelLabel={
                  levelOptions?.find((o) => o.value === selectedLevel)?.label
                }
                percentageCompleted={completionPercentage}
                threshold={
                  // A marks-only course issues regardless of progress, and a
                  // certificate the learner already holds is always shown, so
                  // the banner must not hide either behind the progress bar.
                  certificateCriteriaMode === "SCORE" || certificateIssued
                    ? 0
                    : certificateThreshold
                }
              />

              {/* Courses earned by test marks: what is still left to do. */}
              <CertificateRequirementsCard
                eligibility={certificateEligibility}
                hasCertificate={!!certificateUrl}
              />

              {/* The website's course page for this course (institute opt-in
                  via courseDetails.catalogueTemplateTag), so the app reads like
                  the site. Renders nothing for a course without a template. */}
              {catalogueTemplateTag && (
                <CatalogueCourseTemplate
                  instituteId={instituteId || ""}
                  courseId={searchParams.courseId || ""}
                  tagName={catalogueTemplateTag}
                />
              )}

              {/* Enrolled learners see content first (header → resume strip →
                  tabs); shopper/marketing blocks (highlights, configuration)
                  are demoted below the content. Non-enrolled shoppers keep the
                  original marketing-first order. */}
              {(() => {
                // Course highlights (collapsed by default) — admin-authored
                // overview copy; leads for shoppers, demoted for enrolled.
                const highlightsBlock = (
                  <CourseDetailsCollapsible
                    courseData={form.getValues("courseData")}
                    showInstructors={showInstructors}
                  />
                );

                // Course Enrollment Configuration. In the content-only
                // layout the same card renders as the Class/Section picker
                // alone, and hides itself when there is only one batch.
                const enrollmentBlock = (
                  <CourseEnrollment
                    showCourseConfiguration={showCourseConfiguration}
                    batchPickerOnly={contentOnly}
                    selectedTab={selectedTab}
                    sessionOptions={sessionOptions || []}
                    levelOptions={levelOptions || []}
                    batchOptions={batchOptions}
                    selectedSession={selectedSession}
                    selectedLevel={selectedLevel}
                    selectedBatchId={selectedBatchId}
                    shouldShowBatchDropdown={shouldShowBatchDropdown}
                    enrolledSessions={enrolledSessions || []}
                    courseId={searchParams.courseId || ""}
                    hasRightSidebar={hasRightSidebar}
                    paymentType={paymentType}
                    certificateUrl={certificateUrl}
                    packageSessionIdForCurrentLevel={
                      packageSessionIdForCurrentLevel
                    }
                    onBatchChange={handleBatchChange}
                    onEnrollmentClick={onEnrollmentClick}
                  />
                );

                // Course Structure (always rendered; internal logic will adapt to enrollment/public)
                const structureBlock = (
                  <div
                    className={isCoaching ? "coach-structure" : "animate-fade-in-up"}
                    style={{ animationDelay: "0.2s" }}
                  >
                    {/* Live AI Tutor entry (renders nothing unless the course is prepared) */}
                    <TutorEntryCard
                      courseId={searchParams.courseId || ""}
                      packageSessionId={packageSessionIdForCurrentLevel || ""}
                      selectedTab={searchParams.selectedTab}
                    />
                    {/* Class boards the teacher shared with this batch (renders nothing when there are none) */}
                    <ClassBoardsEntryCard
                      packageSessionId={packageSessionIdForCurrentLevel || ""}
                      courseId={funCourseId}
                      selectedTab={typeof selectedTab === "string" ? selectedTab : undefined}
                    />
                    {/* Study companions for this course (renders nothing when the learner has none here) */}
                    {isEnrolledInCourse && <CourseCompanions courseId={funCourseId} />}
                    {/* How well the learner knows each chapter + review what is due (renders nothing before any answers) */}
                    {isEnrolledInCourse && <ChapterMasteryPanel courseId={funCourseId} />}
                    {contentRefused && (
                      <div
                        role="status"
                        className="mb-3 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-900"
                      >
                        <p className="font-semibold">
                          {tLayout("contentAccess.notEnrolled.heading", { course: courseTerm })}
                        </p>
                        <p>{tLayout("contentAccess.notEnrolled.body", { course: courseTerm })}</p>
                      </div>
                    )}
                    <div className="coach-outline-slot contents">
                    <CourseStructureDetails
                      selectedSession={selectedSession}
                      selectedLevel={selectedLevel}
                      courseStructure={
                        courseStructureFromApi ??
                        stableCourseData?.courseData?.courseStructure ??
                        5
                      }
                      courseData={stableCourseData}
                      packageSessionId={packageSessionIdForCurrentLevel || ""}
                      selectedTab={selectedTab}
                      updateModuleStats={isFun ? funUpdateModuleStats : updateModuleStats}
                      isEnrolledInCourse={isEnrolledInCourse}
                      contentAccess={contentAccess}
                      contentOnly={contentOnly}
                      chapterOpensFirstSlide={chapterOpensFirstSlide}
                      contentCardImageFit={contentCardImageFit}
                      onLoadingChange={handleModulesLoadingChange}
                      courseInitSubjects={courseInitSubjectsFromCourseInit}
                      {...(paymentType && { paymentType })}
                      {...(isFun && { onFunCurrentSlide: setFunCurrentSlide, funHideProgress: hideProgressCard })}
                      {...(isCoaching && { funHideProgress: hideProgressCard })}
                    />
                    </div>
                  </div>
                );

                // Content-only: the structure card is the whole page. The
                // autopay-cancel block stays — it self-hides unless this course
                // has a live mandate, and burying a cancel control behind a
                // display preference is not a layout decision to make for the
                // learner.
                if (contentOnly) {
                  return (
                    <>
                      {enrollmentBlock}
                      {structureBlock}
                      {!shouldHidePaidPurchaseUI() && (
                        <CourseSubscriptionCancel
                          instituteId={instituteId || ""}
                          packageSessionId={
                            packageSessionIdForCurrentLevel || undefined
                          }
                        />
                      )}
                    </>
                  );
                }

                return isEnrolledInCourse ? (
                  <>
                    {structureBlock}
                    {enrollmentBlock}
                    {/* Cancel autopay — self-hides unless this course has an active
                        mandate. Hidden on native iOS (reader mode): it surfaces a
                        subscription bought on the web; managed there (Apple 3.1.1). */}
                    {!shouldHidePaidPurchaseUI() && (
                      <CourseSubscriptionCancel
                        instituteId={instituteId || ""}
                        packageSessionId={
                          packageSessionIdForCurrentLevel || undefined
                        }
                      />
                    )}
                    {highlightsBlock}
                  </>
                ) : (
                  <>
                    {highlightsBlock}
                    {enrollmentBlock}
                    {structureBlock}
                  </>
                );
              })()}
            </div>

            {/* Right Column - Course Stats Sidebar (1/4). Dropped entirely in
                the content-only layout — that card is what "hide the author and
                the right-side details" refers to. */}
            {hasRightSidebar && (
              <div className={isCoaching ? "coach-aside lg:col-span-1" : "lg:col-span-1"}>
                <div
                  className={
                    isFun
                      ? `sticky top-24 self-start ${courseColourClass(funCourseId)}`
                      : "sticky top-24 self-start"
                  }
                >
                  {isFun && funWide && funCourseData && (
                    <div className="fun-course-rail-media">
                      <CourseHeader
                        courseData={funCourseData}
                        minimal={false}
                        hideTags
                        mediaOnly
                      />
                    </div>
                  )}
                  {isFun && <FunPickUpCard current={funCurrentSlide} />}
                  <CourseSidebar
                    hasRightSidebar={hasRightSidebar}
                    levelOptions={levelOptions}
                    selectedLevel={selectedLevel}
                    slideCountQuery={slideCountQuery}
                    overviewVisible={overviewVisible}
                    hideAuthorName={hideAuthorName}
                    hideOverviewCard={hideOverviewCard}
                    hideProgressCard={hideProgressCard}
                    processedSlideCounts={processedSlideCounts}
                    moduleStats={moduleStats}
                    currentSubjects={getSubjectDetails(
                      form.getValues(),
                      selectedSession,
                      selectedLevel,
                    )}
                    // Same resolution as the structure block below: the form's
                    // courseStructure is still its placeholder until the reset
                    // lands, and the sidebar now hides level counts by depth.
                    courseStructure={
                      courseStructureFromApi ??
                      stableCourseData?.courseData?.courseStructure ??
                      5
                    }
                    instructorsCount={
                      form.getValues("courseData").instructors.length
                    }
                    primaryInstructorName={primaryInstructorName}
                    backendReadTimeMinutes={backendReadTimeMinutes || undefined}
                    selectedTab={selectedTab}
                    selectedSession={selectedSession}
                    enrolledSessions={enrolledSessions || []}
                    courseId={searchParams.courseId || ""}
                    paymentType={paymentType}
                    packageSessionIdForCurrentLevel={
                      packageSessionIdForCurrentLevel
                    }
                    percentageCompleted={completionPercentage}
                    certificatesEnabled={certificatesEnabled}
                    certificateCriteriaMode={certificateCriteriaMode}
                    onEnrollmentClick={onEnrollmentClick}
                    onRatingsLoadingChange={handleRatingsLoadingChange}
                    {...(isFun && { hideEmptyRows: true })}
                  />
                </div>
              </div>
            )}
          </div>

          {/* Ratings Component — the single-column fallback for layouts with no
              right-hand card. The content-only layout also has no right card
              but deliberately wants nothing but the structure, so it opts out. */}
          {!hasRightSidebar && !contentOnly && packageSessionIdForCurrentLevel && (
            <div
              className="mt-6 lg:mt-8 animate-fade-in-up"
              style={{ animationDelay: "0.8s" }}
            >
              <CourseDetailsRatingsComponent
                packageSessionId={packageSessionIdForCurrentLevel}
                onLoadingChange={handleRatingsLoadingChange}
              />
            </div>
          )}
        </div>
      </div>
    </>
  );
};
