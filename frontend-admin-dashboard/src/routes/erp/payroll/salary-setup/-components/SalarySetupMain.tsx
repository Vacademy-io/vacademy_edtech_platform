import { useTranslation } from 'react-i18next';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useHrRole } from '@/hooks/use-hr-role';
import { ComponentsTab } from './ComponentsTab';
import { TemplatesTab } from './TemplatesTab';
import { AssignTab } from './AssignTab';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';

/**
 * Salary configuration, in the order it has to be done: define the pay
 * components, arrange them into a template, then put an employee on that
 * template at a CTC. The tabs are that sequence, not three unrelated screens —
 * a template can't reference a component that doesn't exist, and an assignment
 * can't happen without a template.
 */
export const SalarySetupMain = ({ title }: { title: string }) => {
    const { t } = useTranslation('erpSalarySetupMain');
    const { isHrAdmin, isHrStaff } = useHrRole();

    if (!isHrStaff) {
        return (
            <SectionCard
                title={t('restricted.title')}
                className="mx-auto max-w-xl"
                bodyClassName="text-body text-neutral-600"
            >
                {t('restricted.description')}
            </SectionCard>
        );
    }

    return (
        <div className="flex flex-col gap-4">
            <PageHeader title={title} description={t('intro')} />

            <Tabs defaultValue="components" className="flex flex-col gap-2">
                <TabsList variant="line">
                    <TabsTrigger value="components">{t('tabs.components')}</TabsTrigger>
                    <TabsTrigger value="templates">{t('tabs.templates')}</TabsTrigger>
                    <TabsTrigger value="assign">{t('tabs.assign')}</TabsTrigger>
                </TabsList>

                <TabsContent value="components" className="mt-4">
                    <ComponentsTab isHrAdmin={isHrAdmin} />
                </TabsContent>
                <TabsContent value="templates" className="mt-4">
                    <TemplatesTab isHrAdmin={isHrAdmin} />
                </TabsContent>
                <TabsContent value="assign" className="mt-4">
                    <AssignTab isHrAdmin={isHrAdmin} />
                </TabsContent>
            </Tabs>
        </div>
    );
};
