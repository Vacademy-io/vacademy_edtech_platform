import { useNavigate } from '@tanstack/react-router';
import {
    ChalkboardSimple,
    ChatCircleDots,
    CheckSquare,
    FileAudio,
    FileImage,
    FilePdf,
    FileText,
    MicrophoneStage,
    PencilSimple,
    SortAscending,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { StartCard } from '@/components/design-system/start-card';

/** Ways to make questions. The words are in the catalog: subOptions.assessment.<key>. */
const PAPER_TOOLS = [
    { key: 'fromTopic', route: '/ai-center/ai-tools/vsmart-prompt', icon: PencilSimple },
    { key: 'fromDocument', route: '/ai-center/ai-tools/vsmart-upload', icon: FilePdf },
    { key: 'fromAudio', route: '/ai-center/ai-tools/vsmart-audio', icon: FileAudio },
    { key: 'fromPhoto', route: '/ai-center/ai-tools/vsmart-image', icon: FileImage },
    { key: 'fromExistingPaper', route: '/ai-center/ai-tools/vsmart-extract', icon: FileText },
    { key: 'pickQuestions', route: '/ai-center/ai-tools/vsmart-organizer', icon: CheckSquare },
    { key: 'sortQuestions', route: '/ai-center/ai-tools/vsmart-sorter', icon: SortAscending },
    { key: 'chatWithDocument', route: '/ai-center/ai-tools/vsmart-chat', icon: ChatCircleDots },
] as const;

/** Help with a class. The words are in the catalog: categories.<key>. */
const CLASS_TOOLS = [
    { key: 'lecture-plan', route: '/ai-center/ai-tools/vsmart-lecture', icon: ChalkboardSimple },
    { key: 'lecture-review', route: '/ai-center/ai-tools/vsmart-feedback', icon: MicrophoneStage },
] as const;

/** Every AI tool as a card. Both pages that offer the tools show this list. */
export const AiToolCards = () => {
    const { t } = useTranslation('aiCenterAiToolsIndex');
    const navigate = useNavigate();
    return (
        <>
            <section className="flex flex-col gap-3">
                <h2 className="text-title text-neutral-900">{t('categories.assessment.title')}</h2>
                <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                    {PAPER_TOOLS.map((tool) => (
                        <li key={tool.key}>
                            <StartCard
                                icon={tool.icon}
                                title={t(`subOptions.assessment.${tool.key}.title`)}
                                description={t(`subOptions.assessment.${tool.key}.subtitle`)}
                                onClick={() => navigate({ to: tool.route })}
                            />
                        </li>
                    ))}
                </ul>
            </section>

            <section className="flex flex-col gap-3">
                <h2 className="text-title text-neutral-900">{t('classesHeading')}</h2>
                <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                    {CLASS_TOOLS.map((tool) => (
                        <li key={tool.key}>
                            <StartCard
                                icon={tool.icon}
                                title={t(`categories.${tool.key}.title`)}
                                description={t(`categories.${tool.key}.subtitle`)}
                                onClick={() => navigate({ to: tool.route })}
                            />
                        </li>
                    ))}
                </ul>
            </section>
        </>
    );
};
