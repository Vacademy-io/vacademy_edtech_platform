import { useTranslation } from 'react-i18next';
import { Star, TrashSimple } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Initials, initialsOf } from '@/components/design-system/initials';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
    AlertDialogTrigger,
} from '@/components/ui/alert-dialog';
import { CourseImageShimmer, InstructorAvatarShimmer } from '@/components/ui/shimmer';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import type { CourseItem } from './course-material';
import { DuplicateCourseDialog } from './duplicate-course-dialog';

const MAX_TAGS = 4;
const MAX_FACES = 3;

/** Shows the first few of a list and says how many are left out. */
const useShortList = () => {
    const { t } = useTranslation('courseList');
    return (items: string[], max: number) =>
        items.length > max
            ? `${items.slice(0, max).join(', ')} ${t('moreCount', { count: items.length - max })}`
            : items.join(', ');
};

interface CourseCardProps {
    course: CourseItem;
    name: string;
    /** Left out when the institute only has the default one. */
    levels: string[];
    sessions: string[];
    imageUrl?: string;
    faceUrls: Record<string, string>;
    loadingImages: boolean;
    /** Not shown when undefined. */
    enrolledCount?: number;
    canManage: boolean;
    deleting: boolean;
    onOpen: () => void;
    onDelete: () => void;
}

/** One programme in the list: what it is, who teaches it, and whether learners can find it. */
export const CourseCard = ({
    course,
    name,
    levels,
    sessions,
    imageUrl,
    faceUrls,
    loadingImages,
    enrolledCount,
    canManage,
    deleting,
    onOpen,
    onDelete,
}: CourseCardProps) => {
    const { t } = useTranslation('courseList');
    const shortList = useShortList();
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const teachers = course.instructors ?? [];
    const tags = (course.comma_separeted_tags ?? '')
        .split(',')
        .map((tag) => tag.trim())
        .filter(Boolean);
    const about = (course.course_html_description_html || '').replace(/<[^>]*>/g, '').slice(0, 120);
    const when = [shortList(levels, 3), shortList(sessions, 2)].filter(Boolean).join(' · ');
    const facts = [
        enrolledCount !== undefined &&
            t('enrolledCount', {
                count: enrolledCount,
                term:
                    enrolledCount === 1
                        ? getTerminology(RoleTerms.Learner, SystemTerms.Learner)
                        : getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
            }),
        course.is_course_published_to_catalaouge ? t('inCatalog') : t('private'),
    ].filter(Boolean);

    return (
        <div
            className="flex h-full cursor-pointer flex-col overflow-hidden rounded-xl border border-neutral-200 bg-card transition-colors hover:border-neutral-300"
            onClick={onOpen}
        >
            <div className="flex aspect-[2/1] w-full shrink-0 items-center justify-center overflow-hidden border-b border-neutral-200 bg-neutral-50">
                {loadingImages ? (
                    <CourseImageShimmer />
                ) : imageUrl ? (
                    <img src={imageUrl} alt="" className="size-full object-cover" />
                ) : (
                    <span aria-hidden className="select-none text-display text-neutral-500">
                        {initialsOf(name)}
                    </span>
                )}
            </div>
            <div className="flex flex-1 flex-col gap-3 p-4">
                <div className="space-y-1">
                    <h3 className="line-clamp-2 text-body font-semibold text-neutral-900">
                        {name}
                    </h3>
                    {when && <p className="text-caption text-neutral-600">{when}</p>}
                </div>
                {about && <p className="line-clamp-2 text-body text-neutral-600">{about}</p>}
                {teachers.length > 0 && (
                    <div className="flex min-w-0 items-center gap-2">
                        <span className="flex shrink-0 gap-1">
                            {teachers
                                .slice(0, MAX_FACES)
                                .map((teacher) =>
                                    loadingImages ? (
                                        <InstructorAvatarShimmer key={teacher.id} />
                                    ) : faceUrls[teacher.id] ? (
                                        <img
                                            key={teacher.id}
                                            src={faceUrls[teacher.id]}
                                            alt=""
                                            className="size-6 rounded-full object-cover"
                                        />
                                    ) : (
                                        <Initials
                                            key={teacher.id}
                                            name={teacher.full_name}
                                            className="size-6 text-2xs"
                                        />
                                    )
                                )}
                        </span>
                        <span className="truncate text-caption text-neutral-600">
                            {teachers.map((teacher) => teacher.full_name).join(', ')}
                        </span>
                    </div>
                )}
                {tags.length > 0 && (
                    <div className="flex flex-wrap gap-1.5">
                        {tags.slice(0, MAX_TAGS).map((tag) => (
                            <span
                                key={tag}
                                className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                            >
                                {tag}
                            </span>
                        ))}
                        {tags.length > MAX_TAGS && (
                            <span
                                className="px-1 py-0.5 text-caption text-neutral-600"
                                title={tags.slice(MAX_TAGS).join(', ')}
                            >
                                {t('moreCount', { count: tags.length - MAX_TAGS })}
                            </span>
                        )}
                    </div>
                )}
                <div className="mt-auto space-y-3">
                    <p className="flex items-center gap-1 text-caption text-neutral-600">
                        {course.rating > 0 && (
                            <>
                                <Star weight="fill" className="size-3.5 text-warning-500" />
                                <span className="font-medium text-neutral-900">
                                    {course.rating.toFixed(1)}
                                </span>
                                <span aria-hidden>·</span>
                            </>
                        )}
                        {facts.join(' · ')}
                    </p>
                    <div className="flex items-center gap-1" onClick={(e) => e.stopPropagation()}>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            className="flex-1"
                            aria-label={t('viewCourse', { course: courseTerm })}
                            onClick={onOpen}
                        >
                            {t('open')}
                        </MyButton>
                        {canManage && (
                            <>
                                <DuplicateCourseDialog
                                    courseId={course.id}
                                    courseName={course.package_name}
                                />
                                <AlertDialog open={deleting || undefined} onOpenChange={() => {}}>
                                    <AlertDialogTrigger
                                        aria-label={t('deleteConfirmTitle', { course: courseTerm })}
                                        className="flex size-8 shrink-0 items-center justify-center rounded-md text-neutral-600 transition-colors hover:bg-danger-50 hover:text-danger-600"
                                    >
                                        <TrashSimple size={18} />
                                    </AlertDialogTrigger>
                                    <AlertDialogContent className="w-[calc(100%-2rem)] max-w-md">
                                        <AlertDialogHeader>
                                            <AlertDialogTitle>
                                                {t('deleteConfirmTitle', { course: courseTerm })}
                                            </AlertDialogTitle>
                                            <AlertDialogDescription>
                                                {t('deleteConfirmBody')}
                                            </AlertDialogDescription>
                                        </AlertDialogHeader>
                                        <AlertDialogFooter>
                                            <AlertDialogCancel
                                                disabled={deleting}
                                                className="w-full sm:w-auto"
                                            >
                                                {t('cancel')}
                                            </AlertDialogCancel>
                                            <AlertDialogAction
                                                onClick={onDelete}
                                                disabled={deleting}
                                                className="w-full bg-danger-600 text-white hover:bg-danger-700 sm:w-auto"
                                            >
                                                {deleting ? t('deleting') : t('confirm')}
                                            </AlertDialogAction>
                                        </AlertDialogFooter>
                                    </AlertDialogContent>
                                </AlertDialog>
                            </>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
};
