import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { useRouterState } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { ChatCircleText } from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuLabel,
    DropdownMenuSeparator,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ASSISTANT_CAPABILITIES } from '@/constants/urls';
import { useAssistDock } from '@/components/assist-dock/store';
import { cn } from '@/lib/utils';
import type { AssistantCapabilities } from './types';
import { useInstituteChatbotName } from './useInstituteChatbotName';
import { questionKey, questionsFor, topicForPath } from './page-ask';

/**
 * "Ask" in the top bar, on every page where the assistant is on, so the bar looks the same
 * from page to page. On pages where people look for answers in long lists (leads, learners,
 * fees, assessments) it offers questions about that page, answered by the tools this user
 * has; on the others it opens the assistant. The chat receives the route either way.
 */
export function PageAskButton({ compact = false }: { compact?: boolean }) {
    const { t } = useTranslation('dashboardIndex');
    const chatbotName = useInstituteChatbotName();
    const pathname = useRouterState({ select: (s) => s.location.pathname });
    const enabled = useAssistDock((s) => s.assistantFabEnabled);
    const askAssistant = useAssistDock((s) => s.askAssistant);
    const setPanel = useAssistDock((s) => s.setPanel);
    const topic = topicForPath(pathname);

    // The same query (key and freshness) as the floating button and the panel.
    const { data: capabilities } = useQuery<AssistantCapabilities>({
        queryKey: ['assistant-capabilities'],
        queryFn: async () => (await authenticatedAxiosInstance.get(ASSISTANT_CAPABILITIES)).data,
        enabled: enabled && topic !== null,
        staleTime: 5 * 60 * 1000,
        refetchOnWindowFocus: false,
    });

    const questions = useMemo(
        () => (topic ? questionsFor(topic, capabilities) : []),
        [topic, capabilities]
    );

    if (!enabled) return null;

    const label = t('assistant.pageAsk.buttonLabel', { chatbotName });
    const look = cn(
        'flex shrink-0 items-center gap-1.5 rounded-md px-2.5 text-nav text-neutral-700 outline-none transition-colors hover:bg-neutral-200/60 hover:text-neutral-900 focus-visible:ring-2 focus-visible:ring-ring data-[state=open]:bg-neutral-200/60 motion-reduce:transition-none',
        compact ? 'h-8' : 'h-9'
    );
    const face = (
        <>
            <ChatCircleText size={compact ? 16 : 18} aria-hidden="true" />
            <span className="hidden sm:inline">{t('assistant.pageAsk.button')}</span>
        </>
    );

    if (!topic || questions.length === 0) {
        return (
            <button
                type="button"
                aria-label={label}
                onClick={() => setPanel('assistant')}
                className={look}
            >
                {face}
            </button>
        );
    }

    return (
        <DropdownMenu>
            <DropdownMenuTrigger aria-label={label} className={look}>
                {face}
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-80">
                <DropdownMenuLabel className="text-caption font-normal text-neutral-600">
                    {t('assistant.pageAsk.menuTitle', { chatbotName })}
                </DropdownMenuLabel>
                {questions.map((q) => {
                    const text = t(questionKey(q.key));
                    return (
                        <DropdownMenuItem
                            key={q.key}
                            onSelect={() => askAssistant(text)}
                            className="cursor-pointer whitespace-normal py-2 text-body"
                        >
                            {text}
                        </DropdownMenuItem>
                    );
                })}
                <DropdownMenuSeparator />
                <DropdownMenuItem
                    onSelect={() => setPanel('assistant')}
                    className="cursor-pointer gap-2 text-body font-medium"
                >
                    <ChatCircleText size={16} className="shrink-0" aria-hidden="true" />
                    {t('assistant.pageAsk.somethingElse')}
                </DropdownMenuItem>
            </DropdownMenuContent>
        </DropdownMenu>
    );
}
