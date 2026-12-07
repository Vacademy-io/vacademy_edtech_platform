import { useTranslation } from 'react-i18next';
import { motion, useReducedMotion } from 'framer-motion';
import { CaretDown, ChatText, Check, HandPointing, Lightning, ShieldCheck } from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuLabel,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { useAgentStore, type AgentMode } from './agent-store';

const MODES: Array<{ mode: AgentMode; Icon: typeof Lightning; key: string }> = [
    { mode: 'do', Icon: Lightning, key: 'do' },
    { mode: 'show', Icon: HandPointing, key: 'show' },
    { mode: 'tell', Icon: ChatText, key: 'tell' },
];

/**
 * How the assistant uses the portal, as a small menu in the composer's toolbar: Do it (it clicks),
 * Show me (it points, you click) or Just tell me (words only). Each choice says what it means.
 */
export function AgentModeMenu({ disabled }: { disabled?: boolean }) {
    const { t } = useTranslation('dashboardIndex');
    const mode = useAgentStore((s) => s.mode);
    const setMode = useAgentStore((s) => s.setMode);
    const current = MODES.find((m) => m.mode === mode) ?? MODES[0]!;
    const CurrentIcon = current.Icon;
    return (
        <DropdownMenu>
            <DropdownMenuTrigger
                disabled={disabled}
                aria-label={t('assistant.panel.agent.modeLabel')}
                className="flex h-8 items-center gap-1 rounded-md px-2 text-caption font-medium text-neutral-600 transition-colors hover:bg-neutral-100 hover:text-neutral-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 disabled:opacity-50 data-[state=open]:bg-neutral-100 motion-reduce:transition-none"
            >
                <CurrentIcon size={14} weight="fill" className="text-primary-500" aria-hidden="true" />
                {t(`assistant.panel.agent.modes.${current.key}.label`)}
                <CaretDown size={12} aria-hidden="true" />
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start" side="top" className="w-64 p-1">
                <DropdownMenuLabel className="px-2 py-1.5 text-2xs font-semibold uppercase tracking-wide text-neutral-500">
                    {t('assistant.panel.agent.modeLabel')}
                </DropdownMenuLabel>
                {MODES.map(({ mode: m, Icon, key }) => {
                    const active = m === mode;
                    return (
                        <DropdownMenuItem
                            key={m}
                            onSelect={() => setMode(m)}
                            className={cn(
                                'flex cursor-pointer items-start gap-2 rounded-sm px-2 py-2',
                                active && 'bg-primary-50'
                            )}
                        >
                            <Icon
                                size={16}
                                weight={active ? 'fill' : 'regular'}
                                className={cn('mt-0.5 shrink-0', active ? 'text-primary-500' : 'text-neutral-500')}
                                aria-hidden="true"
                            />
                            <span className="min-w-0 flex-1">
                                <span className="block text-caption font-medium text-neutral-800">
                                    {t(`assistant.panel.agent.modes.${key}.label`)}
                                </span>
                                <span className="block text-2xs text-neutral-500">
                                    {t(`assistant.panel.agent.modes.${key}.hint`)}
                                </span>
                            </span>
                            {active && (
                                <Check size={14} weight="bold" className="mt-0.5 shrink-0 text-primary-500" aria-hidden="true" />
                            )}
                        </DropdownMenuItem>
                    );
                })}
            </DropdownMenuContent>
        </DropdownMenu>
    );
}

/** Shown when the assistant wants to press a button that changes data: the admin allows or stops it. */
export function AgentApprovalBar() {
    const { t } = useTranslation('dashboardIndex');
    const approval = useAgentStore((s) => s.approval);
    const answer = useAgentStore((s) => s.answer);
    const reduceMotion = useReducedMotion();
    if (!approval) return null;
    return (
        <motion.div
            role="alertdialog"
            aria-label={t('assistant.panel.agent.approve.title', { label: approval.label })}
            initial={reduceMotion ? false : { opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            className="mx-3 mb-2 rounded-lg border border-warning-200 bg-warning-50 p-3"
        >
            <p className="flex items-start gap-2 text-caption text-neutral-800">
                <ShieldCheck size={16} weight="fill" className="mt-px shrink-0 text-warning-600" aria-hidden="true" />
                <span>{t('assistant.panel.agent.approve.title', { label: approval.label })}</span>
            </p>
            <p className="mt-1 ps-6 text-caption text-neutral-600">{t('assistant.panel.agent.approve.hint')}</p>
            <div className="mt-2 flex justify-end gap-2">
                <MyButton buttonType="secondary" scale="small" onClick={() => answer(false)}>
                    {t('assistant.panel.agent.approve.stop')}
                </MyButton>
                <MyButton buttonType="primary" scale="small" onClick={() => answer(true)}>
                    {t('assistant.panel.agent.approve.allow')}
                </MyButton>
            </div>
        </motion.div>
    );
}
