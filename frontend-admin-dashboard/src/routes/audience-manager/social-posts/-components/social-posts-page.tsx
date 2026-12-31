/**
 * Social accounts & posts: connected profiles on the left, the post calendar and the
 * composer on the right. View, month and status filter are URL state; the post being
 * edited is component state (spec §7).
 */
import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearch } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { getUserId } from '@/utils/userDetails';
import { ConnectAccountsDialog } from '../../-marketing/connect-dialog';
import { useOAuthReturn } from '../../-marketing/use-oauth-return';
import { useSocialAccounts, useSocialPosts } from '../../-marketing/use-marketing';
import type { SocialPost } from '../../-marketing/types';
import type { SocialPostsSearch, SocialView } from '../index';
import { AccountsPanel } from './accounts-panel';
import { PostCalendar } from './post-calendar';
import { PostComposer } from './post-composer';
import {
    isCurrentUserAdmin,
    monthWindow,
    parseMonthKey,
    postDate,
    toMonthKey,
    toStatusFilter,
    type StatusFilter,
} from './social-utils';

export function SocialPostsPage() {
    const { t } = useTranslation('marketingSocial');
    const setNavHeading = useNavHeadingStore((s) => s.setNavHeading);
    useEffect(() => {
        setNavHeading(t('page.title'));
    }, [setNavHeading, t]);

    const navigate = useNavigate({ from: '/audience-manager/social-posts/' });
    const search = useSearch({ from: '/audience-manager/social-posts/' });
    const view: SocialView = search.view ?? 'calendar';
    const month = useMemo(() => parseMonthKey(search.month), [search.month]);
    const filter = toStatusFilter(search.status);

    const isAdmin = useMemo(() => isCurrentUserAdmin(), []);
    const currentUserId = useMemo(() => getUserId(), []);

    const accountsQuery = useSocialAccounts();
    const range = useMemo(() => monthWindow(month), [month]);
    const postsQuery = useSocialPosts(range);

    const [editingPost, setEditingPost] = useState<SocialPost | null>(null);

    const oauth = useOAuthReturn();
    const [connectOpen, setConnectOpen] = useState(() => !!oauth.sessionKey);

    const setSearch = (patch: Partial<SocialPostsSearch>) =>
        navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true });

    const openComposer = () => {
        setEditingPost(null);
        setSearch({ view: 'new' });
    };
    const closeComposer = () => {
        setEditingPost(null);
        setSearch({ view: undefined });
    };
    const editPost = (post: SocialPost) => {
        setEditingPost(post);
        setSearch({ view: 'new' });
    };
    const onSaved = (post: SocialPost | undefined) => {
        setEditingPost(null);
        const target = post ? toMonthKey(postDate(post)) : toMonthKey(month);
        setSearch({
            view: undefined,
            month: target === toMonthKey(new Date()) ? undefined : target,
            status: undefined,
        });
    };

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={
                    view === 'calendar'
                        ? t('page.title')
                        : editingPost
                          ? t('tabs.edit')
                          : t('tabs.new')
                }
                description={view === 'calendar' ? t('page.subtitle') : undefined}
                onBack={view === 'calendar' ? undefined : closeComposer}
                actions={
                    view === 'calendar' ? (
                        <MyButton buttonType="primary" scale="medium" onClick={openComposer}>
                            <Plus size={16} aria-hidden />
                            {t('page.newPost')}
                        </MyButton>
                    ) : undefined
                }
            />

            <div className="grid grid-cols-1 items-start gap-5 lg:grid-cols-3">
                <div className="lg:col-span-1">
                    <AccountsPanel isAdmin={isAdmin} />
                </div>

                <section className="min-w-0 lg:col-span-2" aria-label={t('page.postsLabel')}>
                    {view === 'calendar' ? (
                        <PostCalendar
                            month={month}
                            onMonthChange={(next) => {
                                const key = toMonthKey(next);
                                setSearch({
                                    month: key === toMonthKey(new Date()) ? undefined : key,
                                });
                            }}
                            filter={filter}
                            onFilterChange={(next: StatusFilter) =>
                                setSearch({ status: next === 'ALL' ? undefined : next })
                            }
                            posts={postsQuery.data}
                            isLoading={postsQuery.isLoading}
                            isFetching={postsQuery.isFetching}
                            error={postsQuery.error}
                            onRetry={() => postsQuery.refetch()}
                            isAdmin={isAdmin}
                            currentUserId={currentUserId}
                            onEdit={editPost}
                        />
                    ) : (
                        <PostComposer
                            key={editingPost?.id ?? 'new'}
                            accounts={accountsQuery.data}
                            accountsLoading={accountsQuery.isLoading}
                            isAdmin={isAdmin}
                            editingPost={editingPost}
                            onSaved={onSaved}
                            onCancelEdit={() => setEditingPost(null)}
                        />
                    )}
                </section>
            </div>

            <ConnectAccountsDialog
                sessionKey={oauth.sessionKey}
                provider={oauth.provider}
                open={connectOpen && !!oauth.sessionKey}
                onOpenChange={(open) => {
                    setConnectOpen(open);
                    if (!open) oauth.clear();
                }}
            />
        </div>
    );
}
