import { useState } from 'react';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { PageHeader } from '@/components/design-system/page-header';
import { EmailTemplatesTab } from './email';
import { EmailBrandKit } from './email/EmailBrandKit';
import { WhatsAppTemplatesTab } from './whatsapp';

export default function TemplateSettings() {
    const [activeTab, setActiveTab] = useState<'email' | 'whatsapp'>('email');

    return (
        <div className="flex w-full flex-col gap-5">
            <PageHeader
                title="Message templates"
                description="The emails and WhatsApp messages your team sends to many people at once."
            />
            <Tabs
                value={activeTab}
                onValueChange={(value) => setActiveTab(value as 'email' | 'whatsapp')}
                className="w-full"
            >
                <TabsList variant="line">
                    <TabsTrigger value="email">Email</TabsTrigger>
                    <TabsTrigger value="whatsapp">WhatsApp</TabsTrigger>
                </TabsList>
                <TabsContent value="email" className="mt-5 flex w-full flex-col gap-5">
                    <EmailBrandKit />
                    <EmailTemplatesTab />
                </TabsContent>
                <TabsContent value="whatsapp" className="mt-5 w-full">
                    <WhatsAppTemplatesTab />
                </TabsContent>
            </Tabs>
        </div>
    );
}
