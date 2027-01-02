import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Helmet } from 'react-helmet';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { SubOrgList } from './sub-orgs/-components/sub-org-list';
import { RegistrationLinksTab } from './sub-orgs/-components/registration-links-tab';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { SubOrgModuleGate } from './-components/sub-org-module-gate';
import { isSubOrgAssignmentScoped, subOrgPermission } from '@/lib/display-settings/sub-org-module';
import { PageHeader } from '@/components/design-system/page-header';
import { MyButton } from '@/components/design-system/button';
import { Plus } from '@phosphor-icons/react';

export const Route = createLazyFileRoute('/manage-custom-teams/')({
    component: ManageCustomTeams,
});

function ManageCustomTeams() {
    const { t } = useTranslation('manageCustomTeamsIndex');
    const { t: tList } = useTranslation('manageCustomTeamsSubOrgList');
    const [selectedTab, setSelectedTab] = useState<string>('subOrgs');
    const [createOpen, setCreateOpen] = useState(false);
    // Creating one is an institute-level action: roles that only get the module for the
    // ones assigned to them do not see it.
    const canCreate = subOrgPermission('canCreate');

    const subOrgTermPlural = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);

    // Registration Links are institute-wide — the templates and the registrations
    // they collect belong to the parent institute, not to any one channel partner,
    // so there is nothing to scope them by. Assignment-scoped users (a custom /
    // teacher role granted this module) get the list tab only.
    const assignmentScoped = isSubOrgAssignmentScoped();

    const TABS = [
        { value: 'subOrgs', label: subOrgTermPlural },
        ...(assignmentScoped
            ? []
            : [
                  {
                      value: 'registrationLinks',
                      label: t('tabs.registrationLinks'),
                  },
              ]),
    ];

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('helmetTitle', { termPlural: subOrgTermPlural })}</title>
            </Helmet>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title={t('heading', { termPlural: subOrgTermPlural })}
                    description={t('subtitle', { termPlural: subOrgTermPlural })}
                    actions={
                        canCreate &&
                        selectedTab === 'subOrgs' && (
                            <MyButton onClick={() => setCreateOpen(true)}>
                                <Plus className="size-4" />
                                {tList('actions.create', {
                                    term: getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg),
                                })}
                            </MyButton>
                        )
                    }
                />

                <SubOrgModuleGate>
                    <Tabs value={selectedTab} onValueChange={setSelectedTab}>
                        <TabsList variant="line" className="mb-4">
                            {TABS.map((tab) => (
                                <TabsTrigger key={tab.value} value={tab.value}>
                                    {tab.label}
                                </TabsTrigger>
                            ))}
                        </TabsList>
                        <TabsContent value="subOrgs">
                            <SubOrgList
                                createOpen={createOpen}
                                onCreateOpenChange={setCreateOpen}
                            />
                        </TabsContent>
                        {!assignmentScoped && (
                            <TabsContent value="registrationLinks">
                                <RegistrationLinksTab />
                            </TabsContent>
                        )}
                    </Tabs>
                </SubOrgModuleGate>
            </div>
        </LayoutContainer>
    );
}
