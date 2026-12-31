import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { TabCount, Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getInstituteId } from '@/constants/helper';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MATERIAL_KINDS, useMaterialCounts } from '../-services/content-library-services';
import { MaterialsTab } from './materials/MaterialsTab';
import { LibrarySearchBox } from './search/LibrarySearchBox';
import { LibrarySearchResults } from './search/LibrarySearchResults';
import { QuestionLibraryPage } from './QuestionLibraryPage';
import { PageHeader } from '@/components/design-system/page-header';

const LABELS = { VIDEO: 'videos', PDF: 'pdfs', INTERACTIVE: 'interactive' } as const;
type Tab = 'QUESTIONS' | keyof typeof LABELS;

/** Search starts when the typing pauses. */
const SEARCH_AFTER_MS = 400;

/** The Content Library: questions, videos, PDFs and interactive pages. An empty kind has no tab. */
export const ContentLibraryPage = () => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const { setNavHeading } = useNavHeadingStore();
    const instituteId = getInstituteId() ?? '';
    const counts = useMaterialCounts(instituteId);
    const [tab, setTab] = useState<Tab>('QUESTIONS');
    const [text, setText] = useState('');
    const [query, setQuery] = useState('');

    useEffect(() => {
        const timer = window.setTimeout(() => setQuery(text.trim()), SEARCH_AFTER_MS);
        return () => window.clearTimeout(timer);
    }, [text]);

    useEffect(() => {
        setNavHeading(t('heading'));
    }, [setNavHeading, t]);

    const kinds = MATERIAL_KINDS.filter((kind) => (counts.data?.total[kind] ?? 0) > 0);

    return (
        <div className="flex flex-col gap-5">
            <PageHeader title={t('heading')} />
            <LibrarySearchBox
                value={text}
                onChange={setText}
                onSubmit={() => setQuery(text.trim())}
            />
            {query.length > 1 ? (
                <LibrarySearchResults
                    instituteId={instituteId}
                    query={query}
                    onQueryChange={(value) => {
                        setText(value);
                        setQuery(value.trim());
                    }}
                />
            ) : (
                <>
                    <Tabs value={tab} onValueChange={(value) => setTab(value as Tab)}>
                        <TabsList variant="line">
                            <TabsTrigger value="QUESTIONS">{t('tabs.questions')}</TabsTrigger>
                            {kinds.map((kind) => {
                                return (
                                    <TabsTrigger key={kind} value={kind}>
                                        {t(`tabs.${LABELS[kind]}`)}
                                        <TabCount>
                                            {(counts.data?.total[kind] ?? 0).toLocaleString()}
                                        </TabCount>
                                    </TabsTrigger>
                                );
                            })}
                        </TabsList>
                    </Tabs>
                    {tab === 'QUESTIONS' ? (
                        <QuestionLibraryPage />
                    ) : (
                        <MaterialsTab
                            key={tab}
                            kind={tab}
                            instituteId={instituteId}
                            counts={counts.data}
                        />
                    )}
                </>
            )}
        </div>
    );
};
