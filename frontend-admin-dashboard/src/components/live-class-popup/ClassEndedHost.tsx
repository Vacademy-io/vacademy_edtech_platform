import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { CLASS_ENDED_EVENT, type ClassEnded } from './class-ended';

/** Mounted once in the admin layout. Asks before a class that has ended gets a new room. */
export function ClassEndedHost() {
    const { t } = useTranslation('liveClassPopupBlocked');
    const [ended, setEnded] = useState<ClassEnded | null>(null);

    useEffect(() => {
        const onEnded = (e: Event) => {
            const next = (e as CustomEvent<ClassEnded>).detail;
            if (next) setEnded(next);
        };
        window.addEventListener(CLASS_ENDED_EVENT, onEnded);
        return () => window.removeEventListener(CLASS_ENDED_EVENT, onEnded);
    }, []);

    if (!ended) return null;

    return (
        <MyDialog
            heading={t('ended.title')}
            open
            onOpenChange={(open) => {
                if (!open) setEnded(null);
            }}
            dialogWidth="max-w-lg"
            footer={
                <div className="flex flex-wrap justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={() => setEnded(null)}>
                        {t('ended.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={() => {
                            setEnded(null);
                            ended.startAgain();
                        }}
                    >
                        {t('ended.confirm')}
                    </MyButton>
                </div>
            }
        >
            <p className="text-sm text-neutral-600">{t('ended.body')}</p>
        </MyDialog>
    );
}
