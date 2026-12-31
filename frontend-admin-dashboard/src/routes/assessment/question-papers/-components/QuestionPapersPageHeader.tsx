import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useQuestionPaperStats } from '../-utils/question-paper-list';
import { useAddPaperFlowStore } from '../-global-states/add-paper-flow-store';
import { PageHeader } from '@/components/design-system/page-header';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

/** Question Papers page: its name and the Add button, then three figures. */
export const QuestionPapersPageHeader = () => {
    const { t } = useTranslation('assessmentQuestionPapersPage');
    const setChooserOpen = useAddPaperFlowStore((s) => s.setChooserOpen);
    const instituteId = getCurrentInstituteId();
    const { data: stats, isLoading } = useQuestionPaperStats(instituteId);

    const delta = stats ? stats.thisWeek - stats.lastWeek : 0;

    return (
        <div className="flex flex-col gap-4">
            <PageHeader
                title={t('header.title')}
                description={t('header.description')}
                actions={
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        onClick={() => setChooserOpen(true)}
                    >
                        <Plus size={16} />
                        {t('header.addQuestionPaper')}
                    </MyButton>
                }
            />
            <StatStrip columns={3}>
                <Stat
                    loading={isLoading}
                    label={t('stats.papers')}
                    value={stats?.total ?? 0}
                    hint={t('stats.papersHint')}
                />
                <Stat
                    loading={isLoading}
                    label={t('stats.addedThisWeek')}
                    value={
                        stats?.thisWeekCapped
                            ? t('stats.addedThisWeekMore', { count: stats.thisWeek })
                            : stats?.thisWeek ?? 0
                    }
                    delta={
                        stats?.thisWeek && stats.deltaKnown && delta !== 0
                            ? {
                                  text: Math.abs(delta),
                                  direction: delta > 0 ? 'up' : 'down',
                                  good: delta > 0,
                              }
                            : undefined
                    }
                    hint={
                        !stats?.thisWeek
                            ? t('stats.nothingNew')
                            : stats.deltaKnown
                              ? t(delta !== 0 ? 'stats.vsLastWeek' : 'stats.sameAsLastWeek')
                              : null
                    }
                />
                <Stat
                    loading={isLoading}
                    label={t('stats.favourites')}
                    value={stats?.favourites ?? 0}
                    hint={
                        stats?.favourites ? t('stats.favouritesHint') : t('stats.favouritesEmpty')
                    }
                />
            </StatStrip>
        </div>
    );
};
