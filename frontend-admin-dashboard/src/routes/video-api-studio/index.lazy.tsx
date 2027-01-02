import { useState, useEffect, useCallback } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Plus, VideoCamera as Video } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { getInstituteId } from '@/constants/helper';
import {
    ApiKey,
    GenerateKeyResponse,
    generateApiKey,
    listApiKeys,
    revokeApiKey,
    storeFullApiKey,
    removeStoredApiKey,
} from './-services/api-keys';
import { ApiKeyCard } from './-components/ApiKeyCard';
import { CreateKeyDialog } from './-components/CreateKeyDialog';
import { ApiDocumentation } from './-components/ApiDocumentation';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';

export const Route = createLazyFileRoute('/video-api-studio/')({
    component: VideoApiStudio,
});

function VideoApiStudio() {
    const { t } = useTranslation('videoApiStudioIndexLazy');
    const navigate = useNavigate();
    const instituteId = getInstituteId();

    const [apiKeys, setApiKeys] = useState<ApiKey[]>([]);
    const [isLoading, setIsLoading] = useState(true);
    const [isGenerating, setIsGenerating] = useState(false);
    const [isRevoking, setIsRevoking] = useState(false);
    const [showCreateDialog, setShowCreateDialog] = useState(false);
    const [activeTab, setActiveTab] = useState('keys');

    const fetchApiKeys = useCallback(async () => {
        if (!instituteId) return;
        setIsLoading(true);
        try {
            const keys = await listApiKeys(instituteId);
            setApiKeys(keys);
        } catch (error: any) {
            if (error.response?.status === 404) {
                setApiKeys([]);
            } else {
                console.error('Error fetching API keys:', error);
                toast.error(t('toasts.fetchKeysFailed'));
            }
        } finally {
            setIsLoading(false);
        }
    }, [instituteId]);

    useEffect(() => {
        fetchApiKeys();
    }, [fetchApiKeys]);

    const handleGenerateKey = async (name: string): Promise<GenerateKeyResponse | null> => {
        if (!instituteId) {
            toast.error(t('toasts.instituteIdMissing'));
            return null;
        }
        setIsGenerating(true);
        try {
            const result = await generateApiKey(instituteId, name);
            // Store the full key in localStorage for later use
            storeFullApiKey(result.id, result.key);
            toast.success(t('toasts.generateSuccess'));
            await fetchApiKeys();
            return result;
        } catch (error) {
            console.error('Error generating API key:', error);
            toast.error(t('toasts.generateFailed'));
            return null;
        } finally {
            setIsGenerating(false);
        }
    };

    const handleRevokeKey = async (keyId: string) => {
        if (!instituteId) return;
        setIsRevoking(true);
        try {
            await revokeApiKey(instituteId, keyId);
            // Remove stored full key
            removeStoredApiKey(keyId);
            toast.success(t('toasts.revokeSuccess'));
            await fetchApiKeys();
        } catch (error) {
            console.error('Error revoking API key:', error);
            toast.error(t('toasts.revokeFailed'));
        } finally {
            setIsRevoking(false);
        }
    };

    const activeKeys = apiKeys.filter((k) => k.status === 'active');
    const hasKeys = activeKeys.length > 0;

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-6">
                <PageHeader title={t('header.title')} description={t('header.subtitle')} actions={
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            onClick={() => navigate({ to: '/video-api-studio/console' })}
                        >
                            <Video size={16} />
                            {t('header.consoleButton')}
                        </MyButton>
                    }
                />

                <Tabs value={activeTab} onValueChange={setActiveTab} className="w-full">
                    <TabsList variant="line">
                        <TabsTrigger value="keys">
                            {t('tabs.keys')}
                        </TabsTrigger>
                        <TabsTrigger value="docs">
                            {t('tabs.docs')}
                        </TabsTrigger>
                    </TabsList>

                    <TabsContent value="keys" className="mt-6">
                        {isLoading ? (
                            <div className="space-y-3" aria-busy="true">
                                <Skeleton className="h-6 w-40" />
                                <Skeleton className="h-24 w-full rounded-xl" />
                                <Skeleton className="h-24 w-full rounded-xl" />
                            </div>
                        ) : !hasKeys ? (
                            <EmptyState
                                title={t('keysTab.empty.title')}
                                description={t('keysTab.empty.description')}
                                action={
                                    <MyButton buttonType="secondary" type="button" onClick={() => setShowCreateDialog(true)}>
                                        <Plus size={16} />
                                        {t('keysTab.empty.createButton')}
                                    </MyButton>
                                }
                            />
                        ) : (
                            <div className="space-y-6">
                                <div className="flex items-center justify-between">
                                    <div>
                                        <h2 className="text-title text-neutral-900">
                                            {t('keysTab.list.title')}
                                        </h2>
                                        <p className="text-body text-neutral-600">
                                            {t('keysTab.list.activeKeys', {
                                                count: activeKeys.length,
                                            })}
                                        </p>
                                    </div>
                                    <MyButton type="button" onClick={() => setShowCreateDialog(true)}>
                                        <Plus size={16} />
                                        {t('keysTab.list.createButton')}
                                    </MyButton>
                                </div>

                                <div className="grid gap-4">
                                    {apiKeys.map((key) => (
                                        <ApiKeyCard
                                            key={key.id}
                                            apiKey={key}
                                            onRevoke={handleRevokeKey}
                                            isRevoking={isRevoking}
                                        />
                                    ))}
                                </div>

                                <p className="text-body text-neutral-600">
                                    {t('keysTab.securityTip.description')}
                                </p>
                            </div>
                        )}
                    </TabsContent>

                    <TabsContent value="docs" className="mt-6">
                        <p className="mb-5 text-body text-neutral-600">
                            {t('docsTab.cardDescription')}
                        </p>
                        <ApiDocumentation />
                    </TabsContent>
                </Tabs>
            </div>

            <CreateKeyDialog
                open={showCreateDialog}
                onOpenChange={setShowCreateDialog}
                onGenerate={handleGenerateKey}
                isGenerating={isGenerating}
            />
        </LayoutContainer>
    );
}
