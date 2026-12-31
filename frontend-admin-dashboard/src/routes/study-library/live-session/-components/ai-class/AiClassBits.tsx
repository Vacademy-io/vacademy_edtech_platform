import { ArrowClockwise, WarningCircle } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { Initials } from '@/components/design-system/initials';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { getPublicUrl } from '@/services/upload_file';
import { codeToWords } from '@/lib/formatters';
import { isAiClassLinkType } from '../../-utils/ai-class';

/** Says on a card that a class is taught by the AI teacher. Nothing for any other class. */
export function AiClassBadge({ linkType }: { linkType?: string | null }) {
    const { t } = useTranslation('studyLibraryAiClass');
    if (!isAiClassLinkType(linkType)) return null;
    return (
        <span className="inline-flex items-center gap-1 whitespace-nowrap rounded-full bg-info-50 px-2 py-0.5 text-caption font-medium text-info-700">
            <AiMark size={12} />
            {t('platform')}
        </span>
    );
}

/** The platform as staff should read it: the stored value, except for an AI class. */
export function PlatformName({
    linkType,
    fallback,
}: {
    linkType?: string | null;
    fallback: string;
}) {
    const { t } = useTranslation('studyLibraryAiClass');
    if (isAiClassLinkType(linkType)) return <>{t('platform')}</>;
    const known = linkType && linkType.toUpperCase() !== 'UNKNOWN';
    return <>{known ? codeToWords(linkType) : fallback}</>;
}

export function AiTeacherPicture({ name, fileId }: { name: string; fileId?: string | null }) {
    const { data: url } = useQuery({
        queryKey: ['ai-class', 'teacher-picture', fileId],
        queryFn: () => getPublicUrl(fileId),
        enabled: !!fileId,
        staleTime: 30 * 60 * 1000,
    });
    if (url) {
        return <img src={url} alt="" className="size-10 shrink-0 rounded-full object-cover" />;
    }
    if (name.trim()) return <Initials name={name} className="size-10" />;
    return (
        <span
            aria-hidden
            className="flex size-10 shrink-0 items-center justify-center rounded-full bg-neutral-100 text-neutral-600"
        >
            <AiMark size={20} />
        </span>
    );
}

/** Something could not be loaded, and what to do about it. */
export function LoadProblem({ text, onRetry }: { text: string; onRetry: () => void }) {
    const { t } = useTranslation('studyLibraryAiClass');
    return (
        <div
            role="alert"
            className="flex flex-col items-start gap-3 rounded-md border border-danger-200 bg-danger-50 p-4 sm:flex-row sm:items-center sm:justify-between"
        >
            <p className="flex items-start gap-2 text-body text-danger-600">
                <WarningCircle size={18} className="mt-0.5 shrink-0" />
                {text}
            </p>
            <MyButton type="button" buttonType="secondary" scale="small" onClick={onRetry}>
                <ArrowClockwise size={14} />
                {t('retry')}
            </MyButton>
        </div>
    );
}

export function WarningNote({ children }: { children: React.ReactNode }) {
    return (
        <p
            role="status"
            className="flex items-start gap-2 rounded-md border border-warning-200 bg-warning-50 p-3 text-body text-warning-700"
        >
            <WarningCircle size={18} className="mt-0.5 shrink-0" />
            <span>{children}</span>
        </p>
    );
}
