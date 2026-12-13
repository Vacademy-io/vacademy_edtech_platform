import { formatTime } from '@/helpers/formatYoutubeVideoTime';
import { Doubt } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-types/get-doubts-type';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useRouter } from '@tanstack/react-router';
import { Clock, FileText } from '@phosphor-icons/react';
import { sanitizeRichHtml } from '@/lib/sanitize-html';

const removeMediaTags = (html: string): string => {
    const doc = new DOMParser().parseFromString(html, 'text/html');
    doc.querySelectorAll('img, video').forEach((media) => media.remove());
    return doc.body.innerHTML;
};

export const TimestampCell = ({ doubt }: { doubt: Doubt }) => {
    const getIcon = () => {
        if (doubt.content_type == 'VIDEO') return <Clock weight="fill" />;
        else return <FileText weight="fill" />;
    };

    const getContent = () => {
        if (doubt.content_type == 'VIDEO') return formatTime(Number(doubt.content_position) / 1000);
        else return doubt.content_position;
    };

    const router = useRouter();
    const { getDetailsFromPackageSessionId } = useInstituteDetailsStore();

    const handleTimeStampClick = () => {
        const batch = getDetailsFromPackageSessionId({ packageSessionId: doubt?.batch_id || '' });
        const courseId = batch?.package_dto.id;
        const levelId = batch?.level.id;
        const sessionId = batch?.session.id;
        router.navigate({
            to: '/study-library/courses/course-details/subjects/modules/chapters/slides',
            search: {
                courseId: courseId || '',
                levelId: levelId || '',
                subjectId: doubt.subject_id,
                moduleId: doubt.module_id,
                chapterId: doubt.chapter_id,
                slideId: doubt.source_id,
                sessionId: sessionId || '',
                openDoubt: true,
                ...(doubt.content_type === 'VIDEO'
                    ? { timestamp: Number(doubt.content_position) / 1000 }
                    : {}),
                ...(doubt.content_type === 'PDF'
                    ? { currentPage: Number(doubt.content_position) }
                    : {}),
            },
            hash: '',
        });
    };
    return (
        <button
            type="button"
            onClick={handleTimeStampClick}
            className="inline-flex w-fit items-center gap-1 rounded-full bg-blue-50 px-2 py-0.5 text-xs font-medium text-blue-700 transition-colors hover:bg-blue-100"
        >
            <span className="text-blue-500">{getIcon()}</span>
            <span>{getContent()}</span>
        </button>
    );
};

export const DoubtCell = ({ doubt }: { doubt: Doubt }) => {
    const cleanHtml = sanitizeRichHtml(removeMediaTags(doubt.html_text ?? ''));

    return (
        <div className="flex flex-col gap-1.5">
            <div
                className="line-clamp-2 text-sm font-medium text-neutral-800"
                dangerouslySetInnerHTML={{ __html: cleanHtml }}
            />
            {doubt.source_name && (
                <div className="flex items-center gap-1.5 text-xs text-neutral-500">
                    <FileText size={12} weight="duotone" className="shrink-0" />
                    <span className="truncate">{doubt.source_name}</span>
                </div>
            )}
            <TimestampCell doubt={doubt} />
        </div>
    );
};
