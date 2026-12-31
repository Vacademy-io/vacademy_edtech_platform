/**
 * A greeting for the first days of 2027, once per person on a device: a wish for the year, and a
 * line that the dashboard has a new look. It speaks as the institute's own dashboard: its logo,
 * its name and its colour, and no platform name anywhere.
 */
import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import useInstituteLogoStore from '@/components/common/layout-container/sidebar/institutelogo-global-zustand';
import { MyButton } from '@/components/design-system/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '@/components/ui/dialog';
import { getValidSelectedSubOrgId } from '@/lib/auth/facultyAccessUtils';
import { isDemoStage } from '@/lib/demo-stage/bridge';
import { cn } from '@/lib/utils';
import { getSubOrgInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { greetingIsDue, noteOpened, useGreeted, wasOpened } from './new-year-greeting';

/** The page settles first: the menu, the logo and the name arrive a moment after signing in. */
const SETTLE_MS = 900;
/** Something else is open and being answered: look again after this long. */
const BUSY_RETRY_MS = 4000;

export function NewYearGreeting() {
    const [greeted, markGreeted] = useGreeted();
    // Not in the public product demo: its visitor has never seen the dashboard before.
    if (greeted || isDemoStage() || !greetingIsDue(new Date())) return null;
    return <Greeting onClose={markGreeted} />;
}

/** The institute as the side menu shows it: a sub-organisation's own name for its admin. */
function useInstituteName(): string {
    const mainName = useInstituteDetailsStore((state) => state.instituteDetails?.institute_name);
    // Read from what the side menu has already fetched; this never asks the server itself.
    const { data: subOrg } = useQuery({
        ...getSubOrgInstituteQuery(getValidSelectedSubOrgId()),
        enabled: false,
    });
    return subOrg?.institute_name || mainName || '';
}

/** The house mark at poster size, tone on tone on the institute's colour. */
const Strokes = () => (
    <div
        aria-hidden
        className="absolute inset-y-0 end-0 flex items-end gap-2 pe-6 motion-safe:duration-700 motion-safe:animate-in motion-safe:fade-in motion-safe:slide-in-from-bottom-6"
    >
        {[
            'h-1/2 bg-primary-foreground/15',
            'h-5/6 bg-primary-foreground/40',
            'h-2/3 bg-primary-foreground/25',
        ].map((stroke) => (
            <span
                key={stroke}
                className={cn('w-5 translate-y-1/4 -skew-x-12 rounded-full sm:w-6', stroke)}
            />
        ))}
    </div>
);

/** On its own, so that the texts are loaded only while there is somebody to greet. */
function Greeting({ onClose }: { onClose: () => void }) {
    const { t, ready, i18n } = useTranslation('newYearGreeting');
    // `ready` is also true after a failed load. No words: no card, and nobody is marked as greeted.
    const hasWords = ready && i18n.exists('title', { ns: 'newYearGreeting' });
    const logo = useInstituteLogoStore((state) => state.instituteLogo);
    const name = useInstituteName();
    const [open, setOpen] = useState(wasOpened);

    useEffect(() => {
        if (open || !hasWords) return;
        let timer = 0;
        const tryOpen = () => {
            // Never on top of something the person is already answering.
            if (document.querySelector('[role="dialog"],[role="alertdialog"]')) {
                timer = window.setTimeout(tryOpen, BUSY_RETRY_MS);
                return;
            }
            noteOpened();
            setOpen(true);
        };
        timer = window.setTimeout(tryOpen, SETTLE_MS);
        return () => window.clearTimeout(timer);
    }, [open, hasWords]);

    if (!hasWords || !open) return null;

    return (
        <Dialog
            open
            onOpenChange={(next) => {
                if (!next) onClose();
            }}
        >
            <DialogContent
                data-dialog-id="new-year-greeting"
                // Margins on a phone, and its own scroll on a screen too short for the whole card.
                className="dialog-no-close-icon max-h-dialog-tall w-dialog-fit max-w-md gap-0 overflow-y-auto overflow-x-hidden border-0 p-0 focus:outline-none"
                // The card itself takes the focus: a reader hears the wish, and no button is ringed
                // before anybody has touched a key.
                onOpenAutoFocus={(event) => {
                    event.preventDefault();
                    (event.currentTarget as HTMLElement).focus();
                }}
            >
                <div className="relative isolate flex h-48 shrink-0 flex-col justify-between overflow-hidden bg-primary-solid p-6 text-primary-foreground">
                    <Strokes />
                    <div className="flex min-h-10 items-center">
                        {logo ? (
                            <span className="flex items-center justify-center rounded-lg bg-white p-1.5">
                                <img
                                    src={logo}
                                    alt={name || t('logoAlt')}
                                    className="h-9 max-w-40 object-contain"
                                />
                            </span>
                        ) : (
                            name && <p className="max-w-64 truncate text-title">{name}</p>
                        )}
                    </div>
                    {/* The year as a drawing, not as a size of type: it scales with the plate. */}
                    <svg
                        viewBox="0 0 260 64"
                        className="h-16 w-auto self-start"
                        role="presentation"
                        aria-hidden
                    >
                        <text
                            x="0"
                            y="58"
                            direction="ltr"
                            fontSize="76"
                            fontWeight="600"
                            letterSpacing="-3"
                            fill="currentColor"
                        >
                            2027
                        </text>
                    </svg>
                    <button
                        type="button"
                        onClick={onClose}
                        aria-label={t('close')}
                        className="absolute end-3 top-3 flex size-8 items-center justify-center rounded-md text-primary-foreground/80 transition-colors hover:bg-primary-foreground/15 hover:text-primary-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-foreground"
                    >
                        <X size={18} />
                    </button>
                </div>

                {/* dir="auto": Arabic reads from its own side even while the app around it does not mirror. */}
                <div className="flex flex-col gap-5 p-6">
                    <div className="flex flex-col gap-1.5">
                        <DialogTitle dir="auto" className="text-h2">
                            {t('title')}
                        </DialogTitle>
                        <p dir="auto" className="text-pretty text-subtitle text-neutral-700">
                            {name ? t('wishNamed', { institute: name }) : t('wish')}
                        </p>
                    </div>
                    <div className="flex flex-col gap-1 border-t border-neutral-200 pt-5">
                        <h3 dir="auto" className="text-title text-neutral-900">
                            {t('newsTitle')}
                        </h3>
                        <DialogDescription
                            dir="auto"
                            className="text-pretty text-body text-neutral-600"
                        >
                            {t('news')}
                        </DialogDescription>
                    </div>
                    <div className="flex justify-end">
                        <MyButton buttonType="primary" scale="large" onClick={onClose}>
                            {t('action')}
                        </MyButton>
                    </div>
                </div>
            </DialogContent>
        </Dialog>
    );
}
