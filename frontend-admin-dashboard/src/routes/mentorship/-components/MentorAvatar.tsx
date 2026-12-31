import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { INITIALS_LOOK, initialsOf } from '@/components/design-system/initials';
import { cn } from '@/lib/utils';
import { getPublicUrl } from '@/services/upload_file';

/** Mentor avatar: profile photo when one is set, initials otherwise. */
export function MentorAvatar({
    fileId,
    name,
    className,
}: {
    fileId?: string | null;
    name?: string | null;
    className?: string;
}) {
    const { t } = useTranslation('mentorshipMentorAvatar');
    const { data: url } = useQuery({
        queryKey: ['file-public-url', fileId],
        queryFn: () => getPublicUrl(fileId),
        enabled: !!fileId,
        staleTime: 1000 * 60 * 60 * 6,
    });
    return (
        <div
            className={cn(
                'flex shrink-0 items-center justify-center overflow-hidden rounded-full font-semibold',
                INITIALS_LOOK,
                className
            )}
        >
            {url ? (
                <img src={url} alt={name || t('defaultAlt')} className="size-full object-cover" />
            ) : (
                initialsOf(name)
            )}
        </div>
    );
}
