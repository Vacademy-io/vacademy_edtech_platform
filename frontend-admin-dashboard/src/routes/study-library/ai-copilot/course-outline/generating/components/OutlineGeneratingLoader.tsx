import { Brain, FileText, Stack, CheckCircle } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { AiGeneratingLoader } from '@/components/common/slides/AiGeneratingLoader';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getAiProductName } from '@/config/branding';

const buildOutlineSteps = (t: TFunction) => [
    { text: t('steps.analyzingTopic'), icon: Brain },
    { text: t('steps.structuringOutline'), icon: FileText },
    {
        text: t('steps.organizing', {
            terms: getTerminologyPlural(ContentTerms.Chapters, SystemTerms.Chapters).toLowerCase(),
        }),
        icon: Stack,
    },
    { text: t('steps.creatingObjectives'), icon: AiMark },
    { text: t('steps.finalizingOutline'), icon: CheckCircle },
];

interface OutlineGeneratingLoaderProps {
    estimatedTimeRemaining?: number;
}

export const OutlineGeneratingLoader = ({ estimatedTimeRemaining }: OutlineGeneratingLoaderProps) => {
    const { t } = useTranslation('studyLibraryOutlineGeneratingLoader');
    const aiName = getAiProductName();
    const hasTimeLeft = estimatedTimeRemaining != null && estimatedTimeRemaining > 0;
    const minutes = hasTimeLeft ? Math.floor(estimatedTimeRemaining! / 60) : 0;
    const seconds = hasTimeLeft ? estimatedTimeRemaining! % 60 : 0;

    const getDescription = () => {
        if (hasTimeLeft) {
            // the locale only has plural forms (_one/_other, …): without `count` i18next shows the raw key
            return minutes > 0
                ? t('description.estimatedTimeMinutes', { minutes, seconds, count: minutes })
                : t('description.estimatedTimeSeconds', { seconds, count: seconds });
        }
        if (estimatedTimeRemaining != null && estimatedTimeRemaining <= 0) {
            return t('description.stillWorking');
        }
        return t('description.craftingStructure', { aiName });
    };

    return (
        <div className="min-h-screen bg-background">
            <div className="mx-auto max-w-2xl px-4 py-12 sm:px-6 lg:px-8">
                <AiGeneratingLoader
                    title={t('title.generatingOutline', { aiName })}
                    description={getDescription()}
                    steps={buildOutlineSteps(t)}
                />
            </div>
        </div>
    );
};
