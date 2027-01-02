import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import {
    CLASS_POPUP_BLOCKED_EVENT,
    detectPopupBrowser,
    type ClassPopupBlocked,
} from './class-popup-blocked';

/**
 * Mounted once in the admin layout. Opens when a class "Start" was stopped by the browser's
 * pop-up blocker (announceClassPopupBlocked): the class is ready, so "Open class now" opens it from
 * this click, and the steps below it stop the blocker for the next class.
 */
export function ClassPopupBlockedHost() {
    const { t } = useTranslation('liveClassPopupBlocked');
    const [url, setUrl] = useState<string | null>(null);

    useEffect(() => {
        const onBlocked = (e: Event) => {
            const next = (e as CustomEvent<ClassPopupBlocked>).detail?.url;
            if (next) setUrl(next);
        };
        window.addEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);
        return () => window.removeEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);
    }, []);

    if (!url) return null;

    const browser = detectPopupBrowser();
    const steps = t(`steps.${browser}`, {
        returnObjects: true,
        site: window.location.host,
    });
    const stepList = Array.isArray(steps) ? (steps as string[]) : [];

    const openClass = () => {
        // A fresh click, so the browser lets this tab open.
        const tab = window.open(url, '_blank');
        if (tab) tab.opener = null;
        else window.location.assign(url);
        setUrl(null);
    };

    return (
        <MyDialog
            heading={t('title')}
            open
            onOpenChange={(open) => {
                if (!open) setUrl(null);
            }}
            dialogWidth="max-w-lg"
            footer={
                <MyButton buttonType="primary" scale="medium" onClick={openClass}>
                    <ArrowSquareOut size={16} />
                    {t('openNow')}
                </MyButton>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-sm text-neutral-600">{t('body')}</p>
                {stepList.length > 0 && (
                    <div className="flex flex-col gap-2 rounded-lg bg-neutral-50 p-4">
                        <p className="text-sm font-semibold text-neutral-700">{t('stepsTitle')}</p>
                        <ol className="flex list-decimal flex-col gap-1 pl-5 text-sm text-neutral-700">
                            {stepList.map((step) => (
                                <li key={step}>{step}</li>
                            ))}
                        </ol>
                    </div>
                )}
            </div>
        </MyDialog>
    );
}
