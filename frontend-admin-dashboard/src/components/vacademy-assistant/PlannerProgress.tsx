import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { AnimatePresence, motion, useReducedMotion } from 'framer-motion';
import { CheckCircle, CircleNotch, Sparkle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

/** Steps shown at once; older ones fold into "N earlier steps". */
const VISIBLE_STEPS = 5;

function clock(seconds: number): string {
    const m = Math.floor(seconds / 60);
    const s = seconds % 60;
    return `${m}:${s.toString().padStart(2, '0')}`;
}

/**
 * What the planner is doing while it works out a change from the code: its steps appear one by one,
 * with a running clock and a moving bar, so a wait of a minute or two shows real progress.
 * Fed by the stream's pings (plan_platform_change); nothing here changes anything.
 */
export function PlannerProgress({
    steps,
    elapsed,
    title,
    note: fixedNote,
}: {
    steps: string[];
    elapsed: number;
    /** Overrides the heading (e.g. while the assistant works in the portal). */
    title?: string;
    /** Overrides the note under the steps. */
    note?: string;
}) {
    const { t } = useTranslation('dashboardIndex');
    const reduceMotion = useReducedMotion();
    const startedAt = useRef(Date.now() - elapsed * 1000);
    const [seconds, setSeconds] = useState(elapsed);

    // The server's clock wins when it is ahead (e.g. the panel reopened mid-plan).
    useEffect(() => {
        const serverStart = Date.now() - elapsed * 1000;
        if (serverStart < startedAt.current) startedAt.current = serverStart;
    }, [elapsed]);

    useEffect(() => {
        const id = setInterval(
            () => setSeconds(Math.floor((Date.now() - startedAt.current) / 1000)),
            1000
        );
        return () => clearInterval(id);
    }, []);

    const shown = steps.slice(-VISIBLE_STEPS);
    const earlier = steps.length - shown.length;
    const note =
        fixedNote ??
        (seconds < 45
            ? t('assistant.panel.planner.noteStart')
            : seconds < 120
              ? t('assistant.panel.planner.noteLonger')
              : t('assistant.panel.planner.noteLong'));

    return (
        <div
            className="ms-8 overflow-hidden rounded-lg border border-primary-100 bg-primary-50 p-3"
            role="status"
            aria-live="polite"
        >
            <div className="flex items-center gap-2">
                <span className="relative flex size-6 shrink-0 items-center justify-center rounded-full bg-primary-100">
                    {!reduceMotion && (
                        <motion.span
                            className="absolute inset-0 rounded-full bg-primary-200"
                            animate={{ scale: [1, 1.6], opacity: [0.6, 0] }}
                            transition={{ duration: 1.6, repeat: Infinity, ease: 'easeOut' }}
                            aria-hidden="true"
                        />
                    )}
                    <Sparkle
                        size={14}
                        weight="fill"
                        className="relative text-primary-600"
                        aria-hidden="true"
                    />
                </span>
                <span className="min-w-0 flex-1 truncate text-caption font-semibold text-neutral-800">
                    {title ?? t('assistant.panel.planner.title')}
                </span>
                <span className="shrink-0 text-caption tabular-nums text-neutral-500">
                    {clock(seconds)}
                </span>
            </div>

            <div className="relative mt-2 h-1 overflow-hidden rounded-full bg-primary-100">
                {reduceMotion ? (
                    <div className="absolute inset-y-0 left-0 w-1/3 rounded-full bg-primary-500" />
                ) : (
                    <motion.div
                        className="absolute inset-y-0 left-0 w-1/3 rounded-full bg-primary-500"
                        animate={{ x: ['-100%', '300%'] }}
                        transition={{ duration: 1.6, repeat: Infinity, ease: 'easeInOut' }}
                    />
                )}
            </div>

            <ol className="mt-3 space-y-1.5">
                {earlier > 0 && (
                    <li className="ps-6 text-caption text-neutral-400">
                        {t('assistant.panel.planner.earlier', { count: earlier })}
                    </li>
                )}
                <AnimatePresence initial={false}>
                    {shown.map((step, i) => {
                        const current = i === shown.length - 1;
                        return (
                            <motion.li
                                key={`${earlier + i}-${step}`}
                                layout={!reduceMotion}
                                initial={reduceMotion ? false : { opacity: 0, y: 6 }}
                                animate={{ opacity: 1, y: 0 }}
                                exit={reduceMotion ? undefined : { opacity: 0 }}
                                transition={{ duration: 0.25, ease: 'easeOut' }}
                                className="flex items-start gap-2 text-caption"
                            >
                                {current ? (
                                    <CircleNotch
                                        size={16}
                                        className="mt-px shrink-0 text-primary-500 motion-safe:animate-spin"
                                        aria-hidden="true"
                                    />
                                ) : (
                                    <CheckCircle
                                        size={16}
                                        weight="fill"
                                        className="mt-px shrink-0 text-success-500"
                                        aria-hidden="true"
                                    />
                                )}
                                <span
                                    className={cn(
                                        'min-w-0 break-words',
                                        current ? 'text-neutral-800' : 'text-neutral-500'
                                    )}
                                >
                                    {step}
                                </span>
                            </motion.li>
                        );
                    })}
                </AnimatePresence>
            </ol>

            <p className="mt-3 border-t border-primary-100 pt-2 text-caption text-neutral-500">
                {note}
            </p>
        </div>
    );
}
