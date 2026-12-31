import type { ReactNode } from 'react';
import { Lightning, Tray } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { useTranslation } from 'react-i18next';
import { CrmLink } from '@/routes/dashboard/-components/crm/crm-cards';

/** The header actions of the daily and weekly pages: the view switch and the links to the inbox and the engines. */
export function DashboardActions({ viewSwitch }: { viewSwitch: ReactNode }) {
    const { t: tCrm } = useTranslation('crmPages');
    return (
        <>
            {viewSwitch}
            <MyButton asChild buttonType="secondary" scale="medium">
                <CrmLink href="/engagement-engines/inbox">
                    <Tray size={16} />
                    {tCrm('engageDash.inbox')}
                </CrmLink>
            </MyButton>
            <MyButton asChild buttonType="secondary" scale="medium">
                <CrmLink href="/engagement-engines">
                    <Lightning size={16} />
                    {tCrm('engageDash.engines.all')}
                </CrmLink>
            </MyButton>
        </>
    );
}
