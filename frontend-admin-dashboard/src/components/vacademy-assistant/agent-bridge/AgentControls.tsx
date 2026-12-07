import { useTranslation } from 'react-i18next';
import { motion, useReducedMotion } from 'framer-motion';
import { HandPointing, Lightning, ChatText, ShieldCheck } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { useAgentStore, type AgentMode } from './agent-store';

const MODES: Array<{ mode: AgentMode; Icon: typeof Lightning; key: string }> = [
    { mode: 'do', Icon: Lightning, key: 'do' },
    { mode: 'show', Icon: HandPointing, key: 'show' },
    { mode: 'tell', Icon: ChatText, key: 'tell' },
];

/** Do it (the assistant clicks) · Show me (it points, you click) · Just tell me (words only). */
export function AgentModeToggle({ disabled }: { disabled?: boolean }) {
    const { t } = useTranslation('dashboardIndex');
    const mode = useAgentStore((s) => s.mode);
    const setMode = useAgentStore((s) => s.setMode);
    return (
        <div
            role="radiogroup"
            aria-label={t('assistant.panel.agent.modeLabel')}
            className="flex items-center gap-1 rounded-md bg-neutral-100 p-0.5"
        >
            {MODES.map(({ mode: m, Icon, key }) => {
                const active = m === mode;
                return (
                    <button
                        key={m}
                        type="button"
                        role="radio"
                        aria-checked={active}
                        disabled={disabled}
                        onClick={() => setMode(m)}
                        title={t(`assistant.panel.agent.modes.${key}.hint`)}
                        className={cn(
                            'flex flex-1 items-center justify-center gap-1 rounded-sm px-2 py-1 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 disabled:opacity-50',
                            active
                                ? 'bg-white font-semibold text-primary-600 shadow-sm'
                                : 'text-neutral-600 hover:text-neutral-800'
                        )}
                    >
                        <Icon size={14} weight={active ? 'fill' : 'regular'} aria-hidden="true" />
                        {t(`assistant.panel.agent.modes.${key}.label`)}
                    </button>
                );
            })}
        </div>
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
