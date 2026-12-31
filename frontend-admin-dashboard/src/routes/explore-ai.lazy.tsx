import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import {
    CalendarCheck,
    FilmSlate,
    GraduationCap,
    Microphone,
    SquaresFour,
} from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { PageHeader } from '@/components/design-system/page-header';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { StartCard } from '@/components/design-system/start-card';

export const Route = createLazyFileRoute('/explore-ai')({
    component: ExploreAIPage,
});

function ExploreAIPage() {
    const navigate = useNavigate();
    const course = getTerminology(ContentTerms.Course, SystemTerms.Course).toLocaleLowerCase();

    const tools = [
        {
            title: 'Make a lesson',
            description: 'A video, a storybook, a quiz or a timeline from a topic.',
            path: '/video-api-studio/console',
            icon: FilmSlate,
        },
        {
            title: `Make a whole ${course}`,
            description: 'Slides, diagrams, videos, quizzes and assignments in one go.',
            path: '/study-library/ai-copilot',
            icon: GraduationCap,
        },
        {
            title: 'Lecture assistant',
            description: 'Notes, a quiz and flashcards from a class you just taught.',
            path: '/instructor-copilot',
            icon: Microphone,
        },
        {
            title: 'Plan a lecture',
            description: 'A timed plan for your next class, with key points and homework.',
            path: '/ai-center/ai-tools/vsmart-lecture',
            icon: CalendarCheck,
        },
        {
            title: 'All AI tools',
            description: 'Question papers from a topic, a PDF, a recording or a photo.',
            path: '/ai-center/ai-tools',
            icon: SquaresFour,
        },
    ];

    return (
        <LayoutContainer showMobileBackButton={true}>
            <div className="flex w-full flex-col gap-6">
                <PageHeader
                    title="AI tools"
                    description="Let the assistant do the first draft. You check it and change what you like."
                />

                <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                    {tools.map(({ title, description, path, icon }) => (
                        <li key={path}>
                            <StartCard
                                icon={icon}
                                title={title}
                                description={description}
                                onClick={() => navigate({ to: path })}
                            />
                        </li>
                    ))}
                </ul>
            </div>
        </LayoutContainer>
    );
}
