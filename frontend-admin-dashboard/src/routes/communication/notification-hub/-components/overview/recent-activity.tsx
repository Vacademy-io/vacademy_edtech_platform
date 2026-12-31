import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { EnvelopeSimple, WhatsappLogo } from '@phosphor-icons/react';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import type { HubRecentItem } from '../../-services/hub-api';
import { codeToWords, formatDate } from '@/lib/formatters';

interface Props {
    items: HubRecentItem[];
    loading: boolean;
    hasMore: boolean;
    loadingMore: boolean;
    onLoadMore: () => void;
}

export function RecentActivity({ items, loading, hasMore, loadingMore, onLoadMore }: Props) {
    const { t, i18n } = useTranslation('communicationRecentActivity');

    return (
        <SectionCard title={t('title')} description={t('subtitle')} className="h-full">
            {loading && items.length === 0 ? (
                <div className="space-y-2">
                    {Array.from({ length: 4 }).map((_, i) => (
                        <Skeleton key={i} className="h-14 rounded-md" />
                    ))}
                </div>
            ) : items.length === 0 ? (
                <EmptyState compact title={t('emptyState')} />
            ) : (
                <>
                    <ul className="divide-y divide-neutral-100">
                        {items.map((item) => {
                            const Channel =
                                item.channel === 'EMAIL' ? EnvelopeSimple : WhatsappLogo;
                            return (
                                <li key={item.id} className="flex items-start gap-3 py-2.5">
                                    <Channel
                                        size={18}
                                        className="mt-px shrink-0 text-neutral-500"
                                        aria-label={codeToWords(item.channel)}
                                    />
                                    <div className="min-w-0 flex-1">
                                        <p className="truncate text-body font-medium text-neutral-900">
                                            {item.fromName || item.from}
                                        </p>
                                        {item.fromName && (
                                            <p className="truncate text-caption text-neutral-600">
                                                {item.from}
                                            </p>
                                        )}
                                        {item.preview && (
                                            <p className="truncate text-caption text-neutral-600">
                                                {item.preview}
                                            </p>
                                        )}
                                    </div>
                                    <span className="whitespace-nowrap text-caption text-neutral-600">
                                        {formatTime(item.timestamp, t, i18n.language)}
                                    </span>
                                </li>
                            );
                        })}
                    </ul>
                    {(hasMore || loadingMore) && (
                        <div className="mt-2 flex justify-center border-t border-neutral-100 pt-3">
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={onLoadMore}
                                disable={loadingMore || !hasMore}
                            >
                                {loadingMore ? t('loadingMore') : t('loadMore')}
                            </MyButton>
                        </div>
                    )}
                    {!hasMore && items.length > 0 && !loadingMore && (
                        <p className="mt-2 border-t border-neutral-100 pt-3 text-center text-caption text-neutral-600">
                            {t('noMoreActivity')}
                        </p>
                    )}
                </>
            )}
        </SectionCard>
    );
}

function formatTime(timestamp: string, t: TFunction, locale: string): string {
    try {
        const d = new Date(timestamp);
        const now = new Date();
        const diffMs = now.getTime() - d.getTime();
        const diffMin = Math.floor(diffMs / 60000);
        if (diffMin < 1) return t('time.now');
        if (diffMin < 60) return t('time.minutes', { count: diffMin });
        const diffH = Math.floor(diffMin / 60);
        if (diffH < 24) return t('time.hours', { count: diffH });
        const diffD = Math.floor(diffH / 24);
        if (diffD < 7) return t('time.days', { count: diffD });
        return formatDate(d, { year: undefined });
    } catch {
        return '';
    }
}
