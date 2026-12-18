import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Lightbulb } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import {
    createTopicAgent,
    getTopicAgent,
    isNotAvailable,
    updateTopicAgent,
} from '@/routes/manage-pages/-services/blog-topics-api';

export const BLOG_TOPICS_SECTION_ID = 'grp-blog-topics';

/** Same query the New post form reads to decide whether to show "Find topics". */
export const useBlogTopicsAgent = () =>
    useQuery({
        queryKey: ['blog-topics-agent'],
        queryFn: getTopicAgent,
        retry: (count, err) => !isNotAvailable(err) && count < 2,
        staleTime: 60 * 1000,
    });

/**
 * Settings -> AI Settings -> Blog topic suggestions: the institute's own switch for
 * the blog topic researcher. On = an agent researches what the institute's future
 * learners search for, and Blog -> New post gets a "Find topics" button with the
 * results. Off pauses it; the topics found so far are kept.
 *
 * Hidden when Vacademy has switched the feature off (the API answers 403).
 */
export const BlogTopicsSettingsSection = () => {
    const { t } = useTranslation('settingsAi');
    const queryClient = useQueryClient();
    const canManage = isAdminForInstitute(getInstituteId());
    const { data, isLoading } = useBlogTopicsAgent();
    const agent = data?.agent ?? null;
    const isOn = agent?.status === 'ACTIVE';

    const toggle = useMutation({
        mutationFn: async (on: boolean) => {
            if (!on) return updateTopicAgent({ status: 'PAUSED' });
            return agent ? updateTopicAgent({ status: 'ACTIVE' }) : createTopicAgent();
        },
        onSuccess: (_res, on) => {
            queryClient.invalidateQueries({ queryKey: ['blog-topics-agent'] });
            queryClient.invalidateQueries({ queryKey: ['blog-topics-suggestions'] });
            toast.success(on ? t('blogTopics.toasts.on') : t('blogTopics.toasts.off'));
        },
        onError: () => toast.error(t('blogTopics.toasts.error')),
    });

    const waiting = (data?.topic_counts?.SUGGESTED ?? 0) + (data?.topic_counts?.ACCEPTED ?? 0);
    const lastUpdated = agent?.last_daily_sweep
        ? new Date(agent.last_daily_sweep).toLocaleDateString(undefined, {
              month: 'short',
              day: 'numeric',
          })
        : null;

    return (
        <Card className="border-amber-100 shadow-sm">
            <CardHeader className="border-b border-amber-50 bg-amber-50/30">
                <div className="flex items-center gap-2">
                    <Lightbulb size={18} className="text-amber-500" />
                    <CardTitle className="text-base">{t('blogTopics.title')}</CardTitle>
                </div>
                <CardDescription>{t('blogTopics.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4 pt-6">
                <div className="flex items-start justify-between gap-6 rounded-lg border border-neutral-200 p-4">
                    <div className="space-y-1">
                        <Label htmlFor="blog-topics-enabled" className="text-sm font-medium">
                            {t('blogTopics.toggle.label')}
                        </Label>
                        <p className="text-xs text-neutral-500">{t('blogTopics.toggle.hint')}</p>
                    </div>
                    <Switch
                        id="blog-topics-enabled"
                        checked={isOn}
                        disabled={isLoading || toggle.isPending || !canManage}
                        onCheckedChange={(on) => toggle.mutate(on)}
                    />
                </div>

                {isOn && (
                    <p className="text-xs text-neutral-600">
                        {lastUpdated
                            ? t('blogTopics.status.updated', { date: lastUpdated, count: waiting })
                            : t('blogTopics.status.first')}
                    </p>
                )}
                {!canManage && (
                    <p className="text-xs text-neutral-500">{t('blogTopics.adminOnly')}</p>
                )}
            </CardContent>
        </Card>
    );
};
