import { useEffect, useRef, useState } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';
import { ACCESS_PASS_QUERY_KEYS, formatPassPrice, listAccessPasses, type AccessPass } from '@/services/access-pass';
import { AccessPassEditorDialog } from './-components/AccessPassEditorDialog';
import { AccessPassDetail } from './-components/AccessPassDetail';
import { AccessPassStatusBadge } from './-components/AccessPassStatusBadge';
import { EmptyState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/access-passes/')({
    component: () => (
        <LayoutContainer>
            <AccessPassesPage />
        </LayoutContainer>
    ),
});

/**
 * Access Passes: one purchase that unlocks a set of courses. List on the left,
 * the selected pass (courses, sell link, holders) on the right.
 */
function AccessPassesPage() {
    const { t } = useTranslation('manageAccessPasses');
    const { setNavHeading } = useNavHeadingStore();
    const queryClient = useQueryClient();
    const [selectedId, setSelectedId] = useState<string | null>(null);
    const [createOpen, setCreateOpen] = useState(false);

    useEffect(() => {
        setNavHeading(t('navHeading', 'Access Passes'));
    }, [setNavHeading, t]);

    const { data: passes = [], isLoading } = useQuery({
        queryKey: ACCESS_PASS_QUERY_KEYS.list,
        queryFn: listAccessPasses,
    });

    // A pass just created is selected before the list refetch brings it in. Don't fall back
    // to the first pass while the list is still the old one.
    const justCreatedId = useRef<string | null>(null);
    useEffect(() => {
        if (passes.length === 0) return;
        if (!selectedId) {
            setSelectedId(passes[0]!.id);
            return;
        }
        if (passes.some((p) => p.id === selectedId)) {
            if (justCreatedId.current === selectedId) justCreatedId.current = null;
            return;
        }
        if (justCreatedId.current === selectedId) return;
        setSelectedId(passes[0]!.id);
    }, [passes, selectedId]);

    const onCreated = (pass: AccessPass) => {
        justCreatedId.current = pass.id;
        queryClient.invalidateQueries({ queryKey: ACCESS_PASS_QUERY_KEYS.list });
        setSelectedId(pass.id);
    };

    return (
        <div className="flex flex-col gap-4">
            <PageHeader
                title={t('navHeading', 'Access Passes')}
                description={t(
                    'intro',
                    'Sell several courses as one purchase. Courses you add later are delivered to everyone who already holds the pass.'
                )}
                actions={
                    <Button onClick={() => setCreateOpen(true)}>
                        <Plus className="size-4" />
                        {t('newPass', 'New access pass')}
                    </Button>
                }
            />

            {isLoading ? (
                <p className="text-sm text-neutral-500">{t('common.loading', 'Loading…')}</p>
            ) : passes.length === 0 ? (
                <EmptyState
                    title={t('empty.title', 'No access passes yet')}
                    description={t(
                        'empty.body',
                        'Create a pass, pick the courses it unlocks and how it is priced, then publish it.'
                    )}
                    action={<Button variant="outline" onClick={() => setCreateOpen(true)}>{t('newPass', 'New access pass')}</Button>}
                />
            ) : (
                <div className="grid gap-4 lg:grid-cols-[320px_1fr]">
                    <ul className="flex flex-col gap-2">
                        {passes.map((p) => (
                            <li key={p.id}>
                                <button
                                    type="button"
                                    onClick={() => setSelectedId(p.id)}
                                    className={cn(
                                        'flex w-full flex-col gap-1 rounded-lg border p-3 text-left transition-colors hover:bg-neutral-50',
                                        selectedId === p.id && 'border-primary-300 bg-primary-50'
                                    )}
                                >
                                    <div className="flex items-center justify-between gap-2">
                                        <span className="truncate font-medium">{p.name}</span>
                                        <AccessPassStatusBadge status={p.status} />
                                    </div>
                                    <span className="text-xs text-neutral-500">
                                        {p.audience_type === 'B2B' ? 'B2B' : 'B2C'} · {formatPassPrice(p.price)} ·{' '}
                                        {p.course_scope === 'ALL_COURSES'
                                            ? t('common.allCourses', 'all courses')
                                            : `${p.course_count ?? 0} ${t('common.courses', 'courses')}`}{' '}
                                        ·{' '}
                                        {p.audience_type === 'B2B'
                                            ? `${p.sub_org_count ?? 0} ${t('common.subOrgs', 'sub-orgs')}`
                                            : `${p.current_holder_count ?? 0} ${t('common.holders', 'holders')}`}
                                    </span>
                                </button>
                            </li>
                        ))}
                    </ul>
                    <div>
                        {selectedId && (
                            <AccessPassDetail
                                key={selectedId}
                                passId={selectedId}
                                onDeleted={() => setSelectedId(null)}
                            />
                        )}
                    </div>
                </div>
            )}

            <AccessPassEditorDialog open={createOpen} onOpenChange={setCreateOpen} onSaved={onCreated} />
        </div>
    );
}
