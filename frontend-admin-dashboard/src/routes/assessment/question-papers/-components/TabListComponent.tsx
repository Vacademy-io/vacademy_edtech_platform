import { TabsList, TabsTrigger, TabCount } from '@/components/ui/tabs';
import { PaginatedResponse } from '@/types/assessments/question-paper-template';
import { useTranslation } from 'react-i18next';

export const TabListComponent = ({
    selectedTab,
    questionPaperList,
    questionPaperFavouriteList,
}: {
    selectedTab: string;
    questionPaperList: PaginatedResponse;
    questionPaperFavouriteList: PaginatedResponse | null;
}) => {
    const { t } = useTranslation('assessmentTabListComponent');
    return (
        <TabsList variant="line">
            <TabsTrigger value="ACTIVE">
                <span>{t('all')}</span>
                <TabCount>{questionPaperList.total_elements}</TabCount>
            </TabsTrigger>
            <TabsTrigger value="FAVOURITE">
                <span>{t('favourites')}</span>
                <TabCount>{questionPaperFavouriteList?.content?.length ?? 0}</TabCount>
            </TabsTrigger>
        </TabsList>
    );
};
