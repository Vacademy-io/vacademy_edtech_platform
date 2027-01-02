import { useTranslation } from 'react-i18next';
import { Info } from '@phosphor-icons/react';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { cn } from '@/lib/utils';
import { hasNoAssignedBatches, useTeacherScope } from '@/services/teacher-scope';

/**
 * Shown to a teacher limited by "Teachers see only their assigned batches" who has no batch yet,
 * so an empty course or learner list reads as "nothing assigned" rather than "nothing exists".
 * Renders nothing for everyone else.
 */
export function NoAssignedBatchesNotice({ className }: { className?: string }) {
    const { t } = useTranslation('teacherScope');
    const scope = useTeacherScope();
    if (!hasNoAssignedBatches(scope)) return null;
    return (
        <Alert className={cn('border-neutral-200 bg-neutral-50', className)}>
            <Info className="size-4 text-neutral-500" />
            <AlertTitle className="text-subtitle font-semibold text-neutral-800">
                {t('noAssignments.title')}
            </AlertTitle>
            <AlertDescription className="text-body text-neutral-600">
                {t('noAssignments.body')}
            </AlertDescription>
        </Alert>
    );
}
