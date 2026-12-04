import { useTranslation } from 'react-i18next';
import { Question, ArrowSquareOut } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getLearnerPortalOrigin } from '@/lib/learner-portal-url';

export type TrackingTool = 'gtm' | 'ga4' | 'pixel';

const DASHBOARD_URL: Record<TrackingTool, string> = {
    gtm: 'https://tagmanager.google.com/',
    ga4: 'https://analytics.google.com/',
    pixel: 'https://business.facebook.com/events_manager',
};

const asList = (value: unknown): string[] =>
    Array.isArray(value) ? value.filter((v): v is string => typeof v === 'string') : [];

/**
 * "How to find this" next to each tracking id: where the id lives in the tool's
 * own dashboard, and which domains the tool needs to be told about. The domain
 * shown is the institute's own learner portal, because that is where the public
 * pages (invite links, forms, product pages, invoice payment) are served from.
 */
export function TrackingIdGuide({ tool }: { tool: TrackingTool }) {
    const { t } = useTranslation('settingsGtm');
    const { instituteDetails } = useInstituteDetailsStore();
    const origin = getLearnerPortalOrigin(instituteDetails?.learner_portal_base_url);
    let host = origin.replace(/^https?:\/\//, '');
    try {
        host = new URL(origin).host;
    } catch {
        /* a malformed stored value still shows as typed rather than breaking the card */
    }

    const steps = asList(t(`guide.${tool}.steps`, { returnObjects: true }));
    const domains = asList(t(`guide.${tool}.domains`, { returnObjects: true }));

    return (
        <MyDialog
            heading={t(`guide.${tool}.title`)}
            dialogWidth="max-w-2xl"
            trigger={
                <MyButton type="button" buttonType="text" scale="small" className="h-auto gap-1 p-0">
                    <Question size={14} />
                    {t('guide.trigger')}
                </MyButton>
            }
        >
            <div className="space-y-5 text-sm text-neutral-700">
                <section className="space-y-2">
                    <h3 className="font-semibold text-neutral-900">{t('guide.stepsHeading')}</h3>
                    <ol className="list-decimal space-y-1.5 ps-5">
                        {steps.map((step) => (
                            <li key={step}>{step}</li>
                        ))}
                    </ol>
                    <a
                        href={DASHBOARD_URL[tool]}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="inline-flex items-center gap-1 text-primary-500 hover:underline"
                    >
                        {t(`guide.${tool}.open`)}
                        <ArrowSquareOut size={14} />
                    </a>
                </section>

                <section className="space-y-2">
                    <h3 className="font-semibold text-neutral-900">{t('guide.domainsHeading')}</h3>
                    <p>{t('guide.yourDomain')}</p>
                    <code className="inline-block rounded-md bg-neutral-100 px-2 py-1 text-neutral-900">
                        {host}
                    </code>
                    <ul className="list-disc space-y-1.5 ps-5">
                        {domains.map((line) => (
                            <li key={line}>{line}</li>
                        ))}
                    </ul>
                </section>

                <p className="rounded-md bg-warning-50 p-3 text-warning-700">
                    {t(`guide.${tool}.note`)}
                </p>
            </div>
        </MyDialog>
    );
}
