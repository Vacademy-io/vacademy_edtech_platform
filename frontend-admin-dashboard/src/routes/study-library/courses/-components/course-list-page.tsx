import type { AllCourseFilters, AllCoursesApiResponse } from './course-material';
import type { CourseItem } from './course-material';
import type { UserRolesDataEntry } from '@/types/dashboard/user-roles';
import {
    Select,
    SelectTrigger,
    SelectValue,
    SelectContent,
    SelectItem,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { Funnel, X, Package, ListBullets } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { MyPagination } from '@/components/design-system/pagination';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    Accordion,
    AccordionContent,
    AccordionItem,
    AccordionTrigger,
} from '@/components/ui/accordion';
import { Badge } from '@/components/ui/badge';
import { compareByNameNatural, convertCapitalToTitleCase } from '@/lib/utils';
import { Sheet, SheetContent, SheetHeader, SheetTitle, SheetTrigger } from '@/components/ui/sheet';
import { useIsMobile } from '@/hooks/use-mobile';
import { useState, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { CourseCard } from './course-card';
import { Segmented } from '@/components/design-system/segmented';
import { EmptyState } from '@/components/design-system/empty-state';

interface CourseListPageProps {
    selectedFilters: AllCourseFilters;
    setSelectedFilters: React.Dispatch<React.SetStateAction<AllCourseFilters>>;
    handleClearAll: () => void;
    handleApply: () => void;
    levels: Array<{ id: string; name: string }>;
    handleLevelChange: (levelId: string) => void;
    handleSessionChange: (sessionId: string) => void;
    tags: string[];
    accessControlUsers: UserRolesDataEntry[];
    handleUserChange: (userId: string) => void;
    handleTagChange: (tagValue: string) => void;
    searchValue: string;
    setSearchValue: React.Dispatch<React.SetStateAction<string>>;
    handleSearchChange: (e: React.ChangeEvent<HTMLInputElement>) => void;
    handleSearchKeyDown: (e: React.KeyboardEvent<HTMLInputElement>) => void;
    sortBy: string;
    setSortBy: React.Dispatch<React.SetStateAction<string>>;
    allCourses: AllCoursesApiResponse | null;
    courseImageUrls: Record<string, string>;
    instructorProfilePicUrls: Record<string, string>;
    isLoadingImages: boolean;
    handleCourseDelete: (courseId: string) => void;
    page: number;
    handlePageChange: (newPage: number) => void;
    deletingCourseId: string | null;
    showDeleteButton?: boolean;
    /** When true, hide the filters section (e.g. for faculty users with restricted access) */
    hideFilters?: boolean;
    /** When true, render the ACTIVE enrolled-student count on each course card. */
    showEnrolledStudentCount?: boolean;
}

const CourseListPage = ({
    selectedFilters,
    setSelectedFilters,
    handleClearAll,
    handleApply,
    levels,
    handleLevelChange,
    handleSessionChange,
    tags,
    accessControlUsers,
    handleUserChange,
    handleTagChange,
    searchValue,
    setSearchValue,
    handleSearchChange,
    handleSearchKeyDown,
    sortBy,
    setSortBy,
    allCourses,
    courseImageUrls,
    instructorProfilePicUrls,
    isLoadingImages,
    handleCourseDelete,
    page,
    handlePageChange,
    deletingCourseId,
    showDeleteButton = true,
    hideFilters = false,
    showEnrolledStudentCount = false,
}: CourseListPageProps) => {
    const { t } = useTranslation('courseList');
    const navigate = useNavigate();
    const isMobile = useIsMobile();
    const [isFilterOpen, setIsFilterOpen] = useState(false);
    const [isDesktopFilterOpen, setIsDesktopFilterOpen] = useState(false);
    const { instituteDetails } = useInstituteDetailsStore();

    const sessions = useMemo(
        () =>
            (instituteDetails?.sessions ?? [])
                .filter((s) => s.status !== 'DELETED')
                .map((s) => ({ id: s.id, name: s.session_name }))
                // Natural sort so "2024-25" precedes "2025-26" and numeric
                // batch names read in order, like the Levels filter.
                .sort(compareByNameNatural),
        [instituteDetails]
    );

    const isDefaultName = (name?: string | null) => !name || name.toLowerCase() === 'default';

    const packageView = selectedFilters.package_view;

    // Group courses by package ID when in package view
    const groupedCourses = useMemo(() => {
        if (!packageView || !allCourses?.content) return null;
        const groups = new Map<string, CourseItem[]>();
        allCourses.content.forEach((course) => {
            const existing = groups.get(course.id) || [];
            existing.push(course);
            groups.set(course.id, existing);
        });
        return groups;
    }, [allCourses, packageView]);

    // Count active filters
    const activeFilterCount =
        selectedFilters.level_ids.length +
        selectedFilters.tag.length +
        selectedFilters.faculty_ids.length +
        selectedFilters.session_ids.length;

    // Filter sidebar content - reused between mobile sheet and desktop sidebar
    const FilterContent = ({ onClose }: { onClose?: () => void } = {}) => (
        <div className="flex h-full flex-col gap-2">
            <div className="mb-1 flex items-center justify-between">
                <div className="flex items-center gap-2">
                    <Funnel size={16} className="text-neutral-500" />
                    <div className="text-base font-semibold">{t('filters')}</div>
                    {activeFilterCount > 0 && (
                        <Badge variant="secondary" className="h-5 px-1.5 text-2xs">
                            {activeFilterCount}
                        </Badge>
                    )}
                </div>
                <div className="flex items-center gap-1">
                    {activeFilterCount > 0 && (
                        <button
                            className="rounded px-2 py-1 text-xs font-medium text-neutral-500 transition-colors hover:text-primary-500"
                            onClick={handleClearAll}
                            type="button"
                        >
                            {t('clear')}
                        </button>
                    )}
                    {onClose && (
                        <button
                            className="rounded p-1 text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700"
                            onClick={onClose}
                            type="button"
                            aria-label={t('closeFilters')}
                        >
                            <X size={16} />
                        </button>
                    )}
                </div>
            </div>
            <Accordion type="multiple" defaultValue={[]} className="w-full">
                {/* Session filter. The heading comes from Naming Settings
                    (ContentTerms.Session) so an institute that calls sessions
                    "Batches" / "Academic Years" sees its own word here, exactly
                    like the Levels / Teachers headings below. Multi-select —
                    the catalog API takes `session_ids: string[]`. */}
                {sessions.length > 0 && (
                    <AccordionItem value="sessions" className="border-b-0">
                        <AccordionTrigger className="py-2 hover:no-underline">
                            <div className="flex items-center gap-2">
                                <span className="text-sm font-semibold">
                                    {getTerminologyPlural(ContentTerms.Session, SystemTerms.Session)}
                                </span>
                                {selectedFilters.session_ids.length > 0 && (
                                    <Badge variant="secondary" className="h-5 px-1.5 text-2xs">
                                        {selectedFilters.session_ids.length}
                                    </Badge>
                                )}
                            </div>
                        </AccordionTrigger>
                        <AccordionContent className="pb-2">
                            <div className="flex flex-col gap-2">
                                {sessions.map((session) => (
                                    <label
                                        key={session.id}
                                        className="group flex cursor-pointer items-center gap-2"
                                    >
                                        <input
                                            type="checkbox"
                                            checked={selectedFilters.session_ids.includes(
                                                session.id
                                            )}
                                            onChange={() => handleSessionChange(session.id)}
                                            className="scale-110 accent-primary-500 transition-transform"
                                        />
                                        <span className="text-sm transition-colors group-hover:text-primary-500">
                                            {session.name}
                                        </span>
                                    </label>
                                ))}
                            </div>
                        </AccordionContent>
                    </AccordionItem>
                )}

                <AccordionItem value="levels" className="border-b-0">
                    <AccordionTrigger className="py-2 hover:no-underline">
                        <div className="flex items-center gap-2">
                            <span className="text-sm font-semibold">
                                {getTerminologyPlural(ContentTerms.Level, SystemTerms.Level)}
                            </span>
                            {selectedFilters.level_ids.length > 0 && (
                                <Badge variant="secondary" className="h-5 px-1.5 text-2xs">
                                    {selectedFilters.level_ids.length}
                                </Badge>
                            )}
                        </div>
                    </AccordionTrigger>
                    <AccordionContent className="pb-2">
                        <div className="flex flex-col gap-2">
                            {levels.map((level: { id: string; name: string }) => (
                                <label
                                    key={level.id}
                                    className="group flex cursor-pointer items-center gap-2"
                                >
                                    <input
                                        type="checkbox"
                                        checked={selectedFilters.level_ids.includes(level.id)}
                                        onChange={() => handleLevelChange(level.id)}
                                        className="scale-110 accent-primary-500 transition-transform"
                                    />
                                    <span className="text-sm transition-colors group-hover:text-primary-500">
                                        {convertCapitalToTitleCase(level.name)}
                                    </span>
                                </label>
                            ))}
                            {levels.length === 0 && (
                                <div className="py-1 text-xs italic text-neutral-500">
                                    {t('noOptionsAvailable')}
                                </div>
                            )}
                        </div>
                    </AccordionContent>
                </AccordionItem>

                {tags.length > 0 && (
                    <AccordionItem value="tags" className="border-b-0">
                        <AccordionTrigger className="py-2 hover:no-underline">
                            <div className="flex items-center gap-2">
                                <span className="text-sm font-semibold">
                                    {getTerminology(
                                        ContentTerms.PopularTag,
                                        SystemTerms.PopularTag
                                    )}
                                </span>
                                {selectedFilters.tag.length > 0 && (
                                    <Badge variant="secondary" className="h-5 px-1.5 text-2xs">
                                        {selectedFilters.tag.length}
                                    </Badge>
                                )}
                            </div>
                        </AccordionTrigger>
                        <AccordionContent className="pb-2">
                            <div className="flex flex-col gap-2">
                                {tags.map((tagValue: string) => (
                                    <label
                                        key={tagValue}
                                        className="group flex cursor-pointer items-center gap-2"
                                    >
                                        <input
                                            type="checkbox"
                                            checked={selectedFilters.tag.includes(tagValue)}
                                            onChange={() => handleTagChange(tagValue)}
                                            className="scale-110 accent-primary-500 transition-transform"
                                        />
                                        <span className="text-sm transition-colors group-hover:text-primary-500">
                                            {convertCapitalToTitleCase(tagValue)}
                                        </span>
                                    </label>
                                ))}
                            </div>
                        </AccordionContent>
                    </AccordionItem>
                )}

                {Array.isArray(accessControlUsers) && accessControlUsers.length > 0 && (
                    <AccordionItem value="teachers" className="border-b-0">
                        <AccordionTrigger className="py-2 hover:no-underline">
                            <div className="flex items-center gap-2">
                                <span className="text-sm font-semibold">
                                    {getTerminologyPlural(RoleTerms.Teacher, SystemTerms.Teacher)}
                                </span>
                                {selectedFilters.faculty_ids.length > 0 && (
                                    <Badge variant="secondary" className="h-5 px-1.5 text-2xs">
                                        {selectedFilters.faculty_ids.length}
                                    </Badge>
                                )}
                            </div>
                        </AccordionTrigger>
                        <AccordionContent className="pb-2">
                            <div className="flex flex-col gap-2">
                                {(accessControlUsers as UserRolesDataEntry[]).map(
                                    (user: UserRolesDataEntry) => (
                                        <label
                                            key={user.id}
                                            className="group flex cursor-pointer items-center gap-2"
                                        >
                                            <input
                                                type="checkbox"
                                                checked={selectedFilters.faculty_ids.includes(
                                                    user.id
                                                )}
                                                onChange={() => handleUserChange(user.id)}
                                                className="scale-110 accent-primary-500 transition-transform"
                                            />
                                            <span className="text-sm transition-colors group-hover:text-primary-500">
                                                {user.full_name}
                                            </span>
                                        </label>
                                    )
                                )}
                            </div>
                        </AccordionContent>
                    </AccordionItem>
                )}
            </Accordion>
            {activeFilterCount > 0 && (
                <div className="mt-auto border-t border-neutral-200 pt-3">
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        className="w-full"
                        onClick={() => {
                            handleApply();
                            if (isMobile) setIsFilterOpen(false);
                        }}
                        type="button"
                    >
                        {t('applyFilters')}
                    </MyButton>
                </div>
            )}
        </div>
    );

    const namesOf = (names: Array<string | null | undefined>) => [
        ...new Set(names.filter((name): name is string => !isDefaultName(name))),
    ];

    const cardProps = (course: CourseItem) => ({
        course,
        imageUrl: courseImageUrls[course.id],
        faceUrls: instructorProfilePicUrls,
        loadingImages: isLoadingImages,
        canManage: showDeleteButton,
        deleting: deletingCourseId === course.id,
        onDelete: () => handleCourseDelete(course.id),
        onOpen: () =>
            navigate({
                to: '/study-library/courses/course-details',
                search: {
                    courseId: course.id,
                    sessionId: course.session_id,
                    levelId: course.level_id,
                },
            }),
    });

    return (
        <>
            <div className="mt-4 flex w-full flex-col gap-4 lg:mt-6 lg:flex-row lg:gap-6">
                {/* Mobile Filter Button - hidden for faculty users */}
                {!hideFilters && (
                    <div className="flex items-center gap-2 lg:hidden">
                        <Sheet open={isFilterOpen} onOpenChange={setIsFilterOpen}>
                            <SheetTrigger asChild>
                                <MyButton
                                    buttonType="secondary"
                                    className="flex items-center gap-2"
                                >
                                    <Funnel size={18} />
                                    {t('filters')}
                                    {activeFilterCount > 0 && (
                                        <span className="ms-1 flex size-5 items-center justify-center rounded-full bg-primary-500 text-xs text-primary-foreground">
                                            {activeFilterCount}
                                        </span>
                                    )}
                                </MyButton>
                            </SheetTrigger>
                            <SheetContent side="left" className="w-[280px] overflow-y-auto p-4">
                                <SheetHeader className="mb-4">
                                    <SheetTitle>{t('filterCourses', { courses: getTerminologyPlural(ContentTerms.Course, SystemTerms.Course) })}</SheetTitle>
                                </SheetHeader>
                                <FilterContent onClose={() => setIsFilterOpen(false)} />
                            </SheetContent>
                        </Sheet>
                    </div>
                )}

                {/* Desktop Filter Section - hidden for faculty users, togglable */}
                {!hideFilters && isDesktopFilterOpen && (
                    <div className="sticky top-4 hidden h-fit min-w-[240px] max-w-[260px] flex-col gap-2 rounded-xl border border-neutral-200 bg-card p-4 lg:flex">
                        <FilterContent onClose={() => setIsDesktopFilterOpen(false)} />
                    </div>
                )}

                {/* Courses Section */}
                <div className="flex min-w-0 flex-1 flex-col gap-4">
                    {/* Search and Sort Row */}
                    <div className="flex w-full flex-col gap-3 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
                        {/* Desktop Filter Toggle - only shown when filter panel is closed */}
                        {!hideFilters && !isDesktopFilterOpen && (
                            <button
                                type="button"
                                onClick={() => setIsDesktopFilterOpen(true)}
                                className="hidden h-9 items-center gap-2 rounded-lg border border-neutral-200 bg-card px-3 text-body font-medium text-neutral-800 transition-colors hover:border-neutral-300 hover:bg-neutral-50 lg:flex"
                            >
                                <Funnel size={16} />
                                {t('filters')}
                                {activeFilterCount > 0 && (
                                    <Badge
                                        variant="secondary"
                                        className="ms-1 h-5 px-1.5 text-2xs"
                                    >
                                        {activeFilterCount}
                                    </Badge>
                                )}
                            </button>
                        )}
                        {/* Search Bar */}
                        <div className="relative flex-1 sm:max-w-xs">
                            {/* Search Icon */}
                            <span className="absolute left-3 top-1/2 -translate-y-1/2 text-neutral-400">
                                <svg
                                    width="18"
                                    height="18"
                                    fill="none"
                                    viewBox="0 0 24 24"
                                    stroke="currentColor"
                                >
                                    <path
                                        strokeLinecap="round"
                                        strokeLinejoin="round"
                                        strokeWidth="2"
                                        d="M21 21l-4.35-4.35m0 0A7.5 7.5 0 104.5 4.5a7.5 7.5 0 0012.15 12.15z"
                                    />
                                </svg>
                            </span>
                            <input
                                type="text"
                                value={searchValue}
                                onChange={handleSearchChange}
                                onKeyDown={handleSearchKeyDown}
                                placeholder={t('searchCourses', { courses: getTerminologyPlural(ContentTerms.Course, SystemTerms.Course) })}
                                className="w-full h-9 rounded-lg border border-neutral-200 px-9 text-body transition-colors focus:border-primary-400 focus:ring-2 focus:ring-primary-100"
                            />
                            {/* Cross Button (visible only if searchValue) */}
                            {searchValue && (
                                <button
                                    className="absolute end-2 top-1/2 -translate-y-1/2 rounded p-1 text-neutral-400 transition-transform"
                                    aria-label={t('clearSearch')}
                                    onClick={() => {
                                        setSearchValue('');
                                        setSelectedFilters((prev) => ({
                                            ...prev,
                                            search_by_name: '',
                                        }));
                                    }}
                                    type="button"
                                >
                                    <svg
                                        width="18"
                                        height="18"
                                        fill="none"
                                        viewBox="0 0 24 24"
                                        stroke="currentColor"
                                    >
                                        <path
                                            strokeLinecap="round"
                                            strokeLinejoin="round"
                                            strokeWidth="2"
                                            d="M6 18L18 6M6 6l12 12"
                                        />
                                    </svg>
                                </button>
                            )}
                        </div>
                        {/* View Toggle + Sort By */}
                        <div className="flex items-center justify-between gap-4 sm:justify-end">
                            <Segmented
                                label={t('view.label')}
                                value={packageView ? 'grouped' : 'separate'}
                                onChange={(view) =>
                                    setSelectedFilters((prev) => ({
                                        ...prev,
                                        package_view: view === 'grouped',
                                    }))
                                }
                                options={[
                                    {
                                        value: 'grouped',
                                        icon: Package,
                                        title: t('view.grouped', {
                                            course: getTerminology(
                                                ContentTerms.Course,
                                                SystemTerms.Course
                                            ),
                                        }),
                                    },
                                    {
                                        value: 'separate',
                                        icon: ListBullets,
                                        title: t('view.separate', {
                                            batch: getTerminology(
                                                ContentTerms.Batch,
                                                SystemTerms.Batch
                                            ),
                                        }),
                                    },
                                ]}
                            />
                            <div className="flex items-center gap-2">
                                <span className="text-sm font-medium text-neutral-600">
                                    {t('sortBy')}
                                </span>
                                <Select value={sortBy} onValueChange={setSortBy}>
                                    <SelectTrigger className="w-[110px]">
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="oldest">{t('oldest')}</SelectItem>
                                        <SelectItem value="newest">{t('newest')}</SelectItem>
                                    </SelectContent>
                                </Select>
                            </div>
                        </div>
                    </div>

                    {/* Course Grid - Responsive columns */}
                    <div
                        className={`grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 ${
                            isDesktopFilterOpen
                                ? 'lg:grid-cols-2 xl:grid-cols-3'
                                : 'lg:grid-cols-3 xl:grid-cols-4'
                        }`}
                    >
                        {packageView && groupedCourses && groupedCourses.size > 0 ? (
                            Array.from(groupedCourses.entries()).map(([packageId, rows]) => {
                                const course = rows[0]!;
                                return (
                                    <CourseCard
                                        key={packageId}
                                        {...cardProps(course)}
                                        name={convertCapitalToTitleCase(course.package_name)}
                                        levels={namesOf(rows.map((r) => r.level_name)).map(
                                            convertCapitalToTitleCase
                                        )}
                                        sessions={namesOf(rows.map((r) => r.session_name))}
                                        enrolledCount={
                                            showEnrolledStudentCount
                                                ? rows.reduce(
                                                      (sum, r) =>
                                                          sum + (r.enrolled_student_count ?? 0),
                                                      0
                                                  )
                                                : undefined
                                        }
                                    />
                                );
                            })
                        ) : Array.isArray(allCourses?.content) &&
                          (allCourses?.content?.length ?? 0) > 0 ? (
                            allCourses?.content?.map((course: CourseItem) => (
                                <CourseCard
                                    key={`${course.id}-${course.package_session_id}`}
                                    {...cardProps(course)}
                                    name={[course.package_name, course.package_session_name]
                                        .filter((part): part is string => !!part)
                                        .map(convertCapitalToTitleCase)
                                        .join(' ')}
                                    levels={namesOf([course.level_name]).map(
                                        convertCapitalToTitleCase
                                    )}
                                    sessions={namesOf([course.session_name])}
                                    enrolledCount={
                                        showEnrolledStudentCount
                                            ? course.enrolled_student_count ?? 0
                                            : undefined
                                    }
                                />
                            ))
                        ) : (
                            <EmptyState
                                className="col-span-full"
                                title={t('noCoursesFound', {
                                    courses: getTerminologyPlural(
                                        ContentTerms.Course,
                                        SystemTerms.Course
                                    ),
                                })}
                            />
                        )}
                    </div>
                    <MyPagination
                        currentPage={page}
                        totalPages={allCourses?.totalPages || 0}
                        onPageChange={handlePageChange}
                    />
                </div>
            </div>
        </>
    );
};

export default CourseListPage;
