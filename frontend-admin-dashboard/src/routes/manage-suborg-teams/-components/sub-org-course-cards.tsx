import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { BookOpen, GraduationCap } from '@phosphor-icons/react';
import { Badge } from '@/components/ui/badge';
import { getPublicUrl } from '@/services/upload_file';
import { MyButton } from '@/components/design-system/button';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

export interface SubOrgCourse {
    id: string;
    label: string;
}

interface Props {
    courses: SubOrgCourse[];
    /** How many of this sub-org's learners are enrolled, per package session id. */
    learnerCountByCourse: Map<string, number>;
}

const isDefaultName = (name?: string | null) =>
    !name || name.trim().toLowerCase() === 'default';

/** Grid of cards, one per course the sub-org has access to. */
export function SubOrgCourseCards({ courses, learnerCountByCourse }: Props) {
    return (
        <ul className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {courses.map((course) => (
                <li key={course.id}>
                    <SubOrgCourseCard
                        course={course}
                        learnerCount={learnerCountByCourse.get(course.id) ?? 0}
                    />
                </li>
            ))}
        </ul>
    );
}

function SubOrgCourseCard({
    course,
    learnerCount,
}: {
    course: SubOrgCourse;
    learnerCount: number;
}) {
    const { t } = useTranslation('manageSuborgTeamsSubOrgAnalyticsPanel');
    const navigate = useNavigate();
    const { getDetailsFromPackageSessionId } = useInstituteDetailsStore();
    const details = getDetailsFromPackageSessionId({ packageSessionId: course.id });
    // Same image the Courses tab shows: the course preview image, then the thumbnail.
    // The institute payload names the thumbnail `thumbnail_file_id`; `thumbnail_id` is
    // kept as a last fallback for older shapes.
    const pkg = details?.package_dto as
        | {
              course_preview_image_media_id?: string | null;
              thumbnail_file_id?: string | null;
              thumbnail_id?: string | null;
          }
        | undefined;
    const thumbnailId =
        pkg?.course_preview_image_media_id || pkg?.thumbnail_file_id || pkg?.thumbnail_id;
    const canOpenCourse = !!(details?.package_dto?.id && details?.session?.id && details?.level?.id);

    const { data: thumbnailUrl } = useQuery({
        queryKey: ['sub-org-course-thumbnail', thumbnailId],
        queryFn: () => getPublicUrl(thumbnailId),
        enabled: !!thumbnailId,
        staleTime: 30 * 60 * 1000,
    });

    const title = details?.package_dto?.package_name || course.label;
    const levelName = isDefaultName(details?.level?.level_name) ? null : details?.level?.level_name;
    const sessionName = isDefaultName(details?.session?.session_name)
        ? null
        : details?.session?.session_name;

    return (
        <div className="flex h-full flex-col overflow-hidden rounded-lg border border-border bg-card transition-shadow hover:shadow-md">
            <div className="flex h-28 items-center justify-center bg-primary-50">
                {thumbnailUrl ? (
                    <img
                        src={thumbnailUrl}
                        alt={title}
                        loading="lazy"
                        className="size-full object-cover"
                    />
                ) : (
                    <BookOpen className="size-10 text-primary-300" />
                )}
            </div>
            <div className="flex flex-1 flex-col gap-2 p-3">
                <h4 className="line-clamp-2 text-body font-semibold text-foreground" title={title}>
                    {title}
                </h4>
                {(levelName || sessionName) && (
                    <div className="flex flex-wrap gap-1">
                        {levelName && <Badge variant="outline">{levelName}</Badge>}
                        {sessionName && <Badge variant="outline">{sessionName}</Badge>}
                    </div>
                )}
                <p className="mt-auto flex items-center gap-1.5 text-caption text-muted-foreground">
                    <GraduationCap className="size-3.5" />
                    {t('coursesTab.learnerCount', { count: learnerCount })}
                </p>
                {canOpenCourse && (
                    <MyButton
                        buttonType="primary"
                        className="w-full text-sm"
                        onClick={() =>
                            navigate({
                                to: '/study-library/courses/course-details',
                                search: {
                                    courseId: details!.package_dto.id,
                                    sessionId: details!.session.id,
                                    levelId: details!.level.id,
                                },
                            })
                        }
                    >
                        {t('coursesTab.viewCourse', {
                            course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                        })}
                    </MyButton>
                )}
            </div>
        </div>
    );
}
