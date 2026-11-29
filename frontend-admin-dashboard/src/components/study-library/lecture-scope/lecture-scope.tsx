import { createContext, useContext } from 'react';
import { useTranslation } from 'react-i18next';
import { UsersThree } from '@phosphor-icons/react';
import { StatusChip } from '@/components/design-system/status-chips';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { cn } from '@/lib/utils';
import type { LectureScopeTag } from '@/lib/content-scope';

/**
 * Branch lectures — the tag on a lecture card / row, the line shown where the
 * add / edit controls would have been on a shared lecture, and the read-only
 * switch for the slide screens. All of them draw nothing unless the caller got
 * a tag / access from `useLectureScope`, which is off unless the institute
 * turned the feature on.
 */

/** "Shared" / "Only this batch" / "Only N batches". Renders nothing for a null tag. */
export function LectureScopeChip({
    tag,
    className,
}: {
    tag: LectureScopeTag | null;
    className?: string;
}) {
    const { t } = useTranslation('contentScope');
    if (!tag) return null;
    const text =
        tag.kind === 'shared'
            ? t('tag.shared')
            : tag.kind === 'only-this-batch'
              ? t('tag.onlyThisBatch')
              : t('tag.onlyBatches', { count: tag.count });
    return (
        <span className={cn('inline-flex shrink-0', className)} data-lecture-scope-tag={tag.kind}>
            <StatusChip
                text={text}
                textSize="text-caption"
                status={tag.kind === 'shared' ? 'INFO' : 'SUCCESS'}
                showIcon={false}
            />
        </span>
    );
}

/** "Shared lecture. Add your own lecture to put your material here." */
export function SharedLectureHint({ className }: { className?: string }) {
    const { t } = useTranslation('contentScope');
    const term = getTerminology(ContentTerms.Chapters, SystemTerms.Chapters).toLowerCase();
    return (
        <p
            className={cn('flex items-start gap-2 text-neutral-500', className)}
            data-shared-lecture-hint
        >
            <UsersThree className="mt-0.5 size-4 shrink-0" />
            {/* Size sits on its own element: cn() would drop it next to the colour. */}
            <span className="text-caption">{t('sharedHint', { term })}</span>
        </p>
    );
}

/**
 * True inside the slide screens of a shared lecture opened by a restricted
 * user: every control that changes the lecture or its slides is hidden.
 * Defaults to false, so screens that never provide it are unaffected.
 */
const LectureReadOnlyContext = createContext(false);
export const LectureReadOnlyProvider = LectureReadOnlyContext.Provider;
export const useLectureReadOnly = (): boolean => useContext(LectureReadOnlyContext);
