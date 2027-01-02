import { useTranslation } from 'react-i18next';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { describeTimeUntilStart } from '../-utils/live-sesstions';

/** A class about to be opened well before its time, waiting for the host to say so. */
export interface EarlyStart {
    start: Date;
    run: () => unknown;
}

/** "Start this class early?" Opening a class creates its room, so days early is worth a question. */
export const EarlyStartDialog = ({
    early,
    onClose,
}: {
    early: EarlyStart | null;
    onClose: () => void;
}) => {
    const { t } = useTranslation('studyLibraryLiveSessionCard');
    const time = early ? describeTimeUntilStart(early.start) : null;
    return (
        <AlertDialog open={!!early} onOpenChange={(open) => !open && onClose()}>
            <AlertDialogContent>
                <AlertDialogHeader>
                    <AlertDialogTitle>{t('earlyStart.title')}</AlertDialogTitle>
                    <AlertDialogDescription>
                        {time ? t('earlyStart.bodyWithTime', { time }) : t('earlyStart.body')}
                    </AlertDialogDescription>
                </AlertDialogHeader>
                <AlertDialogFooter>
                    <AlertDialogCancel>{t('earlyStart.cancel')}</AlertDialogCancel>
                    <AlertDialogAction onClick={() => void early?.run()}>
                        {t('earlyStart.confirm')}
                    </AlertDialogAction>
                </AlertDialogFooter>
            </AlertDialogContent>
        </AlertDialog>
    );
};
